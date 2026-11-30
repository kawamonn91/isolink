# Isolink（リンク隔離ビューア）

怪しいリンクを、スマホの中の使い捨ての Linux（VM）で開く Android アプリ（`com.ttech.isolink`）。
ページの HTML・JavaScript は VM の中の Chromium だけで動き、端末に届くのは画面の画像（JPEG）と URL だけ。
閉じると Chromium のプロフィール（Cookie・履歴・キャッシュ）を捨てる。ダウンロードは VM の中にも保存しない。

**試作（0.x）。** 「とりあえず動く前提で作る」方針で作った。速さと実機での動作はまだ確かめていない（下の「状況」）。

## しくみ

```
Android のアプリ（画面・入力）
  │  DevTools Protocol（WebSocket）… 画面の画像・URL・操作だけが通る
  │  127.0.0.1:<毎回ちがうポート>  ← QEMU のポート転送（hostfwd）
  ▼
QEMU（TCG。root なし）── VM（Pocket Linux と同じカーネル・pocket-agent）
  └─ コンテナ browser（Alpine + Chromium + 日本語フォント）
       └─ chromium --headless --remote-debugging-address=127.0.0.1
            pocket-agent の proxy が 10.0.2.15:<ポート> → 127.0.0.1:<ポート> をつなぐ
```

- VM の中身（`libqemu.so`・カーネル・`system.erofs`・`data.img.gz`）は **Pocket Linux の GitHub Releases** から取ってくる（`vm/artifacts.properties` の版と SHA-256。ビルドの `prepareVmArtifacts`）。VM 側を変えるときは Pocket Linux で作り、ここの版を上げる
- `app/src/main/java/com/ttech/isolink/vm/` と `engine/RegistryClient.kt` などは Pocket Linux からの写し（パッケージ名だけ変えた）。制御用チャンネルの約束事は Pocket Linux の `docs/vm-protocol.md`
- 初回の「準備」で Docker Hub の `alpine:3.22` を取り、`apk add chromium font-noto-cjk` を入れる（`BrowserCommands.INSTALL_SCRIPT`）
- 開くたびに Chromium を起動し、閉じると止める。次の起動の前にプロフィールのフォルダを消す
- 画面は `Page.startScreencast`、操作は `Input.dispatchMouseEvent`（押す・ホイール）と `Input.insertText`
- ページが新しい窓を開こうとしたら、同じ画面で開く。`alert` などは自動で閉じる
- リダイレクトの経路（メインフレームの移動）を記録し、「経路」で見られる。「外で開く」は確認してから、ほかのブラウザ（このアプリ以外）に渡す

## 守れること・守れないこと

- 守れる: ブラウザの脆弱性を突かれても、実行されるのは VM の中。端末のファイル・アプリ・Cookie には届かない。閉じれば痕跡も消える
- 守れない: **偽のログイン画面に入力したパスワード**（画面上で注意を出している）。VM の中の通信は端末の回線から出るので、IP アドレスは相手に見える。QEMU 自体の脆弱性はゼロではない
- DevTools のポートは端末の 127.0.0.1 に出るので、端末のほかのアプリからも届く（ポートは毎回ランダム）

## ビルドとテスト

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

JDK は Temurin 25。初回のビルドで VM の生成物（約 60 MB）を取ってくる（`vm/prebuilt/`、Git の対象外）。

## 状況（2026-12-01）

- エミュレーター（x86_64 の AVD）で、準備（約 10 分）とページの表示（Chromium の起動から約 60〜80 秒）を確認した（`docs/status.md`）
- **実機（arm64）では未確認**。TCG の上の Chromium なので、ページの表示には数十秒かかる見込み

資料: `docs/ci.md`（CI/CD と T-tech Store への公開）、`store/listing.md`（掲載文）
