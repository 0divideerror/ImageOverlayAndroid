# アーキテクチャ・データ設計（v1.5.2）

機能の受入条件は [機能仕様書](specification.md) に定義。ここでは責務・データの所有者・設計上重要な制約を記述する。

## 1. 構成

```mermaid
flowchart TD
  Picker[Android Photo Picker or document provider] --> Main[MainActivity]
  Main --> Preview[CropPreview]
  Main --> Sets[MySetsActivity]
  Main --> About[AboutActivity / bundled LICENSE]
  About --> Lang
  Main --> State[OverlayState / SharedPreferences]
  Sets --> State
  Main --> Decoder[PageDecoder / image decoder]
  Sets --> Decoder
  Main --> Service[OverlayService / foreground service]
  Service --> State
  Service --> Decoder
  Service --> WM[WindowManager / notification]
  State --> Codec[SavedSetCodec]
  Main --> Lang[AppLanguage]
  Sets --> Lang
  Service --> Lang
  State --> Provider[Persisted URI permission]
```

| コンポーネント | 責務 |
|---|---|
| MainActivity | 文書選択、編集画面、サービス制御、世代管理、プレビューの非同期ロード |
| CropPreview | ソース座標とビュー座標の変換、枠・ページ境界・ズーム操作、描画 |
| AboutActivity | バージョン、アプリ内言語のプライバシー・権限説明、同梱LICENSEの読み取り専用表示。画像データ・OverlayState・通信への依存なし。公式サイトと更新確認画面への明示的導線 |
| UpdateActivity / UpdateCheck | 手動確認、独立した更新設定、結果表示。各画面のリクエスト世代・ワーカーを所有し、離脱時は破棄する |
| UpdatePolicy / UpdateMetadata | 固定HTTPSメタデータ取得、サイズ・型・URL制約、versionNameの数値・チャネル順序とversionCodeによるインストール可能性の比較。APKは外部ブラウザへ委譲 |
| MySetsActivity | 検索・名前変更・CRUD確認、選択画像検証、詳細時だけサムネイル取得 |
| OverlayService | オーバーレイウィンドウとジェスチャー、現在ページ、起動・停止・通知 |
| OverlayState | 選択、共通設定、保存セットの永続化、URI参照確認と解放要求 |
| Crop / PageLayout / PreviewTransform | Android UIに依存しない座標計算・制約 |
| ImageSource / ImageInputPolicy | URI制限、実バイト検査、サイズ制限、一時スナップショット、デコード直列化 |
| PageDecoder / loadImage | 縮小／領域デコード、回転情報考慮 |
| SavedSetCodec / AppLanguage | 永続フォーマットと互換性、言語解決 |

技術: Kotlin、Android SDK、ネイティブView、Foreground Service (specialUse)、WindowManager TYPE_APPLICATION_OVERLAY。DBやバックエンドなし。小規模単体アプリとして UI と純粋な計算・保存・デコードを分離し、汎用レイヤーの増設は行わない。

## 2. 永続化仕様

アプリ専用 SharedPreferences 名 `overlay`。アプリ外部には設定を送信しない。

| キー | 型・初期値 | 意味・変更時の扱い |
|---|---|---|
| uri | String? / null | SAFで得た元画像URI。ファイル内容を永続保存しない |
| revision | Long / 0 | 新しい選択・復元ごとに増やす。解除時もカウンターは維持 |
| left, top, right, bottom | Float / 0 | 元画像端から除外する割合、各軸の合計は0.9以下に正規化 |
| pageCuts | String / 空 | クロップ内の正規化境界をカンマ区切りで保存 |
| pageIndex | Int / 0 | ゼロ始まりの選択ページ |
| pageOverlap | Int / 0 | 0〜50% |
| opacity | Float / 1.0 | 不透明度0.1〜1.0、画像選択変更後も維持 |
| pass | Boolean / false | タッチ透過 |
| x, y, width, height | Int / 未設定 | ウィンドウ位置・サイズ。widthの存在が有効判定 |
| savedSets | String / 空 | 名前付きセットのレコード列、下記フォーマット |

`app_settings.language` は String。system / ja / en、未知のキーはsystemへ復帰。`MainActivity` のprivate preferencesに通知権限要求済みフラグ `notificationAsked`（Boolean / false）を保存。

v2形式: 1行1件、パイプ区切り。
```text
v2|base64url(name)|base64url(uri)|left|top|right|bottom|pageCuts|pageIndex|pageOverlap|savedAtMillis
```
Base64 URL safe、パディングなし、UTF-8。時刻はUnix epochミリ秒。v1形式は日時フィールドなし、欠落・無効時刻は不明。正常レコードを残し、壊れたレコードは無視する。同名が複数なら最初の有効レコードを採用。URIは文字列の完全一致で扱う（提供元固有の別URI同一ファイル判定は行わない）。

