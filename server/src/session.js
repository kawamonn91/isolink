import { spawn } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import WebSocket from "ws";
import { appendHistory, mobileUserAgent, SAME_TAB_SCRIPT, validateUrl } from "./url-policy.js";

const KEY_MAP = {
  Enter: { key: "Enter", code: "Enter", keyCode: 13, text: "\r" },
  Backspace: { key: "Backspace", code: "Backspace", keyCode: 8 },
  Tab: { key: "Tab", code: "Tab", keyCode: 9 },
};

function clamp(val, min, max, fallback) {
  const n = Number(val);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, Math.round(n)));
}

class CdpClient {
  constructor(wsUrl) {
    this.nextId = 1;
    this.pending = new Map();
    this.closed = false;
    this.onEvent = null;
    this.onClose = null;
    this.ws = new WebSocket(wsUrl);
    this.openPromise = new Promise((resolve, reject) => {
      this.ws.once("open", resolve);
      this.ws.once("error", reject);
    });
    this.ws.on("message", (data) => {
      let msg;
      try {
        msg = JSON.parse(data.toString());
      } catch {
        return;
      }
      if (typeof msg.id === "number") {
        const waiter = this.pending.get(msg.id);
        if (!waiter) return;
        this.pending.delete(msg.id);
        if (msg.error) {
          waiter.reject(new Error(msg.error.message || JSON.stringify(msg.error)));
        } else {
          waiter.resolve(msg.result || {});
        }
        return;
      }
      if (msg.method && this.onEvent) {
        this.onEvent(msg.method, msg.params || {});
      }
    });
    this.ws.on("close", () => this.handleClose(new Error("CDP 接続が閉じました")));
    this.ws.on("error", (err) => this.handleClose(err));
  }

  async waitOpen() {
    await this.openPromise;
  }

  call(method, params = {}, timeoutMs = 15000) {
    if (this.closed) return Promise.reject(new Error("CDP 接続が閉じています"));
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error(`CDP timeout: ${method}`));
      }, timeoutMs);
      this.pending.set(id, {
        resolve: (res) => {
          clearTimeout(timer);
          resolve(res);
        },
        reject: (err) => {
          clearTimeout(timer);
          reject(err);
        },
      });
      this.ws.send(JSON.stringify({ id, method, params }), (err) => {
        if (err) {
          clearTimeout(timer);
          this.pending.delete(id);
          reject(err);
        }
      });
    });
  }

  send(method, params = {}) {
    if (this.closed || this.ws.readyState !== WebSocket.OPEN) return;
    const id = this.nextId++;
    this.ws.send(JSON.stringify({ id, method, params }), () => {});
  }

  handleClose(err) {
    if (this.closed) return;
    this.closed = true;
    for (const waiter of this.pending.values()) {
      waiter.reject(err);
    }
    this.pending.clear();
    if (this.onClose) this.onClose(err);
  }

  close() {
    if (this.closed) return;
    try {
      this.ws.close();
    } catch {
      // ignore
    }
    this.handleClose(new Error("closed"));
  }
}

export class BrowserSession {
  constructor(ws, options = {}) {
    this.ws = ws;
    this.initialUrl = options.url;
    this.width = clamp(options.width, 200, 1200, 390);
    this.height = clamp(options.height, 200, 2400, 800);
    this.idleTimeoutMs = options.idleTimeoutMs ?? 300_000;
    this.maxSessionMs = options.maxSessionMs ?? 900_000;
    this.chromiumBin = options.chromiumBin || process.env.CHROMIUM_BIN || "/usr/bin/chromium";
    this.onEnded = options.onEnded || (() => {});

    this.closed = false;
    this.port = 20_000 + crypto.randomInt(40_000);
    this.profileDir = path.join("/tmp", `isolink-${crypto.randomUUID()}`);
    this.child = null;
    this.cdp = null;
    this.mainFrameId = null;

    this.state = {
      url: "",
      title: "",
      loading: true,
      history: [],
    };

    this.pendingAckId = null;
    this.ackSafetyTimer = null;
    this.idleTimer = null;
    this.maxTimer = null;
  }

