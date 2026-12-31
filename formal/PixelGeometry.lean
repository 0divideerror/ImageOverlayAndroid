import Std

set_option warningAsError true

/-! # Crop and vertical page geometry
Pixel intervals are half-open. The model takes arbitrary rounded candidates
from the floating-point calculation, then proves the integer clamping layer.
Natural numbers model nonnegative coordinates without machine overflow.
-/
namespace PixelGeometry

-- ピクセル座標の半開区間 [lo, hi)。loは含み、hiは含まない。高さはhi-lo。
structure Interval where
  lo : Nat
  hi : Nat
  deriving DecidableEq, Repr

-- 区間が空でなく、画像サイズextent以内に収まる条件。Natのためloは元々0以上。
def Valid (extent : Nat) (r : Interval) : Prop :=
  r.lo < r.hi ∧ r.hi ≤ extent

/-- Clamp one axis using the same bounds as Crop.bounds and PreviewRegion.bounds.
Signed candidates also account for finite coordinates outside the image. -/
-- 丸め済みの符号付き候補を画像内にクランプする。負の値はtoNatで0、開始位置はextent-1以下、終了位置は開始位置+1以上。
def pixelAxis (extent : Nat) (start finish : Int) : Interval :=
  let lo := min (extent - 1) start.toNat
  ⟨lo, min extent (max (lo + 1) finish.toNat)⟩

-- 画像の幅または高さが1以上なら、丸め候補がどんな整数でも非空かつ画像内になる。
-- simpで定義を展開し、omegaで整数の不等式を証明する。
theorem pixel_axis_valid (extent : Nat) (start finish : Int) (h : 0 < extent) :
    Valid extent (pixelAxis extent start finish) := by
  simp [Valid, pixelAxis]
  omega

-- 画像サイズが1なら任意の入力候補に対して区間は[0,1)だけになる。
theorem one_pixel_axis (start finish : Int) : pixelAxis 1 start finish = ⟨0, 1⟩ := by
  simp [pixelAxis]
  omega

/-- Fixed-point specification of normalized crop insets (1000 = full axis). -/
-- 1000を全長、900を最大削除量とする固定小数点モデル。両端の削除量合計を900以内にする。
def cropInsets (first last : Nat) : Nat × Nat :=
  let a := min 900 first
  (a, min (900 - a) last)

-- 両端からどれだけ削ろうとしても少なくとも100/1000、つまり10%が残る。実際のFloatの精度は対象外。
theorem crop_minimum_retained (first last : Nat) :
    100 ≤ 1000 - ((cropInsets first last).1 + (cropInsets first last).2) := by
  simp [cropInsets]
  omega

/-- Move/resize an edge between the neighboring dividers with a minimum gap. -/
-- 前後の境界から最低gapだけ離れるように移動先を制限する。
def divider (left right gap candidate : Nat) : Nat :=
  min (right - gap) (max (left + gap) candidate)

-- 左右に最低gapを確保できるという前提の下で、移動後も両側の最小間隔を守る。
theorem divider_keeps_spacing (left right gap candidate : Nat)
    (h : left + gap + gap ≤ right) :
    left + gap ≤ divider left right gap candidate ∧
    divider left right gap candidate + gap ≤ right := by
  simp [divider]
  omega

/-- In a sufficiently tall crop reserve one row per remaining page.
In a tiny crop allow equal edges, to be repaired by the final clamp. -/
-- ページの境界を決める。strictなら現在ページに1行、残ページにも必要な行数を確保し、極小画像なら同じ境界を許す。
def nextEdge (strict : Bool) (h prev remaining ideal : Nat) : Nat :=
  if strict then min (h - remaining) (max (prev + 1) ideal)
  else min h (max prev ideal)

-- 現在ページと残ページに必要な行数が元々あるなら、境界は前の境界より大きく、残りの行数も確保する。
theorem strict_edge_reserves_rows (h prev remaining ideal : Nat)
    (hf : prev + 1 + remaining ≤ h) :
    prev < nextEdge true h prev remaining ideal ∧
    nextEdge true h prev remaining ideal + remaining ≤ h := by
  simp [nextEdge]
  omega

