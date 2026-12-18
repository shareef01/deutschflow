import http from "node:http";

/**
 * A loopback reverse proxy in front of a test `next start`, so a test can inject faults on
 * exactly the request it names - including requests the service worker makes itself, which
 * Playwright's own routing cannot reach on Firefox and WebKit.
 *
 * A rule matches a path and is consumed in order: each request to that path takes the next
 * action in `actions`; once they are used up the request is passed through. Actions:
 *   "pass"           forward to the real server
 *   "login"          answer 307 -> /login (what the auth gate does for a bad session)
 *   "redirect:/x"    answer 307 -> /x
 *   "drop"           destroy the connection (the request fails in the page / worker)
 *   "dropAll"        like "drop", and stays in force for every later request to the path (browsers
 *                    retry a reset request a engine-dependent number of times; Firefox 9+)
 *   {delayMs, then}  wait, then do `then`
 * `offline = true` destroys every connection, whatever the rules say.
 */
type Action = "pass" | "login" | "drop" | "dropAll" | `redirect:${string}` | { delayMs: number; then: Action };

export class FaultProxy {
  private server: http.Server | null = null;
  private rules = new Map<string, Action[]>();
  offline = false;
  readonly log: string[] = [];

  constructor(readonly port: number, readonly target: number) {}
  get origin() { return `http://localhost:${this.port}`; }

  /** Forget every rule and the log, and come back online. Leftover actions must not leak between tests. */
  reset() { this.rules.clear(); this.log.length = 0; this.offline = false; }

  script(path: string, ...actions: Action[]) { this.rules.set(path, actions); }
  hits(path: string) { return this.log.filter((l) => l === path).length; }

  async start() {
    this.server = http.createServer((req, res) => void this.handle(req, res));
    await new Promise<void>((resolve) => this.server!.listen(this.port, "127.0.0.1", resolve));
  }

  async stop() {
    const s = this.server; this.server = null;
    if (!s) return;
    s.closeAllConnections();
    await new Promise<void>((resolve) => s.close(() => resolve()));
  }

  private async handle(req: http.IncomingMessage, res: http.ServerResponse) {
    const url = new URL(req.url || "/", "http://x");
    const path = url.pathname;
    // The Next router's background prefetches (`?_rsc=`) share a path with the navigation
    // being steered; they must neither consume a rule nor be counted as the navigation.
    const background = url.searchParams.has("_rsc");
    if (!background) this.log.push(path);
    if (this.offline) { req.socket.destroy(); return; }
    let action: Action = "pass";
    const queue = background ? undefined : this.rules.get(path);
    if (queue && queue.length) action = queue[0] === "dropAll" ? "dropAll" : queue.shift()!;
    while (typeof action === "object") {
      const delayed: { delayMs: number; then: Action } = action;
      await new Promise((r) => setTimeout(r, delayed.delayMs));
      action = delayed.then;
    }
    if (action === "drop" || action === "dropAll") { req.socket.destroy(); return; }
    if (action === "login" || action.startsWith("redirect:")) {
      res.writeHead(307, { Location: action === "login" ? "/login" : action.slice("redirect:".length), "Cache-Control": "no-store" });
      res.end();
      return;
    }
    const upstream = http.request({ host: "127.0.0.1", port: this.target, path: req.url, method: req.method, headers: req.headers }, (u) => {
      res.writeHead(u.statusCode || 502, u.headers);
      u.pipe(res);
    });
    upstream.on("error", () => { req.socket.destroy(); });
    req.pipe(upstream);
  }
}
