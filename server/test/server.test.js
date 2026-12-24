import assert from "node:assert/strict";
import test from "node:test";
import WebSocket from "ws";
import { createServer } from "../src/index.js";

class MockSession {
  constructor(ws, options) {
    this.ws = ws;
    this.options = options;
    this.closed = false;
  }

  start() {
    this.ws.send(JSON.stringify({ type: "ready", width: 390, height: 800 }));
    this.ws.on("close", () => this.close());
  }

  close() {
    if (this.closed) return;
    this.closed = true;
    try {
      this.ws.close();
    } catch {
      // ignore
    }
    this.options.onEnded();
  }
}

async function startTestServer(maxSessions = 1) {
  const ctx = createServer({
    authToken: "secret-token-123",
    maxSessions,
    SessionClass: MockSession,
  });
  await new Promise((resolve) => ctx.server.listen(0, "127.0.0.1", resolve));
  const { port } = ctx.server.address();
  return { ...ctx, baseUrl: `http://127.0.0.1:${port}`, wsBase: `ws://127.0.0.1:${port}` };
}

test("GET /healthz returns 200 without auth", async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.shutdown());

  const res = await fetch(`${srv.baseUrl}/healthz`);
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.activeSessions, 0);
});

test("GET /api/ping requires valid bearer token", async (t) => {
  const srv = await startTestServer();
  t.after(() => srv.shutdown());

  const noAuth = await fetch(`${srv.baseUrl}/api/ping`);
  assert.equal(noAuth.status, 401);

  const badAuth = await fetch(`${srv.baseUrl}/api/ping`, {
    headers: { Authorization: "Bearer wrong" },
  });
  assert.equal(badAuth.status, 401);

  const okAuth = await fetch(`${srv.baseUrl}/api/ping`, {
    headers: { Authorization: "Bearer secret-token-123" },
  });
  assert.equal(okAuth.status, 200);
  const body = await okAuth.json();
  assert.equal(body.ok, true);
});

test("WS /ws rejects unauthorized, invalid URL, and enforces maxSessions", async (t) => {
  const srv = await startTestServer(1);
  t.after(() => srv.shutdown());

  // 401 without token
  await assert.rejects(
    () =>
      new Promise((resolve, reject) => {
        const ws = new WebSocket(`${srv.wsBase}/ws?url=https%3A%2F%2Fexample.com`);
        ws.once("open", resolve);
        ws.once("error", reject);
      }),
    /401/,
  );

  // 400 with private IP
  await assert.rejects(
    () =>
      new Promise((resolve, reject) => {
        const ws = new WebSocket(`${srv.wsBase}/ws?url=http%3A%2F%2F10.20.50.10`, {
          headers: { Authorization: "Bearer secret-token-123" },
        });
        ws.once("open", resolve);
        ws.once("error", reject);
      }),
    /400/,
  );

  // Valid connection succeeds
  const ws1 = new WebSocket(`${srv.wsBase}/ws?url=https%3A%2F%2Fexample.com`, {
    headers: { Authorization: "Bearer secret-token-123" },
  });
  const firstMsg = await new Promise((resolve, reject) => {
    ws1.once("message", (d) => resolve(JSON.parse(d.toString())));
    ws1.once("error", reject);
  });
  assert.equal(firstMsg.type, "ready");
  assert.equal(srv.activeSessions.size, 1);

  // Second connection hits maxSessions=1 -> 503
  await assert.rejects(
    () =>
      new Promise((resolve, reject) => {
        const ws2 = new WebSocket(`${srv.wsBase}/ws?url=https%3A%2F%2Fexample.com`, {
          headers: { Authorization: "Bearer secret-token-123" },
        });
        ws2.once("open", resolve);
        ws2.once("error", reject);
      }),
    /503/,
  );

  ws1.close();
  await new Promise((r) => setTimeout(r, 50));
  assert.equal(srv.activeSessions.size, 0);
});
