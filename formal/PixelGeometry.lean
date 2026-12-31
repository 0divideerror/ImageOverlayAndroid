import Std

set_option warningAsError true

/-! # Crop and vertical page geometry
Pixel intervals are half-open. The model takes arbitrary rounded candidates
from the floating-point calculation, then proves the integer clamping layer.
Natural numbers model nonnegative coordinates without machine overflow.
-/
namespace PixelGeometry

structure Interval where
  lo : Nat
  hi : Nat
  deriving DecidableEq, Repr

def Valid (extent : Nat) (r : Interval) : Prop :=
  r.lo < r.hi ∧ r.hi ≤ extent

/-- Clamp one axis using the same bounds as Crop.bounds and PreviewRegion.bounds.
Signed candidates also account for finite coordinates outside the image. -/
def pixelAxis (extent : Nat) (start finish : Int) : Interval :=
  let lo := min (extent - 1) start.toNat
  ⟨lo, min extent (max (lo + 1) finish.toNat)⟩

theorem pixel_axis_valid (extent : Nat) (start finish : Int) (h : 0 < extent) :
    Valid extent (pixelAxis extent start finish) := by
  simp [Valid, pixelAxis]
  omega

theorem one_pixel_axis (start finish : Int) : pixelAxis 1 start finish = ⟨0, 1⟩ := by
  simp [pixelAxis]
  omega

/-- Fixed-point specification of normalized crop insets (1000 = full axis). -/
def cropInsets (first last : Nat) : Nat × Nat :=
  let a := min 900 first
  (a, min (900 - a) last)

theorem crop_minimum_retained (first last : Nat) :
    100 ≤ 1000 - ((cropInsets first last).1 + (cropInsets first last).2) := by
  simp [cropInsets]
  omega

/-- Move/resize an edge between the neighboring dividers with a minimum gap. -/
def divider (left right gap candidate : Nat) : Nat :=
  min (right - gap) (max (left + gap) candidate)

theorem divider_keeps_spacing (left right gap candidate : Nat)
    (h : left + gap + gap ≤ right) :
    left + gap ≤ divider left right gap candidate ∧
    divider left right gap candidate + gap ≤ right := by
  simp [divider]
  omega

/-- In a sufficiently tall crop reserve one row per remaining page.
In a tiny crop allow equal edges, to be repaired by the final clamp. -/
def nextEdge (strict : Bool) (h prev remaining ideal : Nat) : Nat :=
  if strict then min (h - remaining) (max (prev + 1) ideal)
  else min h (max prev ideal)

theorem strict_edge_reserves_rows (h prev remaining ideal : Nat)
    (hf : prev + 1 + remaining ≤ h) :
    prev < nextEdge true h prev remaining ideal ∧
    nextEdge true h prev remaining ideal + remaining ≤ h := by
  simp [nextEdge]
  omega

theorem weak_edge_is_monotone (h prev remaining ideal : Nat) (hp : prev ≤ h) :
    prev ≤ nextEdge false h prev remaining ideal ∧
    nextEdge false h prev remaining ideal ≤ h := by
  simp [nextEdge]
  omega

/-- Consume any list of rounded inner dividers; the final edge is the crop height. -/
def allocate (strict : Bool) (h prev : Nat) : List Nat → List Interval
  | [] => [⟨prev,h⟩]
  | ideal :: rest =>
    let edge := nextEdge strict h prev (rest.length + 1) ideal
    ⟨prev,edge⟩ :: allocate strict h edge rest

/-- An unbroken chain has matching endpoints, finishes exactly at h,
and, in strict mode, has positive height at every step. -/
def Chain (strict : Bool) (h prev : Nat) : List Interval → Prop
  | [] => prev = h
  | r :: rs => r.lo = prev ∧ r.lo ≤ r.hi ∧ r.hi ≤ h ∧
    (strict = true → r.lo < r.hi) ∧ Chain strict h r.hi rs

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

theorem weak_allocation_tiles (h prev : Nat) (ideals : List Nat) (hp : prev ≤ h) :
    Chain false h prev (allocate false h prev ideals) := by
  induction ideals generalizing prev with
  | nil => simp [allocate, Chain, hp]
  | cons ideal rest ih =>
    have he := weak_edge_is_monotone h prev (rest.length+1) ideal hp
    exact ⟨rfl, he.1, he.2, by intro bad; contradiction, ih _ he.2⟩

