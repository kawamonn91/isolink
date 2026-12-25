import assert from "node:assert/strict";
import test from "node:test";
import { appendHistory, mobileUserAgent, validateUrl } from "../src/url-policy.js";

test("validateUrl allows public http and https URLs", () => {
  assert.equal(validateUrl("https://example.com/path?a=1"), "https://example.com/path?a=1");
  assert.equal(validateUrl("  http://example.org  "), "http://example.org/");
});

test("validateUrl rejects non-http schemes", () => {
  assert.throws(() => validateUrl("file:///etc/passwd"));
  assert.throws(() => validateUrl("javascript:alert(1)"));
  assert.throws(() => validateUrl("chrome://settings"));
  assert.throws(() => validateUrl("data:text/html,hi"));
  assert.throws(() => validateUrl(""));
});

test("validateUrl rejects internal hostnames and private IPs", () => {
  for (const bad of [
    "http://localhost:3000",
    "http://foo.localhost/admin",
    "http://printer.local/",
    "http://fw1.hl.internal/",
    "http://127.0.0.1:8080/",
    "http://10.0.0.10:3400/",
    "http://172.16.0.1/",
    "http://192.168.0.1/",
    "http://169.254.169.254/latest/meta-data/",
    "http://100.127.255.254/",
    "http://0.0.0.0/",
    "http://[::1]/",
    "http://[fe80::1]/",
    "http://[fd00::1]/",
    "http://[::ffff:127.0.0.1]/",
  ]) {
    assert.throws(() => validateUrl(bad), `expected rejection for ${bad}`);
  }
});

test("mobileUserAgent hides HeadlessChrome", () => {
  const ua = mobileUserAgent("HeadlessChrome/138.0.7204.49");
  assert.ok(ua.includes("Chrome/138.0.0.0 Mobile"));
  assert.ok(!ua.includes("Headless"));
});

test("appendHistory skips about:blank and consecutive duplicates", () => {
  let h = [];
  h = appendHistory(h, "about:blank");
  h = appendHistory(h, "https://a.example/");
  h = appendHistory(h, "https://a.example/");
  h = appendHistory(h, "https://b.example/");
  assert.deepEqual(h, ["https://a.example/", "https://b.example/"]);
});