-- 極小画像モードでも境界が逆行せず、画像の高さを超えない。
theorem weak_edge_is_monotone (h prev remaining ideal : Nat) (hp : prev ≤ h) :
    prev ≤ nextEdge false h prev remaining ideal ∧
    nextEdge false h prev remaining ideal ≤ h := by
  simp [nextEdge]
  omega

/-- Consume any list of rounded inner dividers; the final edge is the crop height. -/
-- 丸められた内部境界候補を順に消費し、各ページの区間に変換する。最後の終端は高さhに固定する。
def allocate (strict : Bool) (h prev : Nat) : List Nat → List Interval
  | [] => [⟨prev,h⟩]
  | ideal :: rest =>
    let edge := nextEdge strict h prev (rest.length + 1) ideal
    ⟨prev,edge⟩ :: allocate strict h edge rest

/-- An unbroken chain has matching endpoints, finishes exactly at h,
and, in strict mode, has positive height at every step. -/
-- 区間列が切れ目なく並ぶという仕様。隣の開始位置は前の終端と一致し、最終終端はh。strictなら全区間が非空。
def Chain (strict : Bool) (h prev : Nat) : List Interval → Prop
  | [] => prev = h
  | r :: rs => r.lo = prev ∧ r.lo ≤ r.hi ∧ r.hi ≤ h ∧
    (strict = true → r.lo < r.hi) ∧ Chain strict h r.hi rs

-- 全ページに最低1行を割り当て可能なら、任意の境界候補列を隙間なく非空のページへ変換できる。
-- 内部境界リストの帰納法。現在ページの割当はstrict_edge_reserves_rowsで、残りは帰納法の仮定で証明する。
theorem strict_allocation_tiles (h prev : Nat) (ideals : List Nat)
    (hf : prev + ideals.length + 1 ≤ h) :
    Chain true h prev (allocate true h prev ideals) := by
  induction ideals generalizing prev with
  | nil =>
    simp [allocate, Chain] at *
    omega
  | cons ideal rest ih =>
    have hh : prev + 1 + (rest.length + 1) ≤ h := by
      simp at hf
      omega
    have he := strict_edge_reserves_rows h prev (rest.length+1) ideal hh
    have hr : nextEdge true h prev (rest.length+1) ideal + rest.length + 1 ≤ h := by omega
    have hb : nextEdge true h prev (rest.length+1) ideal ≤ h := by omega
    exact ⟨rfl, Nat.le_of_lt he.1, hb, fun _ => he.1, ih _ hr⟩

-- 行数不足でも順序・全体のカバーを維持する。空の基本区間は後の最終クランプで修復する。
theorem weak_allocation_tiles (h prev : Nat) (ideals : List Nat) (hp : prev ≤ h) :
    Chain false h prev (allocate false h prev ideals) := by
  induction ideals generalizing prev with
  | nil => simp [allocate, Chain, hp]
  | cons ideal rest ih =>
    have he := weak_edge_is_monotone h prev (rest.length+1) ideal hp
    exact ⟨rfl, he.1, he.2, by intro bad; contradiction, ih _ he.2⟩

-- 境界候補がn個ならページはn+1個。空の候補は1ページ、候補を1つ追加するたびページが1増える。
theorem allocation_count (strict : Bool) (h prev : Nat) (ideals : List Nat) :
    (allocate strict h prev ideals).length = ideals.length + 1 := by
  induction ideals generalizing prev with
  | nil => rfl
  | cons ideal rest ih => simp [allocate, ih]

/-- Select strict or tiny-image allocation using the number of pages. -/
-- 高さと要求ページ数を比較し、十分な場合はstrict、足りない場合はweakを選ぶ。
def pages (h : Nat) (ideals : List Nat) : List Interval :=
  allocate (ideals.length + 1 ≤ h) h 0 ideals

-- どちらの割当モードでも境界候補に依存せず、隙間なくクロップ全体を覆う基本区間列になる。
theorem pages_tile (h : Nat) (ideals : List Nat) :
    Chain (ideals.length + 1 ≤ h) h 0 (pages h ideals) := by
  by_cases hf : ideals.length + 1 ≤ h
  · simpa [pages, hf] using strict_allocation_tiles h 0 ideals (by omega)
  · simpa [pages, hf] using weak_allocation_tiles h 0 ideals (by omega)

