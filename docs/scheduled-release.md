# 配布手順 / Release channels

機能・依存更新・デモ・版の準備は `develop` 宛て。通常の自動マージはこのブランチだけが対象。既存の `main` は信頼済みの署名処理と正式版の基準として維持する。新規機能を直接入れない。

| 系列 | 条件 | 配布先 |
|---|---|---|
| preview | develop の現在のHEADで全検証成功 | prerelease、タグ preview-X.Y.Z-CODE、Drive ImageOverlay/preview、公式Pages preview.json |
| stable | 昇格後のmain、準備済みで未公開の版、全検証成功 | latest release、タグ vX.Y.Z、Drive ImageOverlay/stable、公式Pages latest.json |

1. 原則週1回、配布対象の変更があるときだけ、develop向けの準備PRで `android/app/build.gradle.kts` の版、日英の `release-notes/X.Y.Z.json`、`release-notes/next-release.json` を揃える。機能追加はminor、修正はpatchを基本とする。ファイル内のversionCodeは準備版の管理番号。配布時は両系列共通のAndroid CI実行番号×100＋試行番号（1〜99）をAPKと更新情報に使用する。
   開発版の実際のversionNameは、準備済みの番号と公開済み最新正式版の次のpatchの大きい方に `-preview` を付加する。CIとmainの署名検証は同じ計算を独立して実行し、公開時点で正式版以下の開発版を拒否する。正式版の版・マーカー・リリースノートは従来どおり準備PRで明示する。
2. 日曜21時17分（日本時間）の定期処理または手動実行で、マーカーと配布対象の変更があり、develop先端に検証済みpreviewがある場合に昇格PRを作る。GitHub ActionsによるPR作成が許可されている必要がある。既存PRを重複作成しない。最新headのAndroid CI・Leanを確認し、履歴を保つmerge commitで昇格する。
3. mainへの昇格時に正式版の候補を確認し、毎日21時17分にも再確認する。準備済みのmainで署名用Android CIを起動し、同一SHAの実行が全検証成功するまで待機した後、署名ワークフローを明示的に起動する。GITHUB_TOKENから起動したCIの後続イベントには依存しない。タグ作成だけでは公開されない。失敗時は原因を直して再検証する。タグは移動しない。
4. 署名処理はmainのコードだけを使用する。検証済みrunと試行番号に限定して未署名APKを取得し、アプリID、版、監査結果を検証する。署名済みAPKを再監査後、GitHub Releaseへ登録する。配布ジョブは直列化し、既に配布した番号以下の後着ビルドを拒否する。既存鍵をローテーションしない。
5. 署名監査の更新が必要な場合はmainに信頼済みポリシーだけを先行反映できる。`Sign verified distribution` の手動実行には検証済みrun ID、最新attemptと対象ブランチを指定する。古いrun、対象ブランチと異なるrun、未通過の品質ゲート、準備済み正式版でないmain runは拒否する。両系列で更新確認用の権限と非公開Activityを含む同一の厳格な監査を実行し、秘密鍵を候補コードに渡さない。
6. developの署名・再監査・Release登録が成功した後、独立したPagesジョブで署名済みPreview APK・preview.json・日英のダウンロードリンクだけを公開サイトへ反映する。SHA-256、単調増加するversionCode、固定のファイル名を検証し、4ファイルを1コミットで通常pushする。プレビュー配布は正式版と既存APKを変更しない。正式版配布では署名済みAPK、latest.json、日英のダウンロードリンク、リリースノート、release-history.jsonの履歴を一括更新し、プレビューは変更しない。両系列のサイト更新は直列化する。Pages用の `PAGES_PUBLISH_TOKEN` は `imageoverlay-site` のContents書込だけを許可するfine-grained PATを使用し、署名鍵や候補コードに渡さない。失敗時は署名をやり直さずPagesジョブのみ再実行する。
7. Driveへの転送はGitHubとは別工程。対応するフォルダへAPKとノートを先に配置し、照合後に同系列のJSONを更新する。鍵や監査ログを配布フォルダへ置かない。

## Upgrade check

Both signed channels use ImageOverlay and the original package and signing key. In a disposable device, install stable, create a saved set, update in place to preview and then to a newer stable APK. Check the version in About, saved image permissions, crop and page order at each step. Do not clear data or try to downgrade. Existing codec tests check legacy and multi-image records. Debug uses a separate ID and cannot verify production signature continuity.

The app works offline, with update checks enabled by default and preview checks off by default. Checks never offer a semantic downgrade or an APK with a non-increasing installation code. A stable release succeeds its same-number preview, and subsequent previews target the next development version. Use a newer installable stable release to switch back. Keep signing credentials and Drive access private. Signed APKs and release metadata are mirrored to the public Pages site.