theorem allocation_count (strict : Bool) (h prev : Nat) (ideals : List Nat) :
    (allocate strict h prev ideals).length = ideals.length + 1 := by
  induction ideals generalizing prev with
  | nil => rfl
  | cons ideal rest ih => simp [allocate, ih]

/-- Select strict or tiny-image allocation using the number of pages. -/
def pages (h : Nat) (ideals : List Nat) : List Interval :=
  allocate (ideals.length + 1 ≤ h) h 0 ideals

theorem pages_tile (h : Nat) (ideals : List Nat) :
    Chain (ideals.length + 1 ≤ h) h 0 (pages h ideals) := by
  by_cases hf : ideals.length + 1 ≤ h
  · simpa [pages, hf] using strict_allocation_tiles h 0 ideals (by omega)
  · simpa [pages, hf] using weak_allocation_tiles h 0 ideals (by omega)

theorem pages_count (h : Nat) (ideals : List Nat) :
    (pages h ideals).length = ideals.length + 1 :=
  allocation_count _ _ _ _

/-- Kotlin rounds nonnegative shared lengths half up and caps overlap at 50%. -/
def shared (leftLength rightLength percent : Nat) : Nat :=
  (min leftLength rightLength * min 50 percent + 50) / 100

theorem shared_bounded (a b p : Nat) :
    shared a b p ≤ a ∧ shared a b p ≤ b := by
  have hb : min a b * min 50 p ≤ min a b * 50 :=
    Nat.mul_le_mul_left _ (Nat.min_le_left _ _)
  simp [shared]
  omega

theorem zero_overlap (a b : Nat) : shared a b 0 = 0 := by simp [shared]

theorem split_band_exact (n : Nat) : n / 2 + (n - n / 2) = n := by omega

/-- Final pixel clamp guarantees nonempty slices even when rounded edges coincide. -/
def expandedPage (h a b extraTop extraBottom : Nat) : Interval :=
  let top := min (h-1) (a-extraTop)
  ⟨top, min h (max (top+1) (b+extraBottom))⟩

theorem page_nonempty_inside (h a b t e : Nat) (hh : h > 0) :
    Valid h (expandedPage h a b t e) := by
  simp [Valid, expandedPage]
  omega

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
theorem zero_overlap_page (h a b : Nat) (hab : a < b) (hb : b ≤ h) :
    expandedPage h a b 0 0 = ⟨a,b⟩ := by
  simpa using strict_page_needs_no_repair h a b 0 0 hab (by omega) (by omega)

/-- Even with coinciding base edges, final clamping leaves no uncovered row
between adjacent pages. Extra overlap can only extend a base interval. -/
theorem adjacent_pages_have_no_gap (h a b c t1 e1 t2 e2 : Nat)
    (hh : 0 < h) (hab : a ≤ b) (hbc : b ≤ c) (hc : c ≤ h) :
    (expandedPage h b c t2 e2).lo ≤ (expandedPage h a b t1 e1).hi := by
  simp [expandedPage]
  omega

theorem first_page_starts_at_crop (h b t e : Nat) :
    (expandedPage h 0 b t e).lo = 0 := by simp [expandedPage]

theorem last_page_ends_at_crop (h a t e : Nat) :
    (expandedPage h a h t e).hi = h := by
  simp [expandedPage]
  omega

/-- A tiny crop of just one row always gives exactly that row. -/
theorem tiny_page_is_one_row (a b t e : Nat) :
    expandedPage 1 a b t e = ⟨0,1⟩ := by
  simp [expandedPage]
  omega

example : pages 10 [0, 0, 99] = [⟨0,1⟩,⟨1,2⟩,⟨2,9⟩,⟨9,10⟩] := by decide
example : pages 2 [0, 1, 2] = [⟨0,0⟩,⟨0,1⟩,⟨1,2⟩,⟨2,2⟩] := by decide
example : shared 5 8 50 = 3 := by decide
example : expandedPage 13 0 5 0 2 = ⟨0,7⟩ := by decide
example : expandedPage 13 5 13 1 0 = ⟨4,13⟩ := by decide
example : pixelAxis 1000000 (-30) 9999999 = ⟨0,1000000⟩ := by decide

end PixelGeometry
