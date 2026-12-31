# 形式仕様・Lean 4 PoC

[機能仕様書](specification.md) に定義した重要な不変条件を [URIとマイセット](../formal/ImageOverlayFormal.lean) および [通常オーバーレイ](../formal/OverlayLifecycle.lean) および [クロップとページ座標](../formal/PixelGeometry.lean) のLean 4モデルに写像し、演繹的に検証する。Lean 4.19.0固定、標準ライブラリのみ使用。

## Leanに慣れていない開発者向けの読み方

各Leanファイルの関数・定理・具体例には日本語のコメントを付け、何を保証するのか、前提は何か、どのように証明するのかを説明する。まずコメントと定理の宣言（`:= by` より前）を読めばよい。証明手順を完全に理解する必要はない。

| 記法 | 読み方 |
|---|---|
| `def` | 関数・条件の定義 |
| `structure` / `inductive` | 構造体／列挙型などの型 |
| `Nat` / `Int` | 非負の整数／符号付き整数。いずれも数学上は桁あふれしない |
| `Prop` / `Bool` | 証明すべき命題／計算可能な真偽値 |
| `∀` / `∧` / `→` / `≠` | すべての／かつ／ならば（または関数型）／等しくない |
| `(h : 0 < extent)` | extentが正であるという前提の証明を引数に取る |
| `theorem 名前 (引数) : 結論 := by ...` | 任意の引数について、前提が成立するなら結論が成り立つことを証明 |
| `simp [定義]` / `unfold` | 定義や既知の等式で簡約する／定義を展開する |
| `omega` | 自然数・整数の線形算術の自動証明 |
| `cases` / `split` | 値や条件を場合分けしてすべての分岐を証明する |
| `induction` | 帰納法。空の場合と1件追加する場合から任意の有限列を証明する |
| `exact` / `rfl` | 既にある証明を採用する／定義の展開で等しいことを示す |
| `h.1` / `h.2` | 論理積などの左側・右側の証明を取り出す |
| `example : 命題 := by decide` | 計算可能な具体例を評価し、成立することを型検査する |

例: `page_nonempty_inside` は、画像高さが正であれば、任意の整数座標候補から作るページが非空かつ画像範囲内になるという定理。Kotlinの有限入力から整数化した座標候補をモデルに渡すことを前提とする。

## 証明の対象

| 仕様ID | 定理 | 証明すること |
|---|---|---|
| INV-URI-01 | releaseUnused_safe, releaseUnused_keeps_referenced, releaseUnused_releases_unreferenced, step_safe, sequence_safe | モデル内の選択・解除・保存・削除・名前変更・復元の任意の有限操作列で、事後状態に参照が残るURIへの解放要求は発生しない |
| INV-STATE-01（一部） | stale_clear_unchanged, select_increments_revision | 選択スナップショット不一致時の解除は状態を変えない。再選択時も世代を更新する |
| INV-SET-01 | failed_save_unchanged, failed_delete_unchanged, failed_rename_unchanged | 保存成否をfalseと与えた場合は論理状態を変更せず解放要求しない |
| INV-SET-02（一部） | unreadable_restore_unchanged, stale_restore_unchanged | 読み取り不可／現在性検証失敗の復元は元状態を維持する |
| INV-SET-03（一部） | rename_preserves_uris | 名前変更前後のURI列は一致する |
| INV-OVL-01, OVL-01/02 | OverlayLifecycle.reachable_valid, no_selection_cannot_start, waiting_permission_cannot_render, unselected_toggle_disabled, requested_toggle_can_stop | 任意の有限イベント列で、現在の描画結果の受理条件を満たす。表示要求に応じてトグルを制御する |
| INV-OVL-02, OVL-06 | stale_preview_ignored, stale_render_ignored, new_selection_invalidates_preview, new_selection_invalidates_render, stopped_render_ignored, stopped_permission_cannot_restart, stopped_preview_cannot_restart, no_auto_show_after_reboot | 古い結果を無視し、停止後の遅延完了や再起動だけで再開しない |
| IMG-05 | preview_missing_clears, render_missing_clears, preview_memory_error_preserves_selection, render_memory_error_preserves_selection | 読み取り不能なら解除し、メモリ不足では選択を保持する |
| INV-OVL-03/04, OVL-04/05, EDIT-03 | OverlayInteraction.reachable_valid, last_page_stays_last, first_page_stays_first, touch_through_disables_controls, touch_through_ignores_tap, touch_through_ignores_navigation | 任意の有限操作列でページ境界を守り、タッチ透過時は操作を受け付けない |
| INV-EDIT-01, EDIT-01 | PixelGeometry.pixel_axis_valid, crop_minimum_retained, page_nonempty_inside, page_inside_source, tiny_page_is_one_row | 有限入力の丸め後候補から非空かつ元画像内のピクセル範囲を生成する。正規化の固定小数モデルでは10%以上残す |
| INV-EDIT-03 | divider_keeps_spacing, strict_edge_reserves_rows, pages_tile, pages_count | 境界移動は実現可能な最小間隔を守る。任意の丸め候補列を、順序を保ちながら全体を覆うページ列へ割り当てる |
| INV-EDIT-04 | shared_bounded, split_band_exact, adjacent_intersection, zero_overlap_page, adjacent_pages_have_no_gap, first_page_starts_at_crop, last_page_ends_at_crop | 隣接する基本区間が非空なら共有行数が正確に一致する。奇数行も両側で同じ帯を共有する。極小クロップでも隙間は生じない |

