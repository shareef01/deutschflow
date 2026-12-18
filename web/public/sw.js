/**
 * DeutschFlow service worker — offline boot for the installed PWA.
 *
 * App-shell model: the shell routes are precached on install, and the hashed
 * build assets under /_next/static are runtime-cached stale-while-revalidate on
 * the first online load — so after one visit the app opens offline. Navigation
 * requests are network-first with a cache fallback (the cached shell).
 *
 * The Groq API is a POST from the page and is deliberately NOT intercepted
 * here: translations carry the user's own text and the API key is sent by the
 * page, not visible to this worker.
 */

const CACHE_PREFIX = "deutschflow-";
const BUILD = new URL(self.location.href).searchParams.get("v") || "dev";
const CACHE_NAME = `${CACHE_PREFIX}${BUILD}`;

/** Essential navigation routes for offline shell */
const APP_SHELL_ROUTES = [
  "/",
  "/transcript",
  "/history",
  "/vocabulary",
  "/study",
  "/practice",
  "/settings",
];

/** Static assets that support offline operation */
const STATIC_ASSETS = [
  "/manifest.json",
  "/icons/icon-192.png",
  "/icons/icon-512.png",
];

const APP_SHELL = [...APP_SHELL_ROUTES, ...STATIC_ASSETS];

/** Hashed build assets (same origin, under /_next/static) that a page's HTML refers to. */
function staticAssetsIn(html) {
  // Same-origin by construction (root-relative paths only). A deployment-id query (?dpl=...) is kept:
  // the cache is keyed by full URL, so dropping it would store a copy the page never asks for.
  return html.match(/\/_next\/static\/[A-Za-z0-9_\-./%~@]+\.(?:js|css|woff2?)(?:\?[A-Za-z0-9_\-=.%]+)?/g) || [];
}

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then(async (cache) => {
        // Precaches assets individually. Shell routes may be behind the auth gate
        // during installation; an unauthenticated user redirects to /login.
        // Handled gracefully so the service worker installs reliably.
        const assets = new Set();
        await Promise.allSettled(
          APP_SHELL.map(async (url) => {
            try {
              const response = await fetch(url);
              if (!response.ok || response.redirected) return;
              // A route's own scripts are named in its HTML. Without them cached, a
              // route first opened online before this worker controlled the page
              // started offline into the error screen, because its chunks had never
              // passed through the fetch handler below.
              if ((response.headers.get("content-type") || "").includes("text/html")) {
                for (const asset of staticAssetsIn(await response.clone().text())) assets.add(asset);
              }
              await cache.put(url, response);
            } catch {
              // Ignore network failures for non-essential precache assets during install
            }
          })
        );
        await Promise.allSettled(
          [...assets].map(async (url) => {
            try {
              if (await cache.match(url)) return;
              const response = await fetch(url);
              if (response.ok && !response.redirected) await cache.put(url, response);
            } catch {
              // A missing optional asset must not fail the install.
            }
          })
        );
      })
      .then(() => self.skipWaiting())
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(
          keys
            .filter((key) => key.startsWith(CACHE_PREFIX) && key !== CACHE_NAME)
            .map((key) => caches.delete(key))
        )
      )
      .then(() => self.clients.claim())
  );
});

const SESSION_DB_NAME = "deutschflow-session";
const SESSION_STORE_NAME = "auth";

let currentSessionEpoch = Date.now();
let isSessionTerminated = false;

/**
 * Advances whenever the gate is known to accept the session (a protected 200, or a sign-in
 * message). A refusal observed before an advance is outdated by it, so its late, asynchronous
 * confirmation must not purge the cache of the newer session.
 */
let authGeneration = 0;

/**
 * Cache mutations that depend on session state run one at a time. A write that has already
 * passed its checks can otherwise complete between the purge's key listing and its deletes,
 * leaving a protected route behind.
 */
let cacheQueue = Promise.resolve();
function exclusive(task) {
  const run = cacheQueue.then(task, task);
  cacheQueue = run.catch(() => {});
  return run;
}

