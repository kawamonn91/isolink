# CI/CD と公開

## CI（`.github/workflows/ci.yml`）

PR（main 向け）と main への push のたびに、ジョブ `build` が `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` を行い、デバッグ版の APK とレポートを 14 日残す。
アクションはコミットの SHA で固定している（更新するときは SHA ごと書き換える）。

main は `build` を必須のチェックにして保護している。PR は `gh pr merge --auto --merge` で自動マージを予約する。

## CD（`.github/workflows/release.yml`）

`v` で始まるタグ（`v0.1.0` など）を push すると、ジョブ `release` が次を行う。

1. タグが `app/build.gradle.kts` の `versionName` と合っているか確かめる
2. GitHub Secrets から署名鍵を書き出す
3. 単体テストとリリース版のビルド（R8 で縮める）
4. `apksigner` で署名を確かめ、証明書の SHA-256 がワークフローの `EXPECTED_CERT_SHA256` と同じか見る
5. `isolink-<版>.apk` と `SHA256SUMS` を GitHub Releases に置く

手で動かす（`gh workflow run release.yml`）と、4 までを行ってリリースは作らない。

### GitHub Secrets

| 名前 | 中身 |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | `isolink.jks` を base64 にしたもの |
| `RELEASE_KEYSTORE_PASSWORD` | `keystore.properties` の `storePassword` |
| `RELEASE_KEY_ALIAS` | `keyAlias` |
| `RELEASE_KEY_PASSWORD` | `keyPassword` |

登録（し直し）は `bash scripts/set-release-secrets.sh`。鍵と `keystore.properties` はリポジトリの直下（Git の対象外）と Drive の `G:\マイドライブ\app\isolink\`。

## 新しい版を出す

1. 作業ブランチで `versionCode` を 1 つ上げ、`versionName` を変える。`store/listing.md` のリリースノートも書く
2. PR を作り、CI が通ってマージされるのを待つ
3. main でタグを付けて push する

   ```bash
   git switch main && git pull --ff-only
   git tag v0.1.1 && git push origin v0.1.1
   gh run watch "$(gh run list --workflow release.yml --limit 1 --json databaseId -q '.[0].databaseId')"
   ```

## T-tech Store に出す

Releases の APK を手元に取り、appstore の `publish-app.mjs` で出す（本番の鍵は raspi1 から環境変数にだけ読む。`~/.claude/notes/infra.md` の「T-tech Store のスクリプトを本番に向けて動かす」）。

```bash
gh release download v0.1.1 -R kawamonn91/isolink -p '*.apk' -D "$SP"
cd /c/dev/appstore/web
while IFS='=' read -r k v; do [ -n "$k" ] && export "$k=$v"; done < <(ssh -o BatchMode=yes raspi1 'grep -E "^(NEXT_PUBLIC_SUPABASE_URL|SUPABASE_SERVICE_ROLE_KEY|R2_[A-Z_]+)=" /home/pi/.config/ttech-store/env')
node scripts/publish-app.mjs --apk "$SP/isolink-0.1.1.apk" --notes "…" --publish
```

初めて出したときだけ、名前・説明・カテゴリ（`store/listing.md`）を付け、アイコン（`set-app-icon.mjs --svg store/icon.svg`）とスクリーンショット（`add-screenshot.mjs`）を載せた。
