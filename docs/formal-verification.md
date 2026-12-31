# 形式仕様・Lean 4 PoC

[機能仕様書](specification.md) に定義した重要な不変条件を [Lean 4 モデル](../formal/ImageOverlayFormal.lean) に写像し、演繹的に検証する。Lean 4.19.0固定、標準ライブラリのみ使用。

## 証明の対象

| 仕様ID | 定理 | 証明すること |
|---|---|---|
| INV-URI-01 | releaseUnused_safe, releaseUnused_keeps_referenced, releaseUnused_releases_unreferenced, step_safe, sequence_safe | モデル内の選択・解除・保存・削除・名前変更・復元の任意の有限操作列で、事後状態に参照が残るURIへの解放要求は発生しない |
| INV-STATE-01（一部） | stale_clear_unchanged, select_increments_revision | 選択スナップショット不一致時の解除は状態を変えない。再選択時も世代を更新する |
| INV-SET-01 | failed_save_unchanged, failed_delete_unchanged, failed_rename_unchanged | 保存成否をfalseと与えた場合は論理状態を変更せず解放要求しない |
| INV-SET-02（一部） | unreadable_restore_unchanged, stale_restore_unchanged | 読み取り不可／現在性検証失敗の復元は元状態を維持する |
| INV-SET-03（一部） | rename_preserves_uris | 名前変更前後のURI列は一致する |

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

## 証明の限界と前提

- Lean が検証するのは上記の数学的モデル。Markdown仕様書全体の正当性や、Kotlin実装がモデルと等価であることは自動証明しない。
- モデルは名前とURIの参照状態を表す。トリミング・ページ・保存日時・物理ファイル・Bitmap・権限の外部取消・Android UI・実際の並行実行を抽象化している。名前変更について日時や編集情報を変えないことはJVMテストで補う。
- 名前の正規化、重複検査、上書き確認、I/O完了、読み取り結果は呼び出し側で検証した入力として与える。モデルはアプリ単位の論理的な操作順で、同時実行を証明しない。
- 書き込み失敗の「論理状態不変」は仕様モデルの契約。実装は旧値の再commitを試みるが、物理ディスク障害で再commitも失敗することまで証明できない。
- revisionは数学上のNat。実装のLongのオーバーフローやOSからの外部書き換えは未モデル化。
- URI比較は同じ文字列であることを前提にする。OSの権限共有、別URIが同一文書を参照するケース、アプリ外から付与／取消された権限は対象外。
- 実装と不変条件の対応はコードレビューとUnit Testで検証し、AndroidのUIはエミュレーター／実機で確認する。
- 次の候補は整数化したクロップ／ページ範囲の非空・上限証明。実装がFloat・丸めを使うため、近似モデルの証明だけで実装の厳密な数値特性を主張しない。

## 実行

導入時は固定ツールチェーンでクリーンな `lake build` を実行し、21件の定理と4件の具体例がすべてコンパイル成功。GitHub Actionsでの実行は別途確認する。

Elanで固定ツールチェーンを用意した環境で:

```sh
cd formal
lake build
```

GitHub Actionsの **Formal specification (Lean 4)** でも独立して検証する。証明中の未証明箇所を許容しないため警告をエラー化する。定理やモデルを変更した場合は本書の対応関係と実装テストも更新する。
