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
    try { process.kill(-this.proc.pid!, "SIGTERM"); } catch { this.proc.kill("SIGTERM"); }
    this.proc = null;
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
