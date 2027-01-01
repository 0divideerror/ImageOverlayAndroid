# 開発者向けガイド

[アプリ紹介](../README.md) · **日本語** | [English](development.en.md)

## 開発環境・ビルド

設計・仕様・Lean 4 による形式検証の範囲は [設計ドキュメント](README.md) を参照してください。

Kotlin / Android SDK / ネイティブView / WindowManager（TYPE_APPLICATION_OVERLAY）/ Foreground Service / Storage Access Framework。

JDK 17、Gradle 9.5.0、Android SDK 35を使用します。

```bash
gradle testDebugUnitTest jacocoDebugUnitTestReport lintDebug assembleDebug
```

Kotlinの整形にはktlint 1.8.0を使用します。アプリとUIドライバーのソース、テスト、Gradle Kotlin DSLが対象です。整形だけの変更は機能変更と別にコミットしてください。英語のKDocと、期待する動作を示すバッククォート付きのテスト名を維持します。CIでは整形チェックとAndroid Lintの両方を実行します。ktlintの依存関係はAPKから分離し、Maven監査に含めます。

```bash
gradle ktlintFormat
gradle ktlintCheck
```

GitHub Actionsでもテスト・Lint・APKビルドを実行し、JaCoCoのHTML・XMLカバレッジをArtifactsに保存します。デバッグAPKは [Actions](../../../actions) のArtifactsから取得できます（実行成功後）。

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

### e2e フレームワーク（PoC）

既存のADBテストとは別に、[e2e](https://github.com/e2e-inc/e2e) によるAndroid UIテストを導入しました。通常のAndroid CIでは同じ専用エミュレーターでAPIキー不要のロケーター方式を実行し、自然言語操作はローカルのOAuth方式に加え、OpenAI APIキーをGitHub Secretsに登録して **AI-driven Android E2E (opt-in)** を手動実行、または main の明示的な起動リクエストで実行できます（通常CIでは課金しません）。詳細は [e2e/README.md](../e2e/README.md) を参照してください。

### Security

- [アプリケーション自体の監査](application-security.md)

- [画像入力のセキュリティレビュー](security-review.md)
- [依存関係監査・自動更新](dependency-security.md)

E2Eフレームワークのケース数：API不要の16ケース、手動のAI駆動8ケース。仕様ID付きの対応表は [e2e/README.md](../e2e/README.md) を参照。

## デモの撮影

専用エミュレーター上で `python scripts/capture_demo.py --demo-only` を実行すると、合成サンプル画像を使った実画面の動画・スクリーンショットを生成します。GitHub Actionsの **Android E2E and demo** はデモを撮影し、日英README・操作ガイドへ反映します。通常CIの回帰テストは `--e2e-only` で独立実行します。

## リリースノート

バージョン更新時に `release-notes/<versionName>.json` を追加し、変更分類・日英の利用者向け説明を記載する。通常CIでバージョン一致と日英の記述を検証し、MarkdownのプレビューをArtifactsに保存する。公開用タグに対してのみ、署名・テスト・監査を通過後、日英のリリースノートとAPKのSHA-256を含む `latest.json` を自動生成する。Pagesにも同じ素材を再利用できる。タグは公開承認後に作成する。
