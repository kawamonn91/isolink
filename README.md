# Isolink（リンク隔離ビューア）

怪しいリンクを、HomeLab 上の使い捨てコンテナ内の Chromium で開くリモートブラウザ分離（RBI）アプリ（`com.ttech.isolink`）。
ページの HTML・JavaScript はリモートサーバー上の使い捨て Chromium だけで動き、端末に届くのは画面の画像（JPEG）と URL だけ。
セッションごとに新しい一時プロフィールを作成し、閉じると即座にプロセスとプロフィール（Cookie・履歴・キャッシュ）を破棄する。

## しくみ

```
Android アプリ（画面・入力）
  │  WebSocket (WSS) + Bearer トークン認証
  │  生 JPEG バイナリフレーム / 操作 JSON
  ▼
Cloudflare Tunnel (https://isolink.kawamonn.com)
  ▼
HomeLab isolink1 (Docker, read-only, iptables SSRF 遮断)
  └─ 使い捨て Chromium (--headless=new, 一時プロフィール)
```

- サーバー実装は `server/`（Node.js + `ws` + Chromium）。Android アプリは `app/`（Jetpack Compose + OkHttp WebSocket）
- サーバー側の `url-policy.js` とホスト側の `iptables`（`DOCKER-USER` / `INPUT`）で、プライベート IP や HomeLab 内部ネットワークへの SSRF を遮断
- 初回起動時にサーバー URL（既定 `https://isolink.kawamonn.com`）とアクセストークンを設定して利用

## ビルドとテスト

```bash
# サーバー単体テスト
cd server && npm ci && npm test

# Android 単体テスト・ビルド
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

JDK は Temurin 25、サーバーは Node.js 22。

資料: `docs/ci.md`（CI/CD と T-tech Store への公開）、`docs/status.md`、`store/listing.md`