-- モードに関係なく、ページ数は内部境界数+1である。
theorem pages_count (h : Nat) (ideals : List Nat) :
    (pages h ideals).length = ideals.length + 1 :=
  allocation_count _ _ _ _

/-- Kotlin rounds nonnegative shared lengths half up and caps overlap at 50%. -/
-- 短い側のページ高さに最大50%の割合を掛け、50を足して100で割ることで四捨五入した共有行数を得る。
def shared (leftLength rightLength percent : Nat) : Nat :=
  (min leftLength rightLength * min 50 percent + 50) / 100

-- 共有行数が左右どちらのページ高さも超えないことを示す。
-- まず割合が50以下なので積の上限を証明し、整数除算後の上限をomegaで示す。
theorem shared_bounded (a b p : Nat) :
    shared a b p ≤ a ∧ shared a b p ≤ b := by
  have hb : min a b * min 50 p ≤ min a b * 50 :=
    Nat.mul_le_mul_left _ (Nat.min_le_left _ _)
  simp [shared]
  omega

-- 重複率0%なら共有行数も必ず0。
theorem zero_overlap (a b : Nat) : shared a b 0 = 0 := by simp [shared]

-- 共有行を整数で半分にして両側に配っても、合計は元の行数と一致する。奇数行も失わない。
theorem split_band_exact (n : Nat) : n / 2 + (n - n / 2) = n := by omega

/-- Final pixel clamp guarantees nonempty slices even when rounded edges coincide. -/
-- 基本区間[a,b)を上下の共有行で拡張し、最終クランプで画像内かつ最低1pxにする。Natの減算は0で止まる。
def expandedPage (h a b extraTop extraBottom : Nat) : Interval :=
  let top := min (h-1) (a-extraTop)
  ⟨top, min h (max (top+1) (b+extraBottom))⟩

-- 高さh>0なら、どの基本境界・上下の余白を与えても有効な非空区間になる。
-- ValidとexpandedPageを展開し、omegaでクランプ結果の不等式を証明する。
theorem page_nonempty_inside (h a b t e : Nat) (hh : h > 0) :
    Valid h (expandedPage h a b t e) := by
  simp [Valid, expandedPage]
  omega

-- クロップ自体が元画像内の非空区間なら、クロップ相対座標を元画像座標へ戻しても内側かつ非空。
-- page_nonempty_insideを利用し、クロップ開始位置の加算が範囲条件を維持することを示す。
theorem page_inside_source (source cropLo cropHi a b t e : Nat)
    (hc : cropLo < cropHi ∧ cropHi ≤ source) :
    let r := expandedPage (cropHi-cropLo) a b t e
    cropLo ≤ cropLo+r.lo ∧ cropLo+r.lo < cropLo+r.hi ∧ cropLo+r.hi ≤ cropHi ∧ cropLo+r.hi ≤ source := by
  have hv := page_nonempty_inside (cropHi-cropLo) a b t e (by omega)
  change (expandedPage (cropHi-cropLo) a b t e).lo <
    (expandedPage (cropHi-cropLo) a b t e).hi ∧
    (expandedPage (cropHi-cropLo) a b t e).hi ≤ cropHi-cropLo at hv
  dsimp
  omega

-- 基本区間が非空で上下の共有行を含めても画像内なら、最終クランプは何も変更しない。
-- 各min/maxが元の座標を選ぶことを順に証明する。
theorem strict_page_needs_no_repair (h a b t e : Nat)
    (hab : a < b) (ht : t ≤ a) (he : b+e ≤ h) :
    expandedPage h a b t e = ⟨a-t,b+e⟩ := by
  unfold expandedPage
  have hlo : min (h-1) (a-t) = a-t := by omega
  rw [hlo]
  dsimp
  have hmax : max (a-t+1) (b+e) = b+e := by omega
  rw [hmax]
  have hmin : min h (b+e) = b+e := by omega
  rw [hmin]

