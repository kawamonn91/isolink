# 確認の記録

## 2026-12-24 リモート隔離（RBI）化（v0.2.0）

ローカル QEMU（TCG）上での Chromium 実行は実機で重く実用にならなかったため、HomeLab（`pve3` / VM `155` `isolink1`）上の Docker コンテナでネイティブ Chromium を動かすリモート方式へ移行した。

| 確かめたこと | 結果 |
| --- | --- |
| `server/` 単体テスト（`npm test`） | 全 8 件パス |
| `https://isolink.kawamonn.com/healthz` | `200 {"ok":true,"activeSessions":0,"maxSessions":2}` |
| `https://isolink.kawamonn.com/api/ping` | トークンなし `401`、Bearer トークン付き `200` |
| `wss://isolink.kawamonn.com/ws`（`https://example.com`） | 約 1.3 秒で `ready` と初回 JPEG フレーム受信、切断後に残存プロセス・一時ファイルなし |
| SSRF 遮断（コンテナ内からの接続試験） | `10.20.50.10:3400`・`10.20.50.12:587`・`10.20.50.14:80`・`10.20.50.15:22`・`192.168.3.1:80` はすべて DROP タイムアウト、`https://example.com` は `200` |
