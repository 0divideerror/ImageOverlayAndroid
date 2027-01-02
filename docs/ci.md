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
| Android CI / ci-plan, metadata | 全PR、main/develop push、配布タグ、手動 | 変更分類、スクリプトテスト、リリースノート検証 |
| Android CI / format | build と同じ条件 | ktlintCheck でKotlinとGradle Kotlin DSLを検査 |
| Android CI / lint | build と同じ条件 | lintDebug・lintRelease。レポートは ImageOverlay-lint に保存 |
| Android CI / build | 変更分類で必要、main/develop push、配布タグ、手動 | JVMテスト、JaCoCo、未署名APKビルド・監査 |
| Android CI / ui-driver | ADB回帰が必要な場合 | preview APKのビルド・監査・署名検証とテスト専用APKのビルド |
| Android CI / adb-regression | 変更分類で必要、同じrun内の4シャード終了後 | 4シャードの全成功を要求する集約ジョブ（録画なし） |
| Android CI / dependency-audit, app-sast | 変更分類で必要、main/develop push、配布タグ、手動 | 必要な依存監査・ソース監査。定期依存監査は全実行 |
| Android CI / ui-test | 常に実行 | 必須ゲート。分類・メタデータと全対象ジョブの成功を要求。対象外以外のskip・失敗・取消は不可 |
| Manual locator E2E | 手動のみ | モデル非依存E2Eの全16ケースを独立して実行。失敗トレース・logcatを保持 |
| Android E2E and demo | 手動、撮影ワークフロー・専用入力変更 | デモ録画・README更新。回帰スクリプト変更だけでは自動撮影しない |
| AI-driven Android E2E (opt-in) | 手動 | 既存のモデル依存E2E |
| Formal specification (Lean 4) | PR差分分類で必要、規範仕様・形式モデル変更、手動 | 証明の独立検証 |

### 変更分類

PRは実際のテスト対象とbaseの差分を検査する。純文書・手動E2Eテスト/設定のみならAPKビルド、ADB、SAST、依存監査を省略し、npmロック変更にはnpm監査を要求する。形式モデル・規範仕様変更にはLeanを要求する。複数カテゴリは和集合。共有fixture、アプリ、Gradle、監査ポリシー、CIスクリプト、リリース準備、未知の変更、削除/rename、比較失敗・上限到達は全実行する。main/develop push・配布タグ・手動のAndroid CIも全実行する。trusted mainのマージ処理は最新head/baseから再計算し、当該runの実際の必須ジョブ結果を確認する。PRが出力したskipだけを信用しない。

別runのAPK・成功結果の再利用やversion変更専用の分類は未実装。現在は必要なADB回帰に対して同一run内のAPKのみを使用する。タグ時は従来の署名済み配布APK監査を維持する。

### locator E2EからADB回帰への移植

既存のADB回帰は引き続き実行する。追加ADBスクリプトは同じ合成fixture/永続状態の検証を用い、画面操作は実端末相当のADBと新しいUI階層のみで行う。

| locator E2Eの検証 | 必須ADB回帰の対応 |
|---|---|
| IMG-01 空のプレビュー・選択済み画像のpickerキャンセル | 既存空のケース（無効トグルも検証）、追加選択済みケース |
| EDIT-01/02/03 ズーム・crop・ページ編集 | 既存の実ジェスチャー、追加の非破壊・リセット・減ページ検証 |
| OVL-01/02/05/06 表示・再起動・権限・タッチ透過 | 既存の表示操作、追加の明示起動/停止・再起動・拒否・透過永続化 |
| IMG-04/05、SEC-IMG-01 解除・欠損・不正データ | 既存の欠損・不正データ・解除、追加の保存セット保全 |
| LOC-02、INFO-01/02 言語・プライバシー/利用条件 | 既存言語切替、追加の両言語About・永続状態検証 |
| SET-01..08 保存・検索・名前・更新・復元・削除 | 既存のCRUD・検索・復元、追加の全編集フィールド・取消・重複名・欠損ロード不可・状態保全 |

追加テストは実エミュレーターCIで検証してからマージする。録画なしのlocator版run 53047418695 は9/16成功（picker 2件、agent-deviceセッション消失5件）であり、成功ケース数が異なるため単純な速度比較は行わない。

### ADB回帰の個別実行・計測

追加回帰は `python scripts/adb_additional_regression.py --list` でシナリオ名を表示できる。使い捨てエミュレータに検証済みのdebug APKをインストール後、`python scripts/adb_additional_regression.py --case about` のように個別再現できる。引数なしの直接実行は全5グループ。必須CIでは4シャードで全グループを実施し、失敗したグループの診断を残して後続グループも検証する。いずれかが失敗すればジョブは失敗する。