function openSessionDb() {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === "undefined") {
      return reject(new Error("IndexedDBUnavailable"));
    }
    const req = indexedDB.open(SESSION_DB_NAME, 1);
    req.onupgradeneeded = () => {
      if (!req.result.objectStoreNames.contains(SESSION_STORE_NAME)) {
        req.result.createObjectStore(SESSION_STORE_NAME);
      }
    };
    req.onsuccess = () => {
      const opened = req.result;
      opened.onversionchange = () => {
        try {
          opened.close();
        } catch {
          // ignore close errors
        }
      };
      resolve(opened);
    };
    req.onerror = () => reject(req.error);
    req.onblocked = () => reject(new Error("IndexedDBBlocked"));
  });
}

async function setPersistentSessionLoggedOut(loggedOut) {
  let db = null;
  try {
    db = await openSessionDb();
    const activeDb = db;
    await new Promise((resolve, reject) => {
      const tx = activeDb.transaction(SESSION_STORE_NAME, "readwrite");
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
      tx.onabort = () => reject(tx.error);
      tx.objectStore(SESSION_STORE_NAME).put({ loggedOut, updatedAt: Date.now() }, "state");
    });
  } catch (err) {
    console.warn("Failed to update persistent session state:", err);
  } finally {
    try {
      if (db) db.close();
    } catch {
      // ignore close errors
    }
  }
}

async function isPersistentSessionLoggedOut() {
  let db = null;
  try {
    db = await openSessionDb();
    const activeDb = db;
    return await new Promise((resolve) => {
      const tx = activeDb.transaction(SESSION_STORE_NAME, "readonly");
      tx.onabort = () => resolve(false);
      tx.onerror = () => resolve(false);
      const req = tx.objectStore(SESSION_STORE_NAME).get("state");
      req.onsuccess = () => resolve(req.result?.loggedOut === true);
      req.onerror = () => resolve(false);
    });
  } catch {
    return false;
  } finally {
    try {
      if (db) db.close();
    } catch {
      // ignore close errors
    }
  }
}

/** Check whether a pathname represents a private/protected application route */
function isProtectedAppRoute(pathname) {
  if (APP_SHELL_ROUTES.includes(pathname)) return true;
  if (
    !STATIC_ASSETS.includes(pathname) &&
    !pathname.startsWith("/_next/") &&
    !pathname.startsWith("/icons/") &&
    pathname !== "/favicon.ico" &&
    pathname !== "/manifest.json" &&
    pathname !== "/sw.js" &&
    pathname !== "/login" &&
    pathname !== "/privacy" &&
    !pathname.startsWith("/api/")
  ) {
    return true;
  }
  return false;
}

/** Explicitly remove cached private app shell and navigation routes upon logout */
async function purgeAppShellCache() {
  // Flags first and synchronously, so any write queued behind this purge re-checks them.
  currentSessionEpoch = Date.now();
  isSessionTerminated = true;
  return exclusive(purgeNow);
}

async function purgeNow() {
  await setPersistentSessionLoggedOut(true);

  let caughtError = null;
  let purgedCount = 0;

  try {
    const keys = await caches.keys();
    for (const key of keys) {
      if (key.startsWith(CACHE_PREFIX)) {
        const cache = await caches.open(key);
        // 1. Purge static route names directly
        for (const route of APP_SHELL_ROUTES) {
          try {
            const deleted = await cache.delete(route);
            if (deleted) purgedCount++;
          } catch (err) {
            caughtError = err;
          }
        }
        // 2. Enumerate all cached requests to purge query-string variations (e.g. /vocabulary?sort=recent)
        try {
          const requests = await cache.keys();
          for (const req of requests) {
            const reqUrl = new URL(req.url);
            if (isProtectedAppRoute(reqUrl.pathname)) {
              try {
                const deleted = await cache.delete(req);
                if (deleted) purgedCount++;
              } catch (err) {
                caughtError = err;
              }
            }
          }
        } catch (err) {
          caughtError = err;
        }
      }
    }
  } catch (err) {
    caughtError = err;
  }

  if (caughtError) {
    console.warn("Failed to purge app shell cache completely:", caughtError);
    const errorName = caughtError instanceof Error ? caughtError.name : "CachePurgeError";
    throw new Error(errorName);
  }

  return { success: true, purgedCount };
}

