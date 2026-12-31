# 依存関係のセキュリティ監査

- Android CIのPR・push・リリース検証にDependency auditを組み込み、同じ監査を毎日（05:19 JST）と手動でも実行する。
- npm: package-lock.jsonの直接・推移・開発依存をnpm auditで監査。
- Maven: Gradleのdebug/releaseのコンパイル・実行、単体テスト、ビルドスクリプトの解決グラフをOSVに照合。生成された座標一覧をCI成果物として保存。依存解決や監査失敗は成功扱いにしない。
- Python: CIのみのPillowを固定し、OSVで監査する。
- Gradleの依存関係をGitHub Dependency Graphにも定期提出し、Dependabotが対応する脆弱性について警告・修正PRを出せるようにする。npm、Gradle、Python、GitHub Actionsのバージョン更新PRも定期作成する。
- 更新PRの自動マージ: Android CIの単体テスト、Lint、ビルド、ADB、モデル非依存のE2E、監査が成功し、Dependabot本人の未変更のPRヘッド・同一ベースであることを確認。既存の未修正脆弱性が残る場合、Dependabot PRに限りベースとの監査結果を比較し、新規指摘ゼロかつ総指摘数減少を必須とする（通常push・定期・リリース監査は全件厳格）。単一の通常semverパッチ／非0メジャーのマイナー更新に限定してsquash mergeする。ワークフロー更新、メジャー、0.xのマイナー、グループ化更新、ベース更新、テスト失敗、修正バージョンなしは手動レビュー。
- 自動マージの権限を持つworkflow_runはPRコードをcheckout・実行しない。GitHubのAPIからメタデータを確認する。AI E2Eは有料APIを利用するため、手動実行またはmainへの明示的な起動リクエスト変更のみ。依存更新PRや通常pushからは起動しない。
- リリースの公開にはビルド、UI回帰テスト、監査の成功を要求する。依存更新でAPKの新タグや自動リリースは作らない。

## リポジトリ側の設定

GitHubの Settings → Advanced Security（または Code security）で Dependency graph、Dependabot alerts、Dependabot security updates を有効化する。
個人の Settings → Notifications で Dependabot alerts の Email を有効化する。重大な新規アラート・ダイジェストの通知範囲はGitHubの通知設定に従う。Actions失敗通知も有効化できる。
自動マージはGitHub ActionsのGITHUB_TOKENで実行するため、リポジトリ権限・ブランチ保護によって拒否された場合は安全側に倒して手動マージする。個人用PATやメール送信用秘密鍵を新規作成する必要はない。

## 制約

既知の脆弱性情報に基づく検査であり、未知の攻撃、Android OSのネイティブライブラリ、GitHub Actionsの内部依存、Gradle配布物、ランナーOS全体の完全監査ではない。GitHub Actions自体はDependabotの更新対象にするが更新PRは手動レビューする。Dependabotが修正可能な依存関係とOSV/npmの検出結果は一致しない場合がある。脆弱性のある推移依存で自動修正できないものは個別の制約・親依存の更新が必要。

初回監査ではMaven/PyPIの15パッケージ・55の異なるOSVアドバイザリIDを検出した（npmは成功）。修正版がない依存もあるため、修正PRを1件ずつ安全に採用できる差分ゲートを導入する。検出済み脆弱性は引き続き全件監査に失敗として記録される。

アプリ自身のソース・APKについては別の[アプリケーション監査](application-security.md)を必須チェックに含める。