共有fixtureは独立した永続状態の検証を維持したまま追加回帰から直接呼び出し、必須CIではAndroidXで要素を直接検索する。スクロール操作は現在のScrollView領域内で行う（編集画面はcrop操作領域を避け、Aboutの余白外の固定座標は使わない）。失敗時のUI階層・スクリーンショット・foregroundを `adb-diagnostics/` へ保存する。従来回帰も区間別のADB呼び出し数・合計時間・階層取得数/時間を出力し、追加回帰はケース別のfixture・状態取得・階層取得時間を出力する。録画専用の冒頭/末尾待機だけをテストモードで省略し、実操作とassertionは維持する。

Run 53050679102では従来回帰が約435秒、追加回帰が about で失敗するまで約121秒。初期化キャッシュと並列化は同時導入し、各工程の時間を分けて計測する。

### AndroidX UI Automatorによる要素検索

`ui-driver` はアプリの強制停止やデータ消去でテストまで終了しないように、独立した空のアプリとそのinstrumentationをビルドする。各シャードは使い捨てAVDで1セッションを起動し、ADBのポート転送で端末のローカルソケットに接続する。アプリの権限や配布APKには影響しない。起動失敗、通信切断、テスト未完了は失敗として扱う。

通常の要素検索はアクティブなウィンドウで行い、ホストには表示領域の座標を返す。スクロール範囲の計算と失敗診断に限ってAndroidXでXMLを取得する。操作、画像生成、設定・サービスの検証は引き続きホストで実行する。単体スクリプトの直接実行と手動比較の従来方式はCLIのXML取得を使う。必須CIに自動フォールバックはない。

ローカル再現にはAPI 36のSDK、Java 17、使い捨てのAPI 35 AOSPエミュレータ、requirements.txtの依存を使用する。リポジトリ指定のGradleで以下を実行する。

```bash
export ANDROID_SERIAL=emulator-5554
export RUNNER_TEMP="$(mktemp -d)"
gradle -PuiDriver :app:assembleDebug :ui-driver:assembleDebug :ui-driver:assembleDebugAndroidTest
adb install -g android/app/build/outputs/apk/debug/app-debug.apk
adb install android/ui-driver/build/outputs/apk/debug/ui-driver-debug.apk
adb install android/ui-driver/build/outputs/apk/androidTest/debug/ui-driver-debug-androidTest.apk
python scripts/adb_shards.py --shard editor
```

### 必須ADBのシャード実行

従来回帰は `python scripts/capture_demo.py --list` でグループを列挙し、`python scripts/capture_demo.py --e2e-only --case saved-sets` で独立再実行できる。各グループは必要な合成fixtureとアプリ内言語・画面向き・選択状態を初期化する。実際のcrop・ページ操作から解除とpickerキャンセルまでの連続した状態遷移は同一シナリオに保つ。録画専用workflowのデモ操作は維持する。

| shard | 従来回帰 | 追加回帰 |
|---|---|---|
| editor | gesture-picker, input-safety, language | editor |
| lifecycle | rotation, overlay-sync | overlay |
| saved-sets | saved-sets | about, missing-set |
| collection | multi-image | saved-sets |

ci-planの後、format、lint、build（JVMテスト・JaCoCo・リリース）、ui-driver（previewとテストAPK）、各シャードのエミュレータ準備を並列実行する。端末準備後に各シャードが同じrunの最新ui-driverジョブの成功を読み取り専用のActions APIで確認する。失敗・スキップ・待機上限超過時はインストールせずに失敗する。APKのダウンロードは同じrunに限定し、全シャードで同じ監査済みpreviewを使用する。ui-testはbuildとui-driverの両方の結果を確認する。各シャードは別Runner・別使い捨てAVDで同時実行し、同じAVD内の操作は直列にする。失敗したシャードが他のシャードをキャンセルしない。全ケースの割り当てが重複・欠損なしであることをホストテストで検証し、`adb-regression` はmatrix全体成功を要求、trusted mergeは個々の4シャードの成功も要求する。必須ゲート・配布時の検証を維持する。

Run 53063799417 では collection が最後に完了したため、独立した missing-set を saved-sets に移した。単体で従来の追加 saved-sets 全体を再現する場合は `--case saved-sets --case missing-set` を指定する。

Run 53054225173 は追加 saved-sets の途中で失敗。計測した約567秒のうち約442秒をUI階層取得が占めた。これを基に仮配分し、各シャードで追加回帰を先に実施する。各ジョブのwall time・総runner時間・cache hit/missを記録し、遅いシャードを再分割する。5分未満を目標とするが、実エミュレータの全シャード成功と計測までは達成として扱わない。