self.addEventListener("message", (event) => {
  if (
    event.data &&
    (event.data.type === "PURGE_PROTECTED_CACHE" ||
      event.data.type === "PURGE_APP_CACHE" ||
      event.data.type === "LOGOUT")
  ) {
    const port = event.ports && event.ports[0];
    event.waitUntil(
      purgeAppShellCache()
        .then((result) => {
          if (port) {
            port.postMessage({
              type: "CACHE_PURGED",
              success: true,
              purgedCount: result.purgedCount,
            });
          }
        })
        .catch((err) => {
          if (port) {
            port.postMessage({
              type: "CACHE_PURGED",
              success: false,
              error: err instanceof Error ? err.message : "CachePurgeError",
            });
          }
        })
    );
  } else if (event.data && event.data.type === "SESSION_ESTABLISHED") {
    authGeneration++;
    currentSessionEpoch = Date.now();
    isSessionTerminated = false;
    event.waitUntil(setPersistentSessionLoggedOut(false));
  }
});

/**
 * A navigation was answered with an opaque redirect (it is fetched with redirect "manual", so
 * the target is hidden). Was it the gate refusing the session? Ask where the same URL ends up.
 *
 *  - lands on /login: refused. Purge the protected shell, so it is not an offline fallback.
 *  - lands elsewhere: an ordinary redirect (the start_url "/" goes to /transcript). No purge.
 *  - the probe itself failed: unknown. A protected route that redirects at all is, in this app,
 *    a refusal, so purge (private content on a shared device outweighs an offline cache that
 *    the next online visit rebuilds); the start_url "/" redirects when everything is fine, so
 *    there the unknown is left alone.
 * If the gate has accepted the session since this refusal (authGeneration moved), the refusal
 * is outdated and nothing is purged. IndexedDB learner data is never touched.
 */
async function denyIfRefused(request, generation) {
  let toLogin = null;
  try {
    const probe = await fetch(request.url, { credentials: "same-origin", redirect: "follow" });
    toLogin = new URL(probe.url).pathname === "/login";
    try { await probe.body?.cancel(); } catch { /* body already consumed or locked */ }
  } catch {
    toLogin = null;
  }
  if (generation !== authGeneration) return;
  const isRoot = new URL(request.url).pathname === "/";
  if (toLogin === true || (toLogin === null && !isRoot)) {
    try { await purgeAppShellCache(); } catch { /* reported by the message path; nothing to tell a navigation */ }
  }
}