例えば、同じURIを参照するAとBを保存しているとき、Aを削除しても解放要求なし、最後にBを削除すると解放要求が発生することを具体例でも検証する。

## モデルと実装の対応

| モデル | Kotlin |
|---|---|
| State.active / revision | OverlayState.selection / revision |
| State.saved | OverlayState.savedSets（名前・URIのみ抽出） |
| referenced / releaseUnused | OverlayState.releaseIfUnused |
| select / clear | OverlayState.applySelection / clearSelection |
| save / delete / rename | OverlayState.saveSet / updateSet / deleteSet / renameSet |
| restore | MainActivity.loadNamedSet / completeSavedSetLoad + OverlayState.restoreSet |
| Transition.release | Androidに対する永続読み取り権限の解放要求（OSで成功するかどうかとは別） |
| OverlayLifecycle.requested / phase | MainActivity.pendingShow / startRequested / OverlayService.running とプレビュー状態から抽象化 |
| OverlayLifecycle.previewTicket / renderTicket | MainActivity.generation / OverlayService.generation、選択・ページ要求スナップショット |
| OverlayLifecycle.renderResult | OverlayService.loadCurrentPage の結果受理、applySettings |
| OverlayLifecycle.permissionResult / stop | OS権限ダイアログの結果・停止要求・サービス終了 |
| OverlayInteraction.count / index | PageLayout.count / index |
| OverlayInteraction.tap / hide / touchMode / next / previous | OverlayService.showCloseButton / hideCloseButton / passThrough / turnPage |
| PixelGeometry.pixelAxis / cropInsets | Crop.bounds / normalized、PreviewRegion.bounds（丸め後の候補をモデルの入力にする） |
| PixelGeometry.divider / nextEdge / allocate | PageLayout.moveCut / bounds の丸めと境界クランプ |
| PixelGeometry.shared / expandedPage | PageLayout.bounds の共有帯と最終クランプ |

## 証明の限界と前提

- Lean が検証するのは上記の数学的モデル。Markdown仕様書全体の正当性や、Kotlin実装がモデルと等価であることは自動証明しない。
- URIモデルは名前とURIの参照状態を表す。トリミング・ページ・保存日時・物理ファイル・Bitmap・権限の外部取消・Android UI・実際の並行実行を抽象化している。名前変更について日時や編集情報を変えないことはJVMテストで補う。
- 名前の正規化、重複検査、上書き確認、I/O完了、読み取り結果は呼び出し側で検証した入力として与える。モデルはアプリ単位の論理的な操作順で、同時実行を証明しない。
- 書き込み失敗の「論理状態不変」は仕様モデルの契約。実装は旧値の再commitを試みるが、物理ディスク障害で再commitも失敗することまで証明できない。
- revisionは数学上のNat。実装のLongのオーバーフローやOSからの外部書き換えは未モデル化。
- URI比較は同じ文字列であることを前提にする。OSの権限共有、別URIが同一文書を参照するケース、アプリ外から付与／取消された権限は対象外。
- 実装と不変条件の対応はコードレビューとUnit Testで検証し、AndroidのUIはエミュレーター／実機で確認する。
- オーバーレイモデルはイベントが直列化され、非同期結果に正しい要求トークンが付くことが前提。KotlinはActivityとServiceに状態を分散しており、停止要求からonDestroyまでの競合・イベント配送順・権限の現実の取消・ウィンドウの実際の表示は証明対象外。現行コードの同等性は未証明であり、停止直後の再読込・権限結果の競合は追加の実装テスト候補とする。
- 操作モデルのページ数とインデックスは抽象的な整数で、タイマーは非表示イベントとして与える。2.5秒の実時間、表示位置、拡縮、透明度制約やBitmapの寿命は証明対象外。ページ境界の整数計算は別モデルで検証する。
- 座標モデルでは正規化クロップの比率を1000分率で表現し、画像サイズとページ境界の丸め後候補を任意の整数として受け取る。KotlinのFloat/Double演算、NaN/Infinity、実際の正規化座標の精度、表示上のズーム/パン、画面座標変換は未証明。境界移動は指定した最小間隔を収容できることが前提。
- ピクセルは右・下端を含まない半開区間。LeanのNatは非負かつ桁あふれなし。KotlinのInt/Doubleとの対応は正の実画像サイズおよび有限座標を前提に、PixelGeometryTestの決定的乱数・極小・縦長・Int.MAX_VALUE・奇数共有行のテストで補う。
- ページ数がクロップ高さを超えると、全ページを非空にするため同じ行を再利用する必要があり、指定重複率と実際の重複は一致しない場合がある。

## 実行

導入時は固定ツールチェーンでクリーンな `lake build` を実行し、合計91件の定理と17件の具体例がすべてコンパイル成功。GitHub Actionsでの実行は別途確認する。

Elanで固定ツールチェーンを用意した環境で:

```sh
cd formal
lake build
```

GitHub Actionsの **Formal specification (Lean 4)** でも独立して検証する。証明中の未証明箇所を許容しないため警告をエラー化する。定理やモデルを変更した場合は本書の対応関係と実装テストも更新する。
