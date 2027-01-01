# アプリケーション自体のセキュリティ監査

依存関係監査（SCA）と別に、Kotlinソース・最終ビルドの構成・実際の動作を検証する。設計の確認項目はOWASP MASVS/MASTGを参考にしたが、外部認証・全項目適合を意味しない。

| 範囲 | CIの検証 |
|---|---|
| ソース（SAST） | Semgrep CEの固定バージョン・リポジトリ内ルール。プロセス実行・動的ライブラリ、可変PendingIntent、世界読み書き可能な保存、未承認の通信/WebViewの導入、例外の全文ログを検出する。合成の違反例で実際に検出することと全Kotlinソースを走査したことも確認する。 |
| Android標準解析 | debug/releaseのAndroid Lint。エラーはビルド失敗、レポートは保存。 |
| APK構成 | APK Analyzerでマージ後manifestを取得し、debug、署名なしrelease、タグ公開時は実際の署名済みreleaseを監査する。 |
| 権限 | 更新確認専用の INTERNET と既存4権限のみ許可。広範なストレージ権限は不要。Androidのオーバーレイ・フォアグラウンドサービス・通知権限は必要。 |
| IPC | 外部へ公開するのは標準ランチャーのMainActivityのみ。サービス・マイセット・情報画面・アップデート確認画面は非公開。想定外のActivity/Service/Receiver/Provider/Deep Linkを拒否。 |
| プライバシー | バックアップ無効、平文通信無効、リリースのdebuggable/testOnly無効、未承認通信の追加を検知。ファイル提供元の通信はアプリとは区別。 |
| 配布物 | APKの重複・危険なパス、鍵や合成画像のような想定外のファイル、アプリに同梱する予定のないネイティブライブラリ、ライセンスの不整合を検査。APK自体の署名検証は既存CIで別途実施。 |
| 画像・動作 | [画像入力のレビュー](security-review.md)・JUnit・ADB/E2E・Leanの状態モデル。破損データ、URI、エラー時の状態・リソース管理を検証。 |

## 運用

Android CIに `app-sast` とAPKの監査ステップを設け、PR・main・リリースタグで実行する。リリース・Dependabot自動マージの必須チェックにする。検出・実行不能・走査漏れは成功としない。JSONとLintレポートをArtifactsに保存。Semgrepコンテナはバージョン固定、ダイジェストを記録し、ネットワーク遮断・コードとルールだけを読み取り専用マウントする。APIキー不要、外部分析サービスにコードを送らない。スキャナコンテナ自体の依存関係全体の監査はSCAの対象外であり、更新時は確認する。

更新確認のネットワークAPIは UpdateMetadata.kt 内の URL と HttpsURLConnection の2つのimportのみ個別に例外とする。固定HTTPS宛先、リダイレクト拒否、サイズ・時間制限、厳格なメタデータ検証、自動確認は初期ON（明示的にOFFに変更可能）、プレビュー受け取りは初期OFFとする。その他の通信・WebView APIは従来どおり検出する。APKのダウンロードは外部ブラウザを利用し、インストールの署名確認はAndroid標準に委ねる。

## 残る範囲

- 専用SASTは明示したルールの範囲。別名import、リフレクション、複雑なデータフロー、未知のバグを完全検出しない。CodeQL等の一般的なSASTは公開リポジトリ化時に導入を検討する。
- APKを逆コンパイルしての全データフロー検証、端末上の侵入テスト、ネイティブ画像デコーダのファジング、複数OS・端末での長時間メモリ測定はこのゲートに含まれない。
- 実際の画像が機密情報を含む場合、端末・他アプリから見えるオーバーレイ自体を安全に扱う必要がある。
- 不要なThrowable全文ログは、元画像のパス等を含み得るため例外種別だけに変更した。認証・クラウド同期は存在しない。

参考: [OWASP MASVS](https://mas.owasp.org/MASVS/)、[Semgrep CE](https://docs.semgrep.dev/deployment/oss-deployment)、[APK Analyzer](https://developer.android.com/tools/apkanalyzer)。