  async start() {
    this.maxTimer = setTimeout(() => {
      this.sendJson({ type: "error", message: "セッションの最大時間（15分）に達しました" });
      this.close();
    }, this.maxSessionMs);
    this.resetIdleTimer();

    this.ws.on("message", (data, isBinary) => {
      if (isBinary || this.closed) return;
      this.resetIdleTimer();
      let msg;
      try {
        msg = JSON.parse(data.toString());
      } catch {
        return;
      }
      this.handleClientMessage(msg);
    });
    this.ws.on("close", () => this.close());
    this.ws.on("error", () => this.close());

    try {
      fs.mkdirSync(this.profileDir, { recursive: true });
      const flags = [
        "--headless=new",
        "--no-sandbox",
        "--disable-gpu",
        "--disable-dev-shm-usage",
        "--no-first-run",
        "--no-default-browser-check",
        "--disable-extensions",
        "--disable-sync",
        "--disable-background-networking",
        "--disable-component-update",
        "--disable-features=Translate,MediaRouter,OptimizationHints,AutofillServerCommunication",
        "--disable-breakpad",
        "--mute-audio",
        "--password-store=basic",
        "--lang=ja",
        "--remote-debugging-address=127.0.0.1",
        `--remote-debugging-port=${this.port}`,
        `--window-size=${this.width},${this.height}`,
        `--user-data-dir=${this.profileDir}`,
        "about:blank",
      ];

      this.child = spawn(this.chromiumBin, flags, {
        detached: true,
        stdio: ["ignore", "ignore", "pipe"],
      });
      this.child.stderr?.on("data", () => {
        // stderr を読み捨ててパイプ詰まりを防ぐ
      });
      this.child.on("exit", () => {
        if (!this.closed) {
          this.sendJson({ type: "error", message: "ブラウザプロセスが終了しました" });
          this.close();
        }
      });

      const { browserVersion, wsUrl } = await this.waitForDevTools();
      if (this.closed) return;

      this.cdp = new CdpClient(wsUrl);
      this.cdp.onEvent = (method, params) => this.handleCdpEvent(method, params);
      this.cdp.onClose = () => {
        if (!this.closed) {
          this.sendJson({ type: "error", message: "ブラウザとの内部接続が切れました" });
          this.close();
        }
      };
      await this.cdp.waitOpen();
      if (this.closed) return;

      await this.cdp.call("Page.enable");
      await this.applyViewport(this.width, this.height);
      await this.cdp
        .call("Emulation.setUserAgentOverride", {
          userAgent: mobileUserAgent(browserVersion),
          acceptLanguage: "ja,en;q=0.8",
          platform: "Android",
        })
        .catch(() => {});
      await this.cdp.call("Browser.setDownloadBehavior", { behavior: "deny" }).catch(() => {});
      await this.cdp.call("Page.setDownloadBehavior", { behavior: "deny" }).catch(() => {});
      await this.cdp
        .call("Page.addScriptToEvaluateOnNewDocument", { source: SAME_TAB_SCRIPT })
        .catch(() => {});

      await this.startScreencast();

      const safeUrl = validateUrl(this.initialUrl);
      this.sendJson({ type: "ready", width: this.width, height: this.height });
      this.pushState();
      await this.cdp.call("Page.navigate", { url: safeUrl });
    } catch (err) {
      if (!this.closed) {
        this.sendJson({ type: "error", message: err?.message || "セッションを開始できませんでした" });
        this.close();
      }
    }
  }

  async waitForDevTools() {
    const deadline = Date.now() + 15_000;
    while (Date.now() < deadline) {
      if (this.closed) throw new Error("closed");
      try {
        const verRes = await fetch(`http://127.0.0.1:${this.port}/json/version`);
        if (verRes.ok) {
          const verJson = await verRes.json();
          const listRes = await fetch(`http://127.0.0.1:${this.port}/json/list`);
          if (listRes.ok) {
            const pages = await listRes.json();
            const page = Array.isArray(pages) ? pages.find((p) => p.type === "page" && p.webSocketDebuggerUrl) : null;
            if (page) {
              return {
                browserVersion: verJson.Browser || "",
                wsUrl: page.webSocketDebuggerUrl,
              };
            }
          }
        }
      } catch {
        // retry
      }
      await new Promise((r) => setTimeout(r, 50));
    }
    throw new Error("ブラウザの起動がタイムアウトしました");
  }

