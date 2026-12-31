# 定期リリース / Scheduled releases

- リリース準備は原則週1回。アプリ・実行時依存関係等の配布対象が変わらなければスキップする。CIやREADMEだけの変更では新しいAPKを出す必要はない。
- 準備PRで `app/build.gradle.kts` の versionName と versionCode（必ず増加）を更新し、新しい `release-notes/<versionName>.json` に利用者向けの変更点を日英で記載する。新機能は原則minor、不具合・セキュリティ修正はpatch。重大な非互換変更を自動でmajorにしない。
- 同じPRで `release-notes/next-release.json` に `{"versionName":"1.6.0","versionCode":12}` のように候補を記録する。これは例であり、実際の値は最新リリースとmainを確認して決定する。
- 通常のPR CI（Androidビルド、Lint、テスト、監査、UI回帰、Lean等）がすべて合格してから準備PRをマージする。準備PRには本体の仕様変更を混ぜない。
- `Scheduled release` は毎日21:17 JSTに候補を確認する。週次準備PRがない限り実行はほぼno-op。すでに公開済みならスキップする。
- 準備マーカーを更新したmainのコミットを対象にし、その後mainに入った変更は次回リリースへ回す。Lean検証を行い、既存タグを上書きせず、タグを作成したら既存Android CIを明示的にdispatchする。署名・ビルド・回帰・監査の成功後にだけRelease公開される。
- CI失敗で未公開のタグが残った場合は同じコミットを次回自動再試行する。タグは移動せず、実装修正が必要なら新しいversionCode/versionNameを準備する。既存リリースやアラートを削除しない。
- 緊急リリースは自動対象と同じ準備PRを用い、合格後に Scheduled release を明示実行できる。
- GitHubのprivate設定を変更しない。配布先のDriveへのコピーは配布処理として別途扱う。

## English

Prepare one release PR per week only when distributable changes exist. Increment both version fields, provide bilingual notes and update `release-notes/next-release.json`. Require the existing CI and formal specification checks before merging. The daily scheduled workflow selects the exact main snapshot that changed the marker, validates metadata and version monotonicity, runs Lean, creates an immutable tag, and explicitly dispatches the existing signed Android release workflow. Already-published releases are skipped; failed tagged builds are retried without moving the tag. Only successful signed release CI may publish the APK and metadata. The private repository remains private.
