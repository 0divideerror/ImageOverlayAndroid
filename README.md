# ImageOverlay

**日本語** | [English](README.en.md)

**見たい画像を、見たいアプリの上に。**

Android用のシンプルな画像オーバーレイアプリです。攻略メモ、手順書、チェックリスト、参考画像などを別のアプリの上に浮かべたまま操作できます。

![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?logo=kotlin&logoColor=white)
![Version](https://img.shields.io/badge/version-1.5.2-335E55)
![License](https://img.shields.io/badge/license-non--commercial-blue)

## デモ

<!-- demo:start -->
エミュレーターで撮影したスクリーンショット・操作動画を準備中です。
<!-- demo:end -->

## できること

- **画像を重ねて表示** — 他のアプリを開いても、参考画像を手元に残せます。
- **移動・拡大縮小** — ドラッグで移動、2本指のピンチでサイズ変更。
- **プレビュー拡大** — ピンチまたは倍率ボタンで拡縮し、2本指で移動。元画像の見たい領域を追加読み込みして、細かな編集ができます。
- **非破壊トリミング** — プレビュー上の枠を直接ドラッグ。元画像は変更しません。
- **ページ分割** — 縦長の手順書やレシートを最大16ページに分割し、境界をプレビュー上で調整。隣接ページは0〜50%重ねられます。オーバーレイをタップするとページ送りが表示されます。
- **透明度・タッチ透過** — 初期表示は100%。下のアプリを見ながら操作できます。
- **閉じるボタンの自動非表示** — 画像をタップすると右上に×が現れ、2.5秒後に隠れます。
- **設定の保存** — 選択画像、トリミング、透明度、表示位置・サイズを端末内に保存します。

- **マイセット** — 画像・トリミング・ページ分割（重なりと現在ページを含む）を名前付きで端末内に保存・復元。独立した一覧画面で検索、名前変更、更新、削除ができ、保存日時と画像プレビューも確認できます。元画像は永続コピー・削除しません（検査とデコードの間のみ専用キャッシュに一時コピーします）。

通信権限やストレージ全体のアクセス権限は要求しません。画像や設定を外部に送信する機能はありません。アプリ下部の「アプリについて」でプライバシー、権限の用途、ライセンス全文をオフラインで確認できます。

## インストール

対応環境：Android 9（API 28）以降。

署名済みAPKの配布先は [GitHub Releases](../../releases) を予定しています。現時点ではGitHub Releaseの公開準備中です。Google Playでの配布は行っていません。

1. APKを取得し、Android端末にインストールします。
2. ImageOverlayを開いて空のプレビューをタップして画像を選択します。
3. 画面上部または下部の「オーバーレイ表示」を押し、Androidの設定で「他のアプリの上に重ねて表示」を許可します。

サイドロードしたアプリの権限がAndroidにより制限される場合は、[Googleの制限付き設定の説明](https://support.google.com/android/answer/12623953?hl=ja)を参照してください。アプリの入手元と内容を信頼できる場合にのみ許可してください。

## 言語 / Language

日本語・Englishに対応しています。初期設定は端末の言語（英語以外の未対応言語は日本語）です。アプリ右上の地球アイコンからいつでも切り替えられます。

## 操作方法

| 操作 | 方法 |
| --- | --- |
| 画像選択 | 空のプレビューをタップ、選択済みなら「画像を変更」で差し替え |
| プレビューの拡縮・移動 | ピンチまたは−／＋で拡縮、2本指で移動、「全体表示」でリセット |
| 画像の表示範囲を調整 | プレビューの角・辺をドラッグ |
| トリミング解除 | プレビュー下のトリミング解除アイコンを押す |
| トリミング枠を移動 | プレビューの枠内をドラッグ |
| 縦長画像をページ分割 | プレビュー下の−／＋でページ数を指定し、緑の境界をドラッグ |
| ページの重なり | ページ分割時にスライダーを調整（黄色の範囲は前後両ページに含まれます） |
| マイセット | 「マイセット」で保存・読み込み・削除。元画像を削除すると読み込めなくなります。 |
| ページ切り替え | オーバーレイをタップして‹／›を押す |
| オーバーレイの位置・サイズ | 画像をドラッグ／2本指でピンチ |
| 選択画像を解除 | プレビュー下のゴミ箱アイコンを押す（元画像は削除しません） |
| オーバーレイを閉じる | 画像をタップして×を押す、または通知・アプリ画面の赤い表示終了ボタンから終了 |
| 下のアプリを操作 | タッチ透過を有効化（解除は通知またはアプリ画面から） |

### Androidの制約

- Android 12以降では、タッチ透過中の不透明度がシステムの制約により制限されます。
- セキュリティ上、OSや他のアプリがオーバーレイを非表示にすることがあります。
- 端末再起動後に自動表示はしません。元画像が利用できなくなった場合は再読込時に選択を解除し、表示を終了します。
- 大きい画像は、分割したページだけを元画像から最大2048pxで読み込みます（プレビューは最大1024px）。領域読み込みに対応しない形式や回転情報付き画像は全体を縮小してから切り出します。元画像は変更しません。

## 開発

設計・仕様・Lean 4 による形式検証の範囲は [設計ドキュメント](docs/README.md) を参照してください。

Kotlin / Android SDK / ネイティブView / WindowManager（TYPE_APPLICATION_OVERLAY）/ Foreground Service / Storage Access Framework。

JDK 17、Gradle 8.11.1、Android SDK 35を使用します。

```bash
gradle testDebugUnitTest jacocoDebugUnitTestReport lintDebug assembleDebug
```

GitHub Actionsでもテスト・Lint・APKビルドを実行し、JaCoCoのHTML・XMLカバレッジをArtifactsに保存します。デバッグAPKは [Actions](../../actions) のArtifactsから取得できます（実行成功後）。

開発版のアプリIDは `io.github.zerodivideerror.imageoverlay.preview`、リリース版は `io.github.zerodivideerror.imageoverlay` です。旧版との共存も可能です。デバッグ署名はrunnerごとに変わり得るため、継続利用には同一のリリース署名を推奨します。

### Android E2E テスト
別途 API キーは不要です。専用の破棄可能な Android エミュレーター（API 35、起動済み）へデバッグAPKをインストールし、Python・Pillow・ADBで実際の画面操作を検証します。テストはエミュレーター内のデバッグアプリの設定を書き換えるため、普段使用する端末では実行しないでください。

```bash
adb install -g app/build/outputs/apk/debug/app-debug.apk
python scripts/capture_demo.py --e2e-only
```

GitHub Actions の **Android CI** では、ビルド済みデバッグAPKを再利用して、画像選択、トリミング、ページ送り、選択解除、言語切替、マイセットの更新・名前変更・検索・復元・削除・元画像消失を検証します。動画撮影は **Android E2E and demo** の手動実行から行えます。

### リリース署名
一度だけキーストアを作成（JDKのkeytool、または別の安全な環境で生成）し、ファイルとパスワードを安全にバックアップする。秘密鍵をGitにコミットしないこと。

    keytool -genkeypair -keystore imageoverlay.jks -keyalg RSA -keysize 2048 -validity 10000 -alias imageoverlay

GitHubリポジトリの Settings → Secrets and variables → Actions に次のRepository secretsを設定する。
- ANDROID_KEYSTORE_BASE64: キーストアファイルのBase64（改行なし）
- ANDROID_STORE_PASSWORD
- ANDROID_KEY_ALIAS
- ANDROID_KEY_PASSWORD

Windows PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path .\imageoverlay.jks)))`

`v1.0.0` のようなタグをpushすると署名済みrelease APKを検証し、GitHub Releasesへ公開する（private repositoryならアクセス権限のあるユーザーのみ取得できる）。同じ署名鍵を使い、更新時はversionCodeを増やす。


## ライセンス

[PolyForm Noncommercial 1.0.0 + ImageOverlay追加条項](LICENSE)（ソース公開・非商用）。個人利用、非商用の改変・fork・再配布は可能です。アプリ自体の販売、広告付き派生版、サブスクリプション化、その他の商用利用・商用配布は禁止です。

ただし、アプリを動画・配信・記事などに映すことや、その制作で利用することは、当該コンテンツが広告やスポンサー等で収益化されていても許可します。アプリ自体の収益化は含みません。ソフトウェアの商用利用には著作権者の別途書面による許可が必要です。

正式な利用条件は英語のLICENSEを参照してください。

### e2e フレームワーク（PoC）

既存のADBテストとは別に、[e2e](https://github.com/e2e-inc/e2e) によるAndroid UIテストを導入しました。通常のAndroid CIでは同じ専用エミュレーターでAPIキー不要のロケーター方式を実行し、自然言語操作はローカルのOAuth方式に加え、OpenAI APIキーをGitHub Secretsに登録して **AI-driven Android E2E (opt-in)** を手動実行、または main の明示的な起動リクエストで実行できます（通常CIでは課金しません）。詳細は [e2e/README.md](e2e/README.md) を参照してください。

### Security

- [画像入力のセキュリティレビュー](docs/security-review.md)
- [依存関係監査・自動更新](docs/dependency-security.md)

E2Eフレームワークのケース数：API不要の16ケース、手動のAI駆動8ケース。仕様ID付きの対応表は [e2e/README.md](e2e/README.md) を参照。
