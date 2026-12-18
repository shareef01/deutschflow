import { spawn, type ChildProcess } from "node:child_process";
import { createConnection } from "node:net";
import { TEST_PASSWORD, TEST_SESSION_SECRET } from "../global-setup";

/**
 * A production `next start` the test owns, so it can really stop it. Browser
 * "offline" emulation does not reliably reach a service worker's own fetches on
 * every engine; a server that is gone is offline everywhere. Loopback only, the
 * suite's test credentials, no Redis.
 */
export class TestServer {
  proc: ChildProcess | null = null;
  constructor(readonly dir: string, readonly port: number, readonly extraEnv: Record<string, string> = {}) {}

  get origin() { return `http://localhost:${this.port}`; }

  async start() {
    this.proc = spawn("node_modules/.bin/next", ["start", "-H", "127.0.0.1", "-p", String(this.port)], {
      cwd: this.dir,
      env: {
        ...process.env,
        SITE_PASSWORD: TEST_PASSWORD,
        SESSION_SECRET: TEST_SESSION_SECRET,
        DEUTSCHFLOW_LOCAL_AUTH: "1",
        UPSTASH_REDIS_REST_URL: "", UPSTASH_REDIS_REST_TOKEN: "",
        REDIS_REST_URL: "", REDIS_REST_TOKEN: "", KV_REST_API_URL: "", KV_REST_API_TOKEN: "",
        ...this.extraEnv,
      },
      stdio: "ignore",
      detached: true, // own process group, so stop() also ends the forked next-server
    });
    await this.waitFor(true);
  }

  async stop() {
    if (!this.proc) return;
    // SIGKILL, not SIGTERM: a gracefully draining server keeps answering on connections
    // the browser already holds open (keep-alive), so "stopped" was not offline and a
    // request meant to fail was still served. Killing the group ends every connection.
    const proc = this.proc;
    this.proc = null;
    const exited = new Promise<void>((resolve) => proc.once("exit", () => resolve()));
    try { process.kill(-proc.pid!, "SIGKILL"); } catch { proc.kill("SIGKILL"); }
    await Promise.race([exited, new Promise((r) => setTimeout(r, 5_000))]);
    await this.waitFor(false);
  }

  private portOpen(): Promise<boolean> {
    return new Promise((resolve) => {
      const s = createConnection({ port: this.port, host: "127.0.0.1" }, () => { s.destroy(); resolve(true); });
      s.on("error", () => resolve(false));
    });
  }

  /** TCP-open is not ready: a booting server refuses requests and the old worker would answer from cache. */
  private async httpReady(): Promise<boolean> {
    try {
      return (await fetch(`http://127.0.0.1:${this.port}/login`, { redirect: "manual" })).status === 200;
    } catch {
      return false;
    }
  }

  private async waitFor(open: boolean) {
    for (let i = 0; i < 300; i++) {
      if (open ? await this.httpReady() : !(await this.portOpen())) return;
      await new Promise((r) => setTimeout(r, 200));
    }
    throw new Error(`server did not ${open ? "start" : "stop"}`);
  }
}

/**
 * Waits until the page is controlled by the worker. A page that loads in the narrow
 * window between the worker's activation and its claim can stay uncontrolled until
 * the next load, so a bounded number of reloads is allowed and every extra one is
 * recorded as an annotation, never silently absorbed.
 */
export async function ensureControlled(page: import("@playwright/test").Page, info: import("@playwright/test").TestInfo, attempts = 3) {
  for (let i = 1; i <= attempts; i++) {
    const controlled = await page
      .waitForFunction(() => navigator.serviceWorker.controller !== null, undefined, { timeout: 10_000 })
      .then(() => true, () => false);
    if (controlled) {
      if (i > 1) info.annotations.push({ type: "reloads-to-control", description: String(i - 1) });
      return;
    }
    if (i < attempts) await page.reload();
  }
  throw new Error(`page not controlled by the service worker after ${attempts} attempts`);
}