  async applyViewport(width, height) {
    this.width = clamp(width, 200, 1200, 390);
    this.height = clamp(height, 200, 2400, 800);
    await this.cdp
      .call("Emulation.setDeviceMetricsOverride", {
        width: this.width,
        height: this.height,
        deviceScaleFactor: 1.5,
        mobile: true,
      })
      .catch(() => {});
  }

  async startScreencast() {
    await this.cdp.call("Page.startScreencast", {
      format: "jpeg",
      quality: 65,
      maxWidth: Math.min(Math.round(this.width * 1.5), 720),
      maxHeight: Math.min(Math.round(this.height * 1.5), 1440),
      everyNthFrame: 1,
    });
  }

  handleCdpEvent(method, params) {
    if (this.closed) return;
    switch (method) {
      case "Page.screencastFrame": {
        const sessionId = params.sessionId;
        if (params.data && this.ws.readyState === WebSocket.OPEN) {
          const buf = Buffer.from(params.data, "base64");
          this.ws.send(buf, { binary: true }, () => {});
        }
        if (sessionId != null) {
          this.pendingAckId = sessionId;
          if (this.ackSafetyTimer) clearTimeout(this.ackSafetyTimer);
          this.ackSafetyTimer = setTimeout(() => this.flushAck(), 1500);
        }
        break;
      }
      case "Page.frameNavigated": {
        const frame = params.frame;
        if (!frame || frame.parentId) return;
        this.mainFrameId = frame.id;
        const url = `${frame.url || ""}${frame.urlFragment || ""}`;
        this.state.url = url;
        this.state.history = appendHistory(this.state.history, url);
        this.pushState();
        this.refreshTitle();
        break;
      }
      case "Page.navigatedWithinDocument": {
        if (params.frameId !== this.mainFrameId) return;
        if (typeof params.url === "string") {
          this.state.url = params.url;
          this.pushState();
        }
        break;
      }
      case "Page.frameStartedLoading": {
        if (!this.mainFrameId || params.frameId === this.mainFrameId) {
          this.state.loading = true;
          this.pushState();
        }
        break;
      }
      case "Page.loadEventFired":
      case "Page.frameStoppedLoading": {
        if (method === "Page.loadEventFired" || params.frameId === this.mainFrameId) {
          this.state.loading = false;
          this.pushState();
          this.refreshTitle();
        }
        break;
      }
      case "Page.javascriptDialogOpening": {
        this.cdp?.send("Page.handleJavaScriptDialog", { accept: false });
        break;
      }
      case "Page.windowOpen": {
        if (typeof params.url === "string") {
          try {
            const safe = validateUrl(params.url);
            this.cdp?.send("Page.navigate", { url: safe });
          } catch {
            // 内部 URL 等は無視
          }
        }
        break;
      }
    }
  }

  flushAck() {
    if (this.ackSafetyTimer) {
      clearTimeout(this.ackSafetyTimer);
      this.ackSafetyTimer = null;
    }
    if (this.pendingAckId != null && this.cdp && !this.cdp.closed) {
      const id = this.pendingAckId;
      this.pendingAckId = null;
      this.cdp.send("Page.screencastFrameAck", { sessionId: id });
    }
  }

  refreshTitle() {
    if (!this.cdp || this.cdp.closed) return;
    this.cdp
      .call("Runtime.evaluate", { expression: "document.title", returnByValue: true })
      .then((res) => {
        if (this.closed) return;
        const title = res?.result?.value;
        if (typeof title === "string" && title !== this.state.title) {
          this.state.title = title;
          this.pushState();
        }
      })
      .catch(() => {});
  }