### エミュレーター初期化キャッシュ

必須4シャードは標準のAOSPイメージ（`system-images;android-35;default;x86_64`）を使用する。手動locator・比較ベンチマーク・デモは従来のGoogle APIsイメージを使用する。システムイメージのキャッシュとQuick Bootの識別子をパッケージ別に分離し、APIレベル・画面設定・テストの検証項目は維持する。

必須シャードではGitHubホストの空きメモリが13 GiB以上で対象SDKディレクトリが未作成の場合のみ、API 35の標準イメージを最大8 GiBのtmpfsに展開する。空きが6.5 GiB以上13 GiB未満で標準イメージのキャッシュがある場合、展開後約1.7 GiBのイメージに最大2.5 GiBのtmpfsを割り当てる。その他の空き6 GiB以上13 GiB未満の環境では、Emulator SDK本体のキャッシュヒット時だけ本体を最大2 GiBのtmpfsに展開し、大きいシステムイメージはディスクに置く。既存のイメージやSDKパスを変更せず、メモリ不足やマウント不可の場合は従来のディスクを使用する。対象は使い捨てVMに限定し、デモや手動locatorの初期化は変更しない。

小さいPython依存キャッシュの処理に10秒以上かかった場合は、同じランナーの大容量キャッシュ転送も遅いと推定し、SDK・システムイメージ・Quick Bootキャッシュの利用と生成をそのジョブだけ省略する。未導入パッケージはSDK Managerで取得してコールドブートする。Run 53068897611では1台のみ約7 MiBの復元に19秒、その後の2件に計181秒を要した。閾値はこの事例に基づく暫定値で、転送速度の保証はない。

並行実行するui-driverはGradleのプロジェクト並列実行とタスク出力キャッシュを有効化する。PRのキャッシュ書き込みはそのPRのスコープに限る。APKの監査と署名検証は毎回行う。キャッシュ復元、端末起動、APK待機の時間を別々に確認する。

システムイメージに加え、Runnerに未導入のEmulator SDK本体と必須ADB回帰用Pythonパッケージのダウンロードをキャッシュする。ADB・手動locator・デモは共通の起動アクションを使用する。

AVDのQuick Bootキャッシュは、正確なSDKパッケージ、CPU特徴、OSイメージ系列、SDK/AVD配置パス、起動スクリプトおよびアクションのハッシュで分離する。mainブランチでのキャッシュミス時に editor と collection の2シャードがクリーンなAVDを起動・停止して初期スナップショットを作り、APKやテストfixtureをインストールする前に保存する。保存対象は専用AVDディレクトリのみで、ホストのADB秘密鍵やアプリの実行状態、テスト結果は含めない。PRは互換性のある既存スナップショットを利用し、ミス時は保存用の追加起動を省いてコールドブートする。

テスト開始時はスナップショット保存を無効にする。復元起動が60秒以内にADB・Package Managerの準備まで完了しなければ、専用AVDを削除してクリーン起動する。キャッシュ作成・復元失敗は通常のクリーン起動を妨げない。テスト本体の成功条件は変更しない。

キャッシュのrestore/saveステップ、SDK準備、初期スナップショット生成、Quick Bootまたはcold bootの各実測時間を比較する。キャッシュミス時は追加の起動・保存が発生するので、ヒット時の復元時間を含めた総時間の改善を検証する。実CIでヒット・ミス両方について動作と速度を確認するまでは、短縮秒数を保証しない。

### マイセットの試験移行

`Saved set UI Automator pilot` は 手動実行専用。通常の必須回帰・配布条件には含めない。API 35の使い捨てAVDに同一ビルドのpreview APKとテストAPKを導入し、各回で編集済み画像を再生成する。AndroidX UI Automator 2.4.1（idle上限100ms）→従来のADB XML方式→ADB→AndroidXの順に、保存・解除・復元を行う。試験ビルドだけ -PuiPilot でcompileSdk 36を使い、targetSdkは変更しない。

計測区間は起動から復元後の選択表示までで、AndroidXのinstrumentation起動・終了を含む。fixture生成と事後の永続状態確認は除外。両方式で保存セットと復元結果のURI・crop・ページ境界・ページ位置・重なり、元画像の存在、オーバーレイ停止を検証する。全試行の結果はresults.jsonとジョブサマリーを参照。各2回は初期比較用で、安定性の判断には継続計測が必要。既存の検索・更新・削除等はAndroidXに移行した必須テストで検証する。

[配布処理](scheduled-release.md) はAndroid CIの未署名APKを検証する。配布時のLeanは distribution-proof でも必須。
