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
| Android CI / ci-plan, metadata | 全PR、main push、vタグ、手動 | 変更分類、スクリプトテスト、リリースノート検証 |
| Android CI / build | 変更分類で必要、main push、vタグ、手動 | JVMテスト、JaCoCo、Lint、APKビルド・署名・監査 |
| Android CI / adb-regression | 変更分類で必要、同じrun内のbuild成功後 | 専用エミュレーター、従来のADB回帰と追加検証（録画なし） |
| Android CI / dependency-audit, app-sast | 変更分類で必要、main push、vタグ、手動 | 必要な依存監査・ソース監査。定期依存監査は全実行 |
| Android CI / ui-test | 常に実行 | 必須ゲート。分類・メタデータと全対象ジョブの成功を要求。対象外以外のskip・失敗・取消は不可 |
| Manual locator E2E | 手動のみ | モデル非依存E2Eの全16ケースを独立して実行。失敗トレース・logcatを保持 |
| Android E2E and demo | 手動、撮影ワークフロー・専用入力変更 | デモ録画・README更新。回帰スクリプト変更だけでは自動撮影しない |
| AI-driven Android E2E (opt-in) | 手動 | 既存のモデル依存E2E |
| Formal specification (Lean 4) | PR差分分類で必要、規範仕様・形式モデル変更、手動 | 証明の独立検証 |

### 変更分類

PRは実際のテスト対象とbaseの差分を検査する。純文書・手動E2Eテスト/設定のみならAPKビルド、ADB、SAST、依存監査を省略し、npmロック変更にはnpm監査を要求する。形式モデル・規範仕様変更にはLeanを要求する。複数カテゴリは和集合。共有fixture、アプリ、Gradle、監査ポリシー、CIスクリプト、リリース準備、未知の変更、削除/rename、比較失敗・上限到達は全実行する。main push・タグ・手動のAndroid CIも全実行する。trusted mainのマージ処理は最新head/baseから再計算し、当該runの実際の必須ジョブ結果を確認する。PRが出力したskipだけを信用しない。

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

追加回帰は `python scripts/adb_additional_regression.py --list` でシナリオ名を表示できる。使い捨てエミュレータに検証済みのdebug APKをインストール後、`python scripts/adb_additional_regression.py --case about` のように個別再現できる。必須CIではオプションなしで全4グループを実施し、失敗したグループの診断を残して後続グループも検証する。いずれかが失敗すればジョブは失敗する。

共有fixtureは独立した永続状態の検証を維持したまま追加回帰から直接呼び出し、UI階層取得は毎回新規XMLを生成して1回のADB shellに集約する。スクロール操作は現在のScrollView領域内で行う（編集画面はcrop操作領域を避け、Aboutの余白外の固定座標は使わない）。失敗時のUI階層・スクリーンショット・foregroundを `adb-diagnostics/` へ保存する。従来回帰も区間別のADB呼び出し数・合計時間・階層取得数/時間を出力し、追加回帰はケース別のfixture・状態取得・階層取得時間を出力する。録画専用の冒頭/末尾待機だけをテストモードで省略し、実操作とassertionは維持する。

Run 53050679102では従来回帰が約435秒、追加回帰が about で失敗するまで約121秒。ケースの並列化・初期化キャッシュは後続変更で個別に実測する。
