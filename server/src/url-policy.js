import net from "node:net";

/**
 * ページが新しい窓を開こうとしたら同じ画面で開くスクリプト
 */
export const SAME_TAB_SCRIPT = `
(() => {
  window.open = function (u) { if (u) location.href = u; return null; };
  document.addEventListener('click', (e) => {
    const a = e.target && e.target.closest ? e.target.closest('a[target]') : null;
    if (a) a.removeAttribute('target');
  }, true);
})();
`;

function isPrivateIPv4(ip) {
  const parts = ip.split(".").map(Number);
  if (parts.length !== 4 || parts.some((n) => Number.isNaN(n) || n < 0 || n > 255)) {
    return true;
  }
  const [a, b] = parts;
  if (a === 0) return true; // 0.0.0.0/8
  if (a === 10) return true; // 10.0.0.0/8
  if (a === 127) return true; // 127.0.0.0/8
  if (a === 169 && b === 254) return true; // 169.254.0.0/16 link-local
  if (a === 172 && b >= 16 && b <= 31) return true; // 172.16.0.0/12
  if (a === 192 && b === 168) return true; // 192.168.0.0/16
  if (a === 100 && b >= 64 && b <= 127) return true; // 100.64.0.0/10 CGNAT
  return false;
}

function isPrivateIPv6(ip) {
  const lower = ip.toLowerCase().split("%")[0];
  if (lower === "::" || lower === "::1") return true;
  // IPv4-mapped IPv6 (e.g. ::ffff:127.0.0.1 or ::ffff:7f00:1)
  if (lower.startsWith("::ffff:")) {
    const tail = lower.slice(7);
    if (net.isIPv4(tail)) return isPrivateIPv4(tail);
    const hexMatch = tail.match(/^([0-9a-f]{1,4}):([0-9a-f]{1,4})$/);
    if (hexMatch) {
      const hi = parseInt(hexMatch[1], 16);
      const lo = parseInt(hexMatch[2], 16);
      const ipv4 = `${(hi >> 8) & 0xff}.${hi & 0xff}.${(lo >> 8) & 0xff}.${lo & 0xff}`;
      return isPrivateIPv4(ipv4);
    }
  }
  // fc00::/7 (ULA: fc00..fdff)
  if (/^f[cd][0-9a-f]{2}:/.test(lower) || /^f[cd][0-9a-f]{0,2}$/.test(lower)) return true;
  // fe80::/10 (link-local: fe80..febf)
  if (/^fe[89ab][0-9a-f]:/.test(lower) || /^fe[89ab][0-9a-f]?$/.test(lower)) return true;
  return false;
}

/**
 * 外部公開用 URL として妥当か検証する。
 * 不正な場合は Error をスローし、妥当な場合は正規化した URL 文字列を返す。
 */
export function validateUrl(raw) {
  if (typeof raw !== "string" || !raw.trim()) {
    throw new Error("URL が空です");
  }
  let parsed;
  try {
    parsed = new URL(raw.trim());
  } catch {
    throw new Error("URL の形式が正しくありません");
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    throw new Error("http または https の URL のみ開けます");
  }
  let host = parsed.hostname.toLowerCase();
  if (!host) {
    throw new Error("ホスト名が空です");
  }
  if (host.startsWith("[") && host.endsWith("]")) {
    host = host.slice(1, -1);
  }
  if (
    host === "localhost" ||
    host.endsWith(".localhost") ||
    host.endsWith(".local") ||
    host.endsWith(".internal")
  ) {
    throw new Error("内部ネットワークのホストは開けません");
  }
  const ipVer = net.isIP(host);
  if (ipVer === 4 && isPrivateIPv4(host)) {
    throw new Error("プライベートまたはローカル IP アドレスは開けません");
  }
  if (ipVer === 6 && isPrivateIPv6(host)) {
    throw new Error("プライベートまたはローカル IPv6 アドレスは開けません");
  }
  return parsed.toString();
}

/**
 * HeadlessChrome を隠した Android モバイル用 User-Agent を生成する。
 */
export function mobileUserAgent(browserVersion) {
  const version =
    typeof browserVersion === "string" && browserVersion.includes("/")
      ? browserVersion.split("/")[1]
      : "131.0.0.0";
  const major = (version || "131").split(".")[0] || "131";
  return `Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${major}.0.0.0 Mobile Safari/537.36`;
}

/**
 * リダイレクト経路を記録する（about:blank 除外、連続重複をまとめる）。
 */
export function appendHistory(history, url, limit = 30) {
  if (!url || url === "about:blank") return history;
  if (history.length > 0 && history[history.length - 1] === url) return history;
  const next = [...history, url];
  return next.length > limit ? next.slice(next.length - limit) : next;
}
