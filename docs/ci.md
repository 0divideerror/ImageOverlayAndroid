# CI構成・高速化

## 変更前の実測（v1.5.1、コミット 6c92595 の Actions ログ）

| 項目 | 所要時間の目安 | 備考 |
|---|---:|---|
| Android CI: Unit Test・カバレッジ・Lint・APKビルド | 71秒 | 成功 |
| e2e PoC: デバッグAPK再ビルド | 36秒 | 同じソースを別ジョブでビルド |
| ADB E2E + デモ: Unit Test・APK再ビルド | 48秒 | 既存CIと重複 |
| e2e PoC: SDKイメージ準備・AVD作成 | 81秒 | システムイメージのダウンロード含む |
| ADB E2E + デモ: SDKイメージ準備・AVD作成 | 76秒 | 同様 |
| ADB E2E + デモ: 撮影環境準備 | 44秒 | apt更新など |
| 各E2E: ADB接続待ち | 約300秒 | AVDの検索先不一致により起動失敗 |

ログ: [Android CI](https://github.com/0divideerror/ImageOverlayAndroid/actions/runs/52894743643)、[ADB E2E](https://github.com/0divideerror/ImageOverlayAndroid/actions/runs/52894743501)、[e2e PoC](https://github.com/0divideerror/ImageOverlayAndroid/actions/runs/52894743644)。

計測対象は個別ステップ。並列実行のため単純加算をユーザー待ち時間として扱わない。エミュレーター起動後のE2E本体はこの実行では未計測。

## CI構成（変更後）

| ワークフロー | 条件 | 内容 |
|---|---|---|
| Android CI / build | アプリ、Gradle、テスト、Android CI関連変更。またはvタグ・手動実行 | JVMテスト、JaCoCo、Lint、デバッグAPK署名検証・Artifact、タグ時に署名済みリリースAPK |
| Android CI / adb-regression | 同じrun内のbuild成功後 | デバッグAPK Artifactと専用エミュレーターでADB回帰テスト |
| Android CI / locator-e2e | 同じrun内のbuild成功後 | 同じAPK Artifactを別の専用エミュレーターでモデル非依存E2E |
| Android CI / ui-test | 両UIジョブ終了後 | 集約ゲート。両方の成功が必須 |
| Android E2E and demo | 手動、または撮影ワークフロー自体変更 | 実機相当のスクショ・動画・READMEの更新（元コミットからソースが変わっていない場合のみ） |
| e2e framework PoC | 手動 | PoCだけを単独で再現・調査可能 |
| AI-driven Android E2E (opt-in) | 手動・mainのみ・OPENAI_API_KEYが必要 | 同じ専用エミュレーターで自然言語エージェントを実行。リプレイ無効、モデル選択可、結果・トレースをArtifactとして7日保存 |
| Formal specification (Lean 4) | 形式モデル・設計文書・形式検証ワークフロー変更、手動 | lake buildで証明を独立検証 |

- 通常の変更時はAPKビルド1回、同一runのArtifactをUIテストが再利用する。ADB回帰とモデル非依存E2Eを独立した2台の使い捨てエミュレーターで並列実行する。一方の失敗・skip・キャンセルは集約ゲートの成功を許さない。PRの新しいコミットは同一PRの古いrunのみキャンセルし、mainとタグ配布の実行は独立する。
- 動画編集・README更新を毎回の通常CIから分離。ADB回帰テストの検証内容を維持し、録画処理のみ省略する。録画なしモードで録画プロセスを待つ既存不具合も修正する。
- SDKツールが利用可能なら再インストールしない。API35システムイメージが存在しなければキャッシュを復元し、必要な場合のみsdkmanagerで取得する（AVDのユーザーデータやアプリ内容はキャッシュしない）。
- AVD作成側と起動側に同じ専用ディレクトリを明示。存在確認とプロセス監視を行い、起動プロセスが終了したらタイムアウトまで待たずログを出して失敗する。
- READMEや設計文書のみの変更では原則Android CIを起動しない。形式検証とAndroidビルドを独立させる。vタグの署名・公開フローは従来どおり。
- 既存のGradle・npmキャッシュを維持。試験用UIテストにリリース公開の必須ゲートは追加していない。

2本のUIテストを並列化することで壁時計時間の短縮を狙う。エミュレーターの初期化が2台分になるため、runner消費分数は増える可能性がある。#14 の変更前基準は build 199秒、UI全体815秒（準備約130秒、ADB約338秒、E2E約322秒）。変更後は実測で比較する。変更パス分類・リリース準備の最適化は別PRで対応し、#14はそれまで完了扱いにしない。

変更後の実時間・SDKキャッシュの有効性・UIテストの成功は次回以降のActionsログで実測する。初回はキャッシュ作成の費用があるため高速化量はまだ確定しない。キャッシュ転送がシステムイメージ取得より遅い場合は除外を検討する。
