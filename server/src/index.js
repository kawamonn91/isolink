import crypto from "node:crypto";
import http from "node:http";
import { pathToFileURL } from "node:url";
import { WebSocketServer } from "ws";
import { BrowserSession } from "./session.js";
import { validateUrl } from "./url-policy.js";

function sha256(str) {
  return crypto.createHash("sha256").update(str).digest();
}

function isAuthorized(req, expectedTokenHash) {
  const header = req.headers["authorization"];
  if (typeof header !== "string") return false;
  const match = header.match(/^Bearer\s+(.+)$/i);
  if (!match) return false;
  const actualHash = sha256(match[1].trim());
  return crypto.timingSafeEqual(actualHash, expectedTokenHash);
}

function rejectUpgrade(socket, statusCode, statusText, message) {
  const body = JSON.stringify({ error: message });
  socket.write(
    `HTTP/1.1 ${statusCode} ${statusText}\r\n` +
      "Content-Type: application/json\r\n" +
      `Content-Length: ${Buffer.byteLength(body)}\r\n` +
      "Connection: close\r\n\r\n" +
      body,
  );
  socket.destroy();
}

export function createServer(options = {}) {
  const authToken = options.authToken ?? process.env.ISOLINK_AUTH_TOKEN;
  if (!authToken || !authToken.trim()) {
    throw new Error("ISOLINK_AUTH_TOKEN が設定されていません");
  }
  const expectedTokenHash = sha256(authToken.trim());
  const maxSessions = Number(options.maxSessions ?? process.env.MAX_SESSIONS ?? 2);
  const idleTimeoutMs = Number(options.idleTimeoutMs ?? process.env.IDLE_TIMEOUT_MS ?? 300_000);
  const maxSessionMs = Number(options.maxSessionMs ?? process.env.MAX_SESSION_MS ?? 900_000);
  const SessionClass = options.SessionClass ?? BrowserSession;

  const activeSessions = new Set();
  const wss = new WebSocketServer({ noServer: true });

  const server = http.createServer((req, res) => {
    const url = new URL(req.url || "/", "http://localhost");
    if (req.method === "GET" && url.pathname === "/healthz") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify({
          ok: true,
          activeSessions: activeSessions.size,
          maxSessions,
        }),
      );
      return;
    }

    if (req.method === "GET" && url.pathname === "/api/ping") {
      if (!isAuthorized(req, expectedTokenHash)) {
        res.writeHead(401, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ error: "unauthorized" }));
        return;
      }
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify({
          ok: true,
          activeSessions: activeSessions.size,
          maxSessions,
        }),
      );
      return;
    }

    res.writeHead(404, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ error: "not_found" }));
  });

  server.on("upgrade", (req, socket, head) => {
    const reqUrl = new URL(req.url || "/", "http://localhost");
    if (reqUrl.pathname !== "/ws") {
      rejectUpgrade(socket, 404, "Not Found", "not_found");
      return;
    }
    if (!isAuthorized(req, expectedTokenHash)) {
      rejectUpgrade(socket, 401, "Unauthorized", "unauthorized");
      return;
    }
    if (activeSessions.size >= maxSessions) {
      rejectUpgrade(socket, 503, "Service Unavailable", "too_many_sessions");
      return;
    }
    const rawTarget = reqUrl.searchParams.get("url");
    let safeTarget;
    try {
      safeTarget = validateUrl(rawTarget);
    } catch (err) {
      rejectUpgrade(socket, 400, "Bad Request", err.message);
      return;
    }

    const width = reqUrl.searchParams.get("width");
    const height = reqUrl.searchParams.get("height");

    wss.handleUpgrade(req, socket, head, (ws) => {
      ws.isAlive = true;
      ws.on("pong", () => {
        ws.isAlive = true;
      });

      let session;
      session = new SessionClass(ws, {
        url: safeTarget,
        width,
        height,
        idleTimeoutMs,
        maxSessionMs,
        onEnded: () => {
          activeSessions.delete(session);
        },
      });
      activeSessions.add(session);
      session.start();
    });
  });

  const pingInterval = setInterval(() => {
    for (const session of activeSessions) {
      const ws = session.ws;
      if (!ws) continue;
      if (ws.isAlive === false) {
        session.close();
        continue;
      }
      ws.isAlive = false;
      try {
        ws.ping();
      } catch {
        session.close();
      }
    }
  }, 25_000);
  pingInterval.unref();

  async function shutdown() {
    clearInterval(pingInterval);
    for (const session of [...activeSessions]) {
      session.close();
    }
    await new Promise((resolve) => server.close(() => resolve()));
  }

  return { server, activeSessions, shutdown };
}

const isMain =
  process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;

if (isMain) {
  const port = Number(process.env.PORT ?? 3600);
  const { server, shutdown } = createServer();
  server.listen(port, "0.0.0.0", () => {
    console.log(`isolink-server listening on :${port}`);
  });
  for (const sig of ["SIGTERM", "SIGINT"]) {
    process.on(sig, () => {
      shutdown().finally(() => process.exit(0));
    });
  }
}
