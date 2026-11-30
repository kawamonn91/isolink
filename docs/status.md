# 確認の記録

## 2026-12-01 エミュレーター（PC の AVD `drivephotos`、x86_64）

デバッグ版で確認した。中の VM は x86_64 版の `libqemu.so` で arm64 のゲストを動かす（CPU を二重にまねるので、実機より遅いとみられる）。

| 確かめたこと | 結果 |
| --- | --- |
| 準備（`alpine:3.22` の取得 → VM の起動 → `apk add chromium font-noto-cjk`） | 通った。約 10 分 |
| VM の起動（2 回目から） | 約 5 秒 |
| 外からのリンク（`ACTION_VIEW`）で開く → Chromium の起動 → 表示（https://example.com/） | 通った。約 83 秒 |
| 2 回目（日本語の Wikipedia） | 約 63 秒。日本語のフォント・スマホ向けのページ（User-Agent）で表示 |
| スクロール（ドラッグ → ホイール） | 動く |
| 「経路」「外で開く」の確認画面 | 出る |

見つけて直したこと:

- **Android の既定の決まりが、アプリから `http://127.0.0.1`（DevTools）への通信を止めていた**（`CLEARTEXT communication to 127.0.0.1 not permitted`）。`res/xml/network_security_config.xml` で 127.0.0.1 だけを許した。端末の外への通信は HTTPS のまま
- 経路の URL が `%E4…` のままで読めなかったので、表示だけ文字に戻した（開くときは元の URL）

まだ確かめていないこと:

- **実機（arm64）**。速さと、arm64 の `libqemu.so` で Chromium が動くか
- タップでリンクを押す、文字の入力、「戻る」、閉じたあとにプロフィールが消えること
- 共有（`ACTION_SEND`）から開く
- アラビア文字などのフォント（今は日本語・中国語・ラテン・キリルだけ。example.com のアラビア語は豆腐になる）