/-- With strict edges the actual intersection equals the shared band, including odd sizes. -/
-- 隣接する基本区間[a,b)と[b,c)が非空で外側余白も範囲内なら、実際の共通部分は計算した共有行数nと完全一致する。
-- 共有帯の上限で内側余白の妥当性を示し、strict_page_needs_no_repairで両区間を展開して共通部分を計算する。
theorem adjacent_intersection (h a b c outerTop outerBottom percent : Nat)
    (hab : a < b) (hbc : b < c) (ht : outerTop ≤ a) (he : c+outerBottom ≤ h) :
    let n := shared (b-a) (c-b) percent
    let left := expandedPage h a b outerTop (n-n/2)
    let right := expandedPage h b c (n/2) outerBottom
    max left.lo right.lo = b-n/2 ∧ min left.hi right.hi = b+(n-n/2) ∧
      min left.hi right.hi - max left.lo right.lo = n := by
  dsimp
  have hb := shared_bounded (b-a) (c-b) percent
  rw [strict_page_needs_no_repair _ _ _ _ _ hab ht (by omega)]
  rw [strict_page_needs_no_repair _ _ _ _ _ hbc (by omega) he]
  simp
  omega

/-- Zero overlap returns unmodified strict base intervals. -/
-- 重複なし・非空の基本区間はそのまま返る。最終クランプ不要の定理を共有行0で利用する。
theorem zero_overlap_page (h a b : Nat) (hab : a < b) (hb : b ≤ h) :
    expandedPage h a b 0 0 = ⟨a,b⟩ := by
  simpa using strict_page_needs_no_repair h a b 0 0 hab (by omega) (by omega)

/-- Even with coinciding base edges, final clamping leaves no uncovered row
between adjacent pages. Extra overlap can only extend a base interval. -/
-- 基本区間の順序を守っている限り、画像が極小で境界が同じでも修復後の隣接ページに隙間は生じない。
theorem adjacent_pages_have_no_gap (h a b c t1 e1 t2 e2 : Nat)
    (hh : 0 < h) (hab : a ≤ b) (hbc : b ≤ c) (hc : c ≤ h) :
    (expandedPage h b c t2 e2).lo ≤ (expandedPage h a b t1 e1).hi := by
  simp [expandedPage]
  omega

-- 最初の基本境界が0なら拡張後の先頭もクロップ先頭0。
theorem first_page_starts_at_crop (h b t e : Nat) :
    (expandedPage h 0 b t e).lo = 0 := by simp [expandedPage]

-- 最後の基本境界がhなら拡張後の末尾もクロップ末尾h。
theorem last_page_ends_at_crop (h a t e : Nat) :
    (expandedPage h a h t e).hi = h := by
  simp [expandedPage]
  omega

/-- A tiny crop of just one row always gives exactly that row. -/
-- クロップ高さが1ならどの入力でも唯一の有効範囲[0,1)を返す。
theorem tiny_page_is_one_row (a b t e : Nat) :
    expandedPage 1 a b t e = ⟨0,1⟩ := by
  simp [expandedPage]
  omega

-- 具体例: 高さ10に極端な内部境界0,0,99を与えても4ページすべてが非空。
example : pages 10 [0, 0, 99] = [⟨0,1⟩,⟨1,2⟩,⟨2,9⟩,⟨9,10⟩] := by decide
-- 具体例: 高さ2で4ページを要求すると基本区間の一部は空になる。最終クランプで修復する。
example : pages 2 [0, 1, 2] = [⟨0,0⟩,⟨0,1⟩,⟨1,2⟩,⟨2,2⟩] := by decide
-- 具体例: 高さ5と8のページの50%共有は四捨五入して3行。
example : shared 5 8 50 = 3 := by decide
-- 具体例: 共有帯3行のうち2行を前ページの下へ追加し、[0,7)にする。
example : expandedPage 13 0 5 0 2 = ⟨0,7⟩ := by decide
-- 具体例: 残り1行を次ページの上へ追加し、[4,13)にする。共通部分は[4,7)。
example : expandedPage 13 5 13 1 0 = ⟨4,13⟩ := by decide
-- 具体例: 開始候補が負、終了候補が巨大でも画像全体[0,1000000)にクランプされる。
example : pixelAxis 1000000 (-30) 9999999 = ⟨0,1000000⟩ := by decide

end PixelGeometry