## 3. 画像参照とリソース管理

1. 文書選択で取得したURIについて永続読み取り権限取得を試行し、失敗時は選択を変更しない。
2. 現在の選択と保存セットを参照集合とする。削除・上書き・選択変更後の参照集合を確認して、不要になった旧URIのみ解放を要求する。
3. セットの保存・更新・削除は同期commitの成功後に解放を試行する。commit失敗時は旧スナップショットへの復旧を試みる。成功前に解放してはならない。
4. URIの権限解放はファイルの削除やロック解除ではなくAndroidの許可の放棄。権限自体が外部で失効する場合がある。

## 4. 非同期処理とメモリ

| 処理 | 所有者・解放方針 |
|---|---|
| メインプレビュー（最大1024px） | MainActivityの専用worker。選択識別子・要求世代を確認して結果を反映、古い結果をrecycleまたは参照解除 |
| ズーム用領域（最大1536px目安） | 独立したtile worker。新規要求で旧要求をキャンセル、古い結果を破棄 |
| オーバーレイの現在ページ（最大2048px目安） | Serviceのworker。ページ要求・世代一致時のみ反映、同じ要求のときはアクセスを再検証 |
| マイセットのサムネイル（最大320px） | MySetsActivityのworker、ダイアログを閉じたら処理キャンセル・画像参照を外す |
| 保存前のアクセス確認 | MySetsActivityのsave worker、選択revisionと保存レコードの再確認後にcommit |
| 画像管理のサムネイル | 並び替え中は表示位置だけを動かす。保存成功時に同じ行とサムネイルを再利用して番号を更新し、失敗時は元の位置へ戻す。除外時は対象行の参照を破棄し、残りの行を再レイアウト後の描画前に移動前の位置へ戻してからアニメーションする。ダイアログごとにGalleryRowsが最大16件を直列処理。閉じるとキューと表示参照を破棄し、遅着したBitmapを解放。URI権限は変更しない。 |
| 永続URI権限・InputStream・RegionDecoder | URIは参照集合で管理。ストリームはuse、RegionDecoderはfinallyでrecycle |

画像の長辺を制限し、対応形式では必要な領域のみデコードする。EXIF回転や非対応形式は向きが正しい縮小画像の領域切り出しにフォールバックする。領域サンプリングやOSデコーダの実際のメモリ使用量には差があり、上記長辺をヒープ総量保証として扱わない。

画面・サービスの破棄時は処理世代を無効化しworkerを停止、View参照や各種observer・通知を解除する。キャンセルは必ず処理が即時に停止する保証ではない。非同期完了時に世代を再確認する。Bitmapの実際の解放はrecycle／参照解除後のGCも含み、長時間負荷でのリーク不存在を形式証明するものではない。

### 表示状態と要求の管理

- MainActivityの `pendingShow` は画像・権限待ち、`startRequested` はサービス起動要求、`OverlayService.running` はサービスの稼働通知。上下のトグルはこれらの合成状態で更新する。
- `running` はBitmapやWindowManagerへの描画成功を直接保証しない。形式モデルでは、サービス状態から独立して表示要求と現在の描画結果の受理を区別する。
- プレビューの世代とサービスの世代・描画要求スナップショットは独立に管理する。停止・再選択・再描画後に旧結果を受理しないことを論理状態の不変条件とする。
- Leanモデルは直列化したイベントによる安全性を示す。実装上の停止要求・サービス終了通知の間のレース、実際のタイマーおよびAndroid権限の外部変化は実装テストで確認する。現時点でKotlinがこのモデルに等価であることは証明していない。

### 座標の境界条件

- クロップとプレビュー領域のピクセル座標は半開区間。丸め後の開始座標は `0..extent-1`、終了座標は `start+1..extent` にクランプする。
- ページ割り当てではクロップ高さがページ数以上なら、各境界で残ページ数に必要な行数を確保する。極小クロップでは同一境界を許し、最終クランプで各ページを最低1pxにする。
- 共有帯の行数は丸め済みの隣接ページの短い方から計算する。共有帯の奇数行は前ページの下側への追加を1行多くし、同じピクセルを両ページに含める。
- Leanは整数クランプ・区間割り当て・共有帯を検証する。Floatによる正規化・丸めそのものや画像デコードは証明対象外であり、実装側の境界値テストで補う。

## 5. 設計判断