self.addEventListener("fetch", (event) => {
  const { request } = event;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin) return;

  // Authentication and API endpoints (/api/*) must never be intercepted or cached
  if (url.pathname.startsWith("/api/")) {
    return;
  }

  if (request.method !== "GET") return;

  // Navigations: network-first, fall back to the cached shell — a cached
  // page of a tab the user has visited, or the Transcript page as the
  // guaranteed entry point.
  if (request.mode === "navigate") {
    // Do not cache /login; allow network request through or return 503 if offline.
    // Visiting /login directly must NOT terminate sessions in other tabs or purge cache.
    if (url.pathname === "/login") {
      event.respondWith(
        fetch(request).catch(() => {
          return new Response("Offline - Login unavailable", {
            status: 503,
            headers: { "Content-Type": "text/plain" },
          });
        })
      );
      return;
    }

    // /privacy is served publicly without authentication (see proxy.ts PUBLIC_PATHS).
    // Its 200 OK response does not prove an active session, so it must NEVER clear
    // the logged-out fail-safe state or be cached as a protected app-shell route.
    if (url.pathname === "/privacy") {
      event.respondWith(
        fetch(request).catch(() => {
          return new Response("Offline - Content unavailable", {
            status: 503,
            headers: { "Content-Type": "text/plain" },
          });
        })
      );
      return;
    }

    const requestEpoch = currentSessionEpoch;

    event.respondWith(
      fetch(request)
        .then(async (response) => {
          // A navigation is fetched with redirect "manual", so a gate redirect to /login
          // arrives as an opaque redirect: not `redirected`, no readable target. Matching
          // only the two cases below therefore never fired for an expired or revoked
          // session, and the protected shell stayed cached despite docs/SECURITY.md
          // section 5. Probe where it goes (same-origin, following) and purge on /login.
          // The browser still receives the original redirect and follows it itself.
          if (response.type === "opaqueredirect") {
            event.waitUntil(denyIfRefused(request, authGeneration));
            return response;
          }

          // If session expired or logged out, network redirects to /login or returns /login.
          // Invalidate cached private app routes to protect shared devices.
          if (
            (response.redirected && new URL(response.url).pathname === "/login") ||
            new URL(response.url).pathname === "/login"
          ) {
            event.waitUntil(purgeAppShellCache().catch(() => {}));
            return response;
          }

          // Do not cache error responses, login page, or unexpected redirects
          if (!response.ok || response.redirected || new URL(response.url).pathname === "/login") {
            return response;
          }

          // Race check: a logout that landed while this fetch was in flight advanced
          // the epoch, so the late response must not reintroduce protected content.
          if (currentSessionEpoch !== requestEpoch) {
            return response;
          }

          // A 200 for a protected route started after any logout is the gate accepting
          // the cookie, so the session is live again. This is the path that clears a
          // logout recorded earlier, including one persisted by a previous worker.
          // Neither the persisted flag nor isSessionTerminated may veto it: nothing
          // else clears them, so consulting them here meant a single logout or cookie
          // expiry disabled caching, and with it offline boot, for good.
          isSessionTerminated = false;
          authGeneration++;

          // Attach cache write to event lifetime via event.waitUntil to prevent detached write drops.
          // The flag is cleared first so a logout arriving meanwhile, whose write is
          // queued behind this one, is the state that persists.
          const copy = response.clone();
          event.waitUntil(
            exclusive(async () => {
              // Checked inside the queue: a purge that was enqueued first has already run
              // and set these, so a late response cannot restore what it removed.
              if (isSessionTerminated || currentSessionEpoch !== requestEpoch) return;
              await setPersistentSessionLoggedOut(false);
              if (isSessionTerminated || currentSessionEpoch !== requestEpoch) return;
              const cache = await caches.open(CACHE_NAME);
              if (isSessionTerminated || currentSessionEpoch !== requestEpoch) return;
              await cache.put(request, copy);
            }).catch((err) => {
              console.warn("Service worker navigation cache write failed:", err);
            })
          );

          return response;
        })
        .catch(async () => {
          // Fail-safe protection: if session is terminated or marked logged out,
          // NEVER serve protected cached navigation to a logged-out user!
          const isLoggedOut = isSessionTerminated || (await isPersistentSessionLoggedOut());
          if (isLoggedOut) {
            return new Response("Offline - Content unavailable", {
              status: 503,
              headers: { "Content-Type": "text/plain" },
            });
          }

          // If offline: check if request is cached.
          const cached = await caches.match(request);
          if (cached) return cached;
          const fallback = await caches.match("/transcript");
          if (fallback) return fallback;
          return new Response("Offline - Content unavailable", {
            status: 503,
            headers: { "Content-Type": "text/plain" },
          });
        })
    );
    return;
  }

  // Hashed build assets: stale-while-revalidate (hashes change per build, so a
  // cached copy is always the version it was fetched with).
  if (url.pathname.startsWith("/_next/static/")) {
    event.respondWith(
      caches.match(request).then((cached) => {
        const network = fetch(request)
          .then((response) => {
            if (response.ok) {
              const copy = response.clone();
              // Attach cache write to event lifetime to prevent detached write drops
              event.waitUntil(
                caches.open(CACHE_NAME)
                  .then((cache) => cache.put(request, copy))
                  .catch(() => {})
              );
            }
            return response;
          })
          .catch(() => cached);
        return cached ?? network;
      })
    );
  }
});
