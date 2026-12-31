# 依存関係のセキュリティ監査

- Android CIのPR・push・リリース検証にDependency auditを組み込み、同じ監査を毎日（05:19 JST）と手動でも実行する。
- npm: package-lock.jsonの直接・推移・開発依存をnpm auditで監査。
- Maven: Gradleのdebug/releaseのコンパイル・実行、単体テスト、ビルドスクリプトの解決グラフをOSVに照合。生成された座標一覧をCI成果物として保存。依存解決や監査失敗は成功扱いにしない。
- Python: CIのみのPillowを固定し、OSVで監査する。
- Gradleの依存関係をGitHub Dependency Graphにも定期提出し、Dependabotが対応する脆弱性について警告・修正PRを出せるようにする。npm、Gradle、Python、GitHub Actionsのバージョン更新PRも定期作成する。
- 更新PRの自動マージ: Android CIの単体テスト、Lint、ビルド、ADB、モデル非依存のE2E、監査が成功し、Dependabot本人の未変更のPRヘッド・同一ベースであることを確認。全PRで実際のベースとの監査結果を比較する。アプリのコンパイル／実行時の指摘は新旧問わず失敗、新規指摘は原則失敗、Dependabot PRは未承認指摘の厳密な減少（またはゼロ）を必須とする。push・定期・リリース監査は期限内の個別承認以外の指摘を失敗扱いとする。単一の通常semverパッチ／非0メジャーのマイナー更新に限定してsquash mergeする。ワークフロー更新、メジャー、0.xのマイナー、グループ化更新、ベース更新、テスト失敗、修正バージョンなしは手動レビュー。
- 自動マージの権限を持つworkflow_runはPRコードをcheckout・実行しない。GitHubのAPIからメタデータを確認する。AI E2Eは有料APIを利用するため、手動実行またはmainへの明示的な起動リクエスト変更のみ。依存更新PRや通常pushからは起動しない。
- リリースの公開にはビルド、UI回帰テスト、監査の成功を要求する。依存更新でAPKの新タグや自動リリースは作らない。

## リポジトリ側の設定

GitHubの Settings → Advanced Security（または Code security）で Dependency graph、Dependabot alerts、Dependabot security updates を有効化する。
個人の Settings → Notifications で Dependabot alerts の Email を有効化する。重大な新規アラート・ダイジェストの通知範囲はGitHubの通知設定に従う。Actions失敗通知も有効化できる。
自動マージはGitHub ActionsのGITHUB_TOKENで実行するため、リポジトリ権限・ブランチ保護によって拒否された場合は安全側に倒して手動マージする。個人用PATやメール送信用秘密鍵を新規作成する必要はない。

## 制約

既知の脆弱性情報に基づく検査であり、未知の攻撃、Android OSのネイティブライブラリ、GitHub Actionsの内部依存、Gradle配布物、ランナーOS全体の完全監査ではない。GitHub Actions自体はDependabotの更新対象にするが更新PRは手動レビューする。Dependabotが修正可能な依存関係とOSV/npmの検出結果は一致しない場合がある。脆弱性のある推移依存で自動修正できないものは個別の制約・親依存の更新が必要。

2026-12-31の監査では、Mavenのビルド時依存55件とCI用PyPI依存1件を検出した（アプリのコンパイル／実行時依存は0件）。ビルド・テスト・CI用の例外は security/dependency-exceptions.json でパッケージ、バージョン、アドバイザリ、スコープ、理由、期限を指定し、90日以内に再評価する。期限切れ・未知の依存区分は失敗。例外があっても検出結果を全件出力する。アプリ依存は例外不可。npmの監査は従来通り厳格。Gradleのバージョンは gradle-version.txt で統一し、PRのベースは当時のGradleで再解決する。

AGP/Kotlin の更新後も残ったビルド時依存については、ルートの `build.gradle.kts` のビルドスクリプト classpath のみで修正版を指定する。Guava（GHSA-xxph-c9ww-hj94）、Commons Lang（GHSA-j288-q9x7-2f5v）、JOSE4j（GHSA-3677-xxcr-wjqv）、JDOM（GHSA-2363-cqg2-863c）、Bouncy Castle 各モジュールを対象とし、アプリの実行時依存は追加しない。CI の実依存解決・OSV監査とAPKビルド・署名検証を必須とし、親プラグイン側で修正版が採用されたら一時的な指定を削除する。

アプリ自身のソース・APKについては別の[アプリケーション監査](application-security.md)を必須チェックに含める。


## オーナー承認済みPRの自動マージ

`Merge approved PRs after CI` は、リポジトリのオーナー自身が作成し、同一リポジトリのブランチから main を対象とする非ドラフトPRのうち、`automerge` ラベルを付けたものだけを処理する。`automerge-after-10` のようなラベルで先行PRのマージを要求できる。ラベルを外すと対象外となる。

- Android CI のビルド・UI回帰・アプリSAST・Maven/Python監査・npm監査、Lean 4 の prove が、現在のヘッドの最新実行・試行ですべて成功した場合だけ squash merge する。失敗・スキップ・未実行・古いベースの結果は通過とみなさない。
- main が進んだ場合、競合がなければヘッドを更新し、必要なCIを明示的に起動する。GITHUB_TOKENによるブランチ更新では通常のイベント起動が抑制されるため、workflow_dispatchを利用する。CIが失敗した場合は修正PRの更新を待つ。
- 権限のあるワークフローは main の信頼済みコードのみを使用する。PRのコード・成果物は実行しない。Dependabotの自動マージと同じ排他グループを使用する。マージ直前にmainとヘッドを再取得し、GitHub APIにヘッドSHAを渡す。
- この仕組みはGitHubのブランチ保護そのものではない。外部の手動マージや直接pushとの完全な競合防止には、GitHub側の厳格な必須チェックとブランチ保護が別途必要。自動マージでリリースタグは作らない。