| 判断 | 理由・トレードオフ |
|---|---|
| SAFでURI参照、永続コピーなし | 検査・デコード用の一時スナップショットのみ最大64MiB。元画像消失時の例外処理が必要 |
| SharedPreferences | 小規模な設定・セットには簡潔。大量セットや高頻度書込の性能、完全な永続トランザクションは保証しない |
| トリミング等を正規化座標で保存 | 画面サイズ、ズーム、縦長画像に依存しない。整数ピクセルに変換すると丸めが生じる |
| ページ単位の領域デコード | 長い画像でも必要なページを優先。非対応形式やEXIF付き画像は縮小フォールバックで画質が劣化し得る |
| 一覧で画像を読み込まない | メモリ・I/Oを節約。プレビューは1件ずつ必要時に表示 |
| 個別の検証レイヤー | Leanで抽象仕様、JVMでKotlin実装、エミュレーターでUIと外部境界を検証。それぞれの合格は他レイヤーの合格を意味しない |

## 6. リリースと検証

- DebugとreleaseはアプリID別。releaseは署名済みAPK、鍵・パスワードはGitに置かない。
- JVMテスト・JaCoCoのC0相当（命令・行）とC1（分岐）、Lint、署名検証、UIテストを分担。
- C0/C1 100%は目標であって達成済みの宣言ではない。Android依存分岐や生成コードを含め、対象・除外理由・実測値をレポートで確認する。
- エミュレーターは破棄可能なdebugアプリ・合成画像のみ。AIによるテストは任意であり、通常CIはモデル呼び出しなし。
- 正式に保証する仕様を変更する場合は機能仕様・形式モデル・テストを一緒に更新する。

## 複数画像（開発ブランチ）

- ImageCollection は変更のないスナップショット、JoinedPagePlanner は Canvas を含まない計算、PageDecoder は最終ページ Bitmap の所有者を分離する。
- 保存は v3 の URI 集合を持つレコードを追加し v1/v2 を維持する。選択トランザクションは旧設定を保持し、commit 成功後にのみ未参照 URI を解放する。
- 詳細契約・メモリ境界は [複数画像仕様](multi-image.md) を参照。

## State and resource review (#17)

The editor and service apply preference changes on the main thread. Background decoding returns results to that thread and must check the request revision before publishing. Comparing values is an optimization within that boundary and provides no cross-process locking.

| Area | Decision and retry contract |
|---|---|
| Crop, page layout and geometry | Keep bounds and page calculations pure. Skip equal absolute display settings. Repeated zoom, drag and page gestures are separate user inputs. |
| Source membership | Applying the same stored collection again preserves revision and grants. Explicit selection and saved-set restoration still issue a fresh revision even for the same URI because old callbacks must expire and geometry can reset. |
| My Sets | Validate the name and capture time at the operation boundary. Replaying an identical snapshot and timestamp does not write or reorder it. A later explicit save may refresh the timestamp. Restore the prior preference map after a failed commit before retrying. |
| URI grants and image I/O | Commit membership before releasing unused references. Stale clears cannot release a new selection. Streams and temporary snapshots belong to the decoder. Keep readability checks on refresh because a provider can revoke access independently. |
| Service and window | Keep one attached root per service and remove it on destruction. Preserve foreground acknowledgement and permission checks on repeated starts. The notification toggle is an intentional event. Generation checks discard stale render results. |

Deferred work includes durable recovery from a second failed rollback and coordination between processes. Neither is guaranteed by SharedPreferences. No format, visible behavior or modeled transition changed. Existing Lean invariants remain applicable to the model. JVM tests additionally count preference writes and grant releases, which are outside that model.


更新設定は別の SharedPreferences `updates` に保持する。`auto` / `preview` は Boolean で初期値はそれぞれ true / false（明示的な保存値を維持）、`last_attempt` は Long（未設定の場合は初回確認可能）。画像・編集情報とは独立。

テーマは `app_settings.theme` の String（system / light / dark / high_contrast）で独立保存する。未知のキーは system として扱う。ThemedActivity は生成時に OS の uiMode と設定からネイティブテーマを適用し、独自 View と画像管理ダイアログは ThemePalette を参照する。設定変更と OS の uiMode 変更は Activity 再生成により反映する。画像・保存セット・オーバーレイサービスのデータや描画処理は変更しない。


## Web版

Web版のリソース所有・描画方式とプラットフォームごとの仕様適用は [Web版仕様](web.md) を参照。Android モジュールは `android/app/` と `android/ui-driver/` に配置し、Gradle のプロジェクト名は維持する。共通仕様と形式モデルはルートに保持する。