  handleClientMessage(msg) {
    if (!this.cdp || this.cdp.closed) return;
    switch (msg.type) {
      case "ack": {
        this.flushAck();
        break;
      }
      case "navigate": {
        try {
          const safe = validateUrl(msg.url);
          this.cdp.send("Page.navigate", { url: safe });
        } catch (err) {
          this.sendJson({ type: "error", message: err.message });
        }
        break;
      }
      case "reload": {
        this.cdp.send("Page.reload");
        break;
      }
      case "back": {
        this.cdp
          .call("Page.getNavigationHistory")
          .then((h) => {
            const idx = h.currentIndex;
            if (typeof idx === "number" && idx > 0 && Array.isArray(h.entries)) {
              const entry = h.entries[idx - 1];
              if (entry && typeof entry.id === "number") {
                this.cdp?.send("Page.navigateToHistoryEntry", { entryId: entry.id });
              }
            }
          })
          .catch(() => {});
        break;
      }
      case "tap": {
        const x = Number(msg.x);
        const y = Number(msg.y);
        if (!Number.isFinite(x) || !Number.isFinite(y)) return;
        for (const type of ["mousePressed", "mouseReleased"]) {
          this.cdp.send("Input.dispatchMouseEvent", {
            type,
            x,
            y,
            button: "left",
            clickCount: 1,
          });
        }
        break;
      }
      case "scroll": {
        const x = Number(msg.x);
        const y = Number(msg.y);
        const dx = Number(msg.dx) || 0;
        const dy = Number(msg.dy) || 0;
        if (!Number.isFinite(x) || !Number.isFinite(y)) return;
        this.cdp.send("Input.dispatchMouseEvent", {
          type: "mouseWheel",
          x,
          y,
          deltaX: -dx,
          deltaY: -dy,
        });
        break;
      }
      case "text": {
        if (typeof msg.text === "string" && msg.text.length > 0) {
          this.cdp.send("Input.insertText", { text: msg.text });
        }
        break;
      }
      case "key": {
        const def = KEY_MAP[msg.key];
        if (!def) return;
        for (const type of ["keyDown", "keyUp"]) {
          const params = {
            type,
            key: def.key,
            code: def.code,
            windowsVirtualKeyCode: def.keyCode,
          };
          if (type === "keyDown" && def.text) params.text = def.text;
          this.cdp.send("Input.dispatchKeyEvent", params);
        }
        break;
      }
      case "resize": {
        this.applyViewport(msg.width, msg.height)
          .then(() => this.startScreencast())
          .catch(() => {});
        break;
      }
    }
  }

  resetIdleTimer() {
    if (this.idleTimer) clearTimeout(this.idleTimer);
    this.idleTimer = setTimeout(() => {
      this.sendJson({ type: "error", message: "無操作が続いたためセッションを終了しました" });
      this.close();
    }, this.idleTimeoutMs);
  }

  pushState() {
    this.sendJson({
      type: "state",
      url: this.state.url,
      title: this.state.title,
      loading: this.state.loading,
      history: this.state.history,
    });
  }

  sendJson(obj) {
    if (this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(obj), () => {});
    }
  }

  close() {
    if (this.closed) return;
    this.closed = true;
    if (this.ackSafetyTimer) clearTimeout(this.ackSafetyTimer);
    if (this.idleTimer) clearTimeout(this.idleTimer);
    if (this.maxTimer) clearTimeout(this.maxTimer);

    this.cdp?.close();
    if (this.child && this.child.pid) {
      try {
        process.kill(-this.child.pid, "SIGKILL");
      } catch {
        try {
          this.child.kill("SIGKILL");
        } catch {
          // ignore
        }
      }
    }
    try {
      fs.rmSync(this.profileDir, { recursive: true, force: true });
    } catch {
      // ignore
    }
    try {
      if (this.ws.readyState === WebSocket.OPEN || this.ws.readyState === WebSocket.CONNECTING) {
        this.ws.close();
      }
    } catch {
      // ignore
    }
    this.onEnded();
  }
}
