import Std

set_option warningAsError true

/-! # Logical overlay lifecycle and interaction specification
The model represents an accepted current render, not physical WindowManager
visibility during an Android callback or a previous frame's removal. Events
are serialized and asynchronous results carry the request's immutable token.
-/
namespace OverlayLifecycle

-- 画像の準備状況。未選択・読み込み中・利用可能・失敗後に再試行可能の4種類。
inductive ImagePhase
  | none | pending | ready | unready
  deriving DecidableEq, Repr

-- オーバーレイ要求の論理状態。物理的なWindowManagerの表示状態とは別。
inductive DisplayPhase
  | stopped | waitingImage | waitingPermission | starting | showing
  deriving DecidableEq, Repr

-- 非同期処理の結果。成功・画像消失・メモリ不足・その他の失敗を区別する。
inductive Result
  | success | missing | memoryError | otherError
  deriving DecidableEq, Repr

-- 画像準備、権限、表示意思、描画受理を独立して持つ。
-- previewTicket/renderTicketは別々の要求世代であり、古い完了通知の識別に使う。
structure State where
  image : ImagePhase := .none
  permission : Bool := false
  requested : Bool := false
  rendered : Bool := false
  previewTicket : Nat := 0
  renderTicket : Nat := 0
  deriving DecidableEq, Repr

/-- A render requires user intent, a usable current image, and OS permission. -/
-- 描画結果を受理できる条件は表示要求・画像準備完了・権限許可の3つすべて。
def canRender (s : State) : Bool :=
  s.requested && s.image == .ready && s.permission

-- 画像や権限の待ち状態から表示状態を計算する。表示要求がなければ常に停止。
def phase (s : State) : DisplayPhase :=
  if !s.requested then .stopped
  else if s.image != .ready then .waitingImage
  else if !s.permission then .waitingPermission
  else if s.rendered then .showing
  else .starting

/-- Both UI toggles are projections of one logical requested state. -/
-- 上下のトグルに使う共通の値（停止ボタン表示の有無、有効かどうか）。
def toggle (s : State) : Bool × Bool :=
  (s.requested, s.requested || s.image != .none)

-- 表示意思と描画受理フラグを消し、描画世代を更新して旧結果を無効化する。
def stop (s : State) : State :=
  { s with requested := false, rendered := false, renderTicket := s.renderTicket + 1 }

-- 停止に加えて画像を未選択にし、プレビュー世代も更新する。
def clearImage (s : State) : State :=
  { stop s with image := .none, previewTicket := s.previewTicket + 1 }

/-- A new source invalidates both the preview and overlay render results. -/
-- 画像を読み込み中にして両方の要求世代を進める。現在の表示意思は維持する。
def chooseImage (s : State) : State :=
  { s with image := .pending, rendered := false, previewTicket := s.previewTicket + 1, renderTicket := s.renderTicket + 1 }

-- 未選択なら何もしない。再試行可能な画像なら再読み込みを開始し、表示意思を立てる。
def requestShow (s : State) : State :=
  if s.image == .none then s
  else if s.image == .unready then
    { s with image := .pending, requested := true, rendered := false, previewTicket := s.previewTicket + 1, renderTicket := s.renderTicket + 1 }
  else { s with requested := true }

-- 最新世代の読み込み中結果だけ受理。消失・その他の失敗なら解除、メモリ不足なら選択を残して停止。
def previewResult (s : State) (ticket : Nat) (result : Result) : State :=
  if s.previewTicket == ticket && s.image == .pending then
    match result with
    | .success => { s with image := .ready }
    | .missing | .otherError => clearImage s
    | .memoryError => { stop s with image := .unready }
  else s

-- 最新世代で描画受理条件を満たす結果だけ処理する。失敗なら原因に応じて解除または停止する。
def renderResult (s : State) (ticket : Nat) (result : Result) : State :=
  if s.renderTicket == ticket && canRender s then
    match result with
    | .success => { s with rendered := true }
    | .missing => clearImage s
    | .memoryError | .otherError => stop s
  else s

-- 許可は権限フラグのみ更新し、拒否は停止する。新たな表示意思は作らない。
def permissionResult (s : State) (allowed : Bool) : State :=
  if allowed then { s with permission := true }
  else { stop s with permission := false }

-- 描画可能なら古い描画を無効化して描画世代を進める。それ以外は何もしない。
def refresh (s : State) : State :=
  if canRender s then
    { s with rendered := false, renderTicket := s.renderTicket + 1 }
  else s

-- 再起動で要求を停止し、選択済み画像は読み込み中に戻す。自動表示はしない。
def reboot (s : State) : State :=
  { stop s with
    image := if s.image == .none then .none else .pending,
    previewTicket := s.previewTicket + 1 }

-- モデルに外から渡すイベントの列挙。非同期結果には要求時の世代を付ける。
inductive Event
  | choose | clear | show | stop | toggle
  | preview (ticket : Nat) (result : Result)
  | render (ticket : Nat) (result : Result)
  | permission (allowed : Bool)
  | refresh | reboot
  deriving DecidableEq, Repr

-- イベントを1つ適用して次状態を計算する。トグルは現在の表示意思を反転する。
def step (s : State) : Event → State
  | .choose => chooseImage s
  | .clear => clearImage s
  | .show => requestShow s
  | .stop => stop s
  | .toggle => if s.requested then stop s else requestShow s
  | .preview ticket result => previewResult s ticket result
  | .render ticket result => renderResult s ticket result
  | .permission allowed => permissionResult s allowed
  | .refresh => refresh s
  | .reboot => reboot s

/-- INV-OVL-01: accepted current renders require intent, a ready image and permission.
An outstanding show request also requires a selected image. -/
-- INV-OVL-01。表示要求には選択が必要で、描画受理にはさらに画像準備完了と権限が必要。
def Valid (s : State) : Prop :=
  (s.requested = true → s.image ≠ .none) ∧
  (s.rendered = true → s.requested = true ∧ s.image = .ready ∧ s.permission = true)

-- 初期状態は表示要求も描画受理もないので不変条件を満たす。
theorem initial_valid : Valid {} := by unfold Valid; decide

-- 停止後は表示要求と描画受理の両方がfalseなので不変条件を満たす。
theorem stop_valid (s : State) : Valid (stop s) := by simp [Valid, stop]

-- 画像解除では停止も同時に行うため、画像なしで表示要求が残らない。
theorem clear_valid (s : State) : Valid (clearImage s) := by simp [Valid, clearImage, stop]

-- 画像選択直後は読み込み中で描画未受理。表示意思の有無によらず安全。
theorem choose_valid (s : State) : Valid (chooseImage s) := by simp [Valid, chooseImage]

-- 安全な状態からの表示要求も安全。未選択／再試行／それ以外を場合分けする。
theorem show_valid (s : State) (h : Valid s) : Valid (requestShow s) := by
  unfold requestShow
  split
  · exact h
  · split
    · simp [Valid]
    · simp_all [Valid]

-- プレビュー結果を受けても安全性は維持される。
-- 古い通知は状態不変。最新の成功時は読み込み中なので元々描画未受理、失敗時は停止または解除。
theorem preview_valid (s : State) (h : Valid s) (ticket : Nat) (r : Result) :
    Valid (previewResult s ticket r) := by
  unfold previewResult
  split
  · rename_i hc
    have hp : s.image = .pending := by simpa using ((Bool.and_eq_true_iff.mp hc)).2
    cases r with
    | success =>
      have hn : s.rendered = false := by
        cases hh : s.rendered
        · rfl
        · have := (h.2 hh).2.1
          simp_all
      simp [Valid, hn]
    | missing => exact clear_valid s
    | memoryError => simp [Valid, stop]
    | otherError => exact clear_valid s
  · exact h

-- 描画結果を受けても安全性は維持される。
-- 最新の成功はcanRenderの3条件が成立する時だけ。失敗時は停止または解除。古い通知は無視する。
theorem render_valid (s : State) (h : Valid s) (ticket : Nat) (r : Result) :
    Valid (renderResult s ticket r) := by
  unfold renderResult
  split
  · rename_i hc
    have hr : s.requested = true ∧ s.image = .ready ∧ s.permission = true := by
      have := ((Bool.and_eq_true_iff.mp hc)).2
      simpa [canRender, Bool.and_eq_true, and_assoc] using this
    cases r with
    | success => simp [Valid, hr.1, hr.2.1, hr.2.2]
    | missing => exact clear_valid s
    | memoryError => exact stop_valid s
    | otherError => exact stop_valid s
  · exact h

-- 権限拒否は停止、許可は権限フラグだけ変更するため、いずれも安全。
theorem permission_valid (s : State) (h : Valid s) (allowed : Bool) :
    Valid (permissionResult s allowed) := by
  cases allowed
  · simp [permissionResult, Valid, stop]
  · constructor
    · exact h.1
    · intro hr
      exact ⟨(h.2 hr).1, (h.2 hr).2.1, rfl⟩

-- 描画更新は受理フラグを落とすだけなので、必要な条件を破壊しない。
theorem refresh_valid (s : State) (h : Valid s) : Valid (refresh s) := by
  unfold refresh
  split
  · exact ⟨h.1, by simp⟩
  · exact h

-- 再起動後は要求・描画受理ともに停止しており安全。
theorem reboot_valid (s : State) : Valid (reboot s) := by simp [Valid, reboot, stop]

-- 任意の1イベントで安全性が保たれる。すべてのイベントを列挙し個別証明を適用する。
theorem step_preserves_valid (s : State) (h : Valid s) (event : Event) :
    Valid (step s event) := by
  cases event with
  | choose => exact choose_valid s
  | clear => exact clear_valid s
  | «show» => exact show_valid s h
  | stop => exact stop_valid s
  | toggle =>
    simp only [step]
    split
    · exact stop_valid s
    · exact show_valid s h
  | preview ticket r => exact preview_valid s h ticket r
  | render ticket r => exact render_valid s h ticket r
  | permission allowed => exact permission_valid s h allowed
  | refresh => exact refresh_valid s h
  | reboot => exact reboot_valid s

-- イベント列を先頭から適用し、最後の状態を返す。
def execute (s : State) : List Event → State
  | [] => s
  | event :: rest => execute (step s event) rest

/-- Every finite event prefix preserves the display safety invariant. -/
-- 任意の安全な初期状態と任意の有限イベント列で最終状態は安全。
-- 空列は初期状態そのまま。非空列は先頭の安全性を示し、残りの列に帰納法を適用する。
theorem sequence_preserves_valid (s : State) (h : Valid s) (events : List Event) :
    Valid (execute s events) := by
  induction events generalizing s with
  | nil => exact h
  | cons event rest ih => exact ih (step s event) (step_preserves_valid s h event)

-- 空の初期状態から到達可能なすべての状態が安全。初期状態とイベント列の証明を組み合わせる。
theorem reachable_valid (events : List Event) : Valid (execute {} events) :=
  sequence_preserves_valid {} initial_valid events

/-- INV-OVL-02: a stale preview result cannot modify any part of the state. -/
-- プレビュー世代が異なる結果は、成功・失敗に関係なく全状態を変えない。
theorem stale_preview_ignored (s : State) (ticket : Nat) (r : Result)
    (h : s.previewTicket ≠ ticket) : previewResult s ticket r = s := by
  simp [previewResult, h]

-- 描画世代が異なる結果は、成功・失敗に関係なく全状態を変えない。
theorem stale_render_ignored (s : State) (ticket : Nat) (r : Result)
    (h : s.renderTicket ≠ ticket) : renderResult s ticket r = s := by
  simp [renderResult, h]

-- 停止操作の直後は論理状態が停止になる。
theorem stop_cancels_request (s : State) : phase (stop s) = .stopped := by
  simp [stop, phase]

/-- A render completion for a stopped request must not reopen the overlay. -/
-- 停止直後はcanRenderがfalseなので、どの描画結果も再起動させない。
theorem stopped_render_ignored (s : State) (ticket : Nat) (r : Result) :
    renderResult (stop s) ticket r = stop s := by
  simp [renderResult, canRender, stop]

/-- A late permission grant cannot initiate a stopped overlay. -/
-- 停止後の遅延した権限許可は、表示意思を再設定しない。
theorem stopped_permission_cannot_restart (s : State) :
    phase (permissionResult (stop s) true) = .stopped := by
  simp [permissionResult, stop, phase]

-- 権限拒否は必ず停止状態にする。
theorem permission_denial_stops (s : State) :
    phase (permissionResult s false) = .stopped := by
  simp [permissionResult, stop, phase]

-- 画像解除後は停止し、かつ画像未選択になることを同時に示す。
theorem clear_stops_and_removes_image (s : State) :
    phase (clearImage s) = .stopped ∧ (clearImage s).image = .none := by
  simp [clearImage, stop, phase]

-- 現在読み込み中の画像が消失した場合、選択解除を実行する。
theorem preview_missing_clears (s : State) (hp : s.image = .pending) :
    previewResult s s.previewTicket .missing = clearImage s := by
  simp [previewResult, hp]

-- 現在の有効な描画要求で画像が消失したら選択解除を実行する。
theorem render_missing_clears (s : State) (h : canRender s = true) :
    renderResult s s.renderTicket .missing = clearImage s := by
  simp [renderResult, h]

-- 有効な描画途中のメモリ不足では画像状態を維持して停止する。
theorem render_memory_error_preserves_selection (s : State) (h : canRender s = true) :
    (renderResult s s.renderTicket .memoryError).image = s.image ∧
    phase (renderResult s s.renderTicket .memoryError) = .stopped := by
  simp [renderResult, h, stop, phase]

-- 再起動の結果は必ず停止であり、自動表示しない。
theorem no_auto_show_after_reboot (s : State) : phase (reboot s) = .stopped := by
  simp [reboot, stop, phase]

-- 未選択の表示要求イベントでは状態を変更しない。
theorem no_selection_cannot_start (s : State) (h : s.image = .none) :
    requestShow s = s := by simp [requestShow, h]

-- 権限がない状態ではどんな描画結果も受理しない。
theorem waiting_permission_cannot_render (s : State) (h : s.permission = false)
    (ticket : Nat) (r : Result) : renderResult s ticket r = s := by
  simp [renderResult, canRender, h]

-- 停止後の読み込み成功通知は画像を更新しても自動表示しない。
theorem stopped_preview_cannot_restart (s : State) (ticket : Nat) :
    phase (previewResult (stop s) ticket .success) = .stopped := by
  unfold previewResult
  split <;> simp [stop, phase]

-- 再選択でプレビュー世代が増えるので、直前の要求の完了を無視する。
theorem new_selection_invalidates_preview (s : State) (r : Result) :
    previewResult (chooseImage s) s.previewTicket r = chooseImage s := by
  apply stale_preview_ignored
  simp [chooseImage]

-- 再選択で描画世代が増えるので、直前の要求の完了を無視する。
theorem new_selection_invalidates_render (s : State) (r : Result) :
    renderResult (chooseImage s) s.renderTicket r = chooseImage s := by
  apply stale_render_ignored
  simp [chooseImage]

-- 現在の読み込み中画像でメモリ不足になったら再試行可能にして停止する。
theorem preview_memory_error_preserves_selection (s : State) (h : s.image = .pending) :
    (previewResult s s.previewTicket .memoryError).image = .unready ∧
    phase (previewResult s s.previewTicket .memoryError) = .stopped := by
  simp [previewResult, h, stop, phase]

-- 未選択かつ表示要求なしならトグルは開始表示・無効になる。
theorem unselected_toggle_disabled (s : State) (h : s.image = .none)
    (hs : s.requested = false) : toggle s = (false, false) := by
  simp [toggle, h, hs]

-- 表示要求中はトグルが停止表示・有効になり、保留中でも停止可能。
theorem requested_toggle_can_stop (s : State) (h : s.requested = true) :
    toggle s = (true, true) := by simp [toggle, h]

-- Concrete event sequence: grant may arrive after stop; it cannot open the overlay.
-- 具体例: 権限許可待ちで停止してから許可と旧描画完了が届いても停止のまま。
example : phase (execute {} [.choose, .show, .preview 1 .success, .stop,
  .permission true, .render 1 .success]) = .stopped := by decide

-- 具体例: 画像準備・権限許可・最新描画成功の順に揃うと表示中になる。
example : phase (execute {} [.choose, .show, .preview 1 .success,
  .permission true, .render 1 .success]) = .showing := by decide

-- 具体例: 再描画が要求された後に旧描画が完了しても開始中のまま。
example : phase (execute {} [.choose, .show, .preview 1 .success,
  .permission true, .refresh, .render 1 .success]) = .starting := by decide

end OverlayLifecycle

namespace OverlayInteraction

-- ページ数・0始まりの現在ページ・タッチ透過・操作ボタンの表示状態を持つ。
structure State where
  count : Nat := 1
  index : Nat := 0
  touchThrough : Bool := false
  controls : Bool := false
  deriving DecidableEq, Repr

-- INV-OVL-03/04。ページ数は1〜16、現在ページは範囲内、タッチ透過中は操作ボタン非表示。
def Valid (s : State) : Prop :=
  1 ≤ s.count ∧ s.count ≤ 16 ∧ s.index < s.count ∧
  (s.touchThrough = true → s.controls = false)

-- ページ数を1〜16に制限し、現在ページを先頭の0に戻す。
def resize (s : State) (n : Nat) : State :=
  { s with count := min 16 (max 1 n), index := 0 }

-- タッチ透過中なら無視し、操作可能ならボタンを表示する。
def tap (s : State) : State :=
  if s.touchThrough then s else { s with controls := true }

-- タイマーなどの非表示イベントで操作ボタンを隠す。
def hide (s : State) : State := { s with controls := false }

-- タッチ透過の設定を変更し、操作ボタンを隠す。
def touchMode (s : State) (enabled : Bool) : State :=
  { s with touchThrough := enabled, controls := false }

-- 操作ボタンが表示されタッチ透過でない場合だけ次へ進む。末尾で停止する。
def next (s : State) : State :=
  if s.controls && !s.touchThrough then
    { s with index := min (s.count - 1) (s.index + 1) }
  else s

-- 操作ボタンが表示されタッチ透過でない場合だけ前へ戻る。Natの減算は0で止まる。
def previous (s : State) : State :=
  if s.controls && !s.touchThrough then { s with index := s.index - 1 } else s

-- 操作モデルが扱うページ数変更・タップ・非表示・透過切替・前後移動イベント。
inductive Event
  | resize (n : Nat) | tap | hide | touchMode (enabled : Bool) | next | previous
  deriving DecidableEq, Repr

-- 操作イベントを該当する更新関数へ振り分ける。
def step (s : State) : Event → State
  | .resize n => resize s n
  | .tap => tap s
  | .hide => hide s
  | .touchMode enabled => touchMode s enabled
  | .next => next s
  | .previous => previous s

-- 初期ページ数1、現在ページ0、透過・操作ボタンとも無効なので安全。
theorem initial_valid : Valid {} := by unfold Valid; decide

-- ページ数をクランプして0に戻すため必ずページ範囲内。ボタンの条件も維持する。
theorem resize_valid (s : State) (h : Valid s) (n : Nat) : Valid (resize s n) := by
  have hpos : 1 ≤ min 16 (max 1 n) := by omega
  have hmax : min 16 (max 1 n) ≤ 16 := by omega
  exact ⟨hpos, hmax, by change 0 < min 16 (max 1 n); omega, h.2.2.2⟩

-- 透過中なら状態不変、そうでなければボタン表示が許される。
theorem tap_valid (s : State) (h : Valid s) : Valid (tap s) := by
  unfold tap
  split
  · exact h
  · rename_i hc
    exact ⟨h.1, h.2.1, h.2.2.1, by simp_all⟩

-- ボタンを隠すだけなので、ページ範囲と透過の両条件を維持する。
theorem hide_valid (s : State) (h : Valid s) : Valid (hide s) :=
  ⟨h.1, h.2.1, h.2.2.1, by intro; rfl⟩

-- 透過設定を変えてもボタンを隠すので、透過中にボタンが表示されない。
theorem touch_mode_valid (s : State) (h : Valid s) (enabled : Bool) :
    Valid (touchMode s enabled) := ⟨h.1, h.2.1, h.2.2.1, by intro; rfl⟩

-- 次の番号は末尾でクランプするため範囲外にならない。その他の状態も不変。
theorem next_valid (s : State) (h : Valid s) : Valid (next s) := by
  unfold next
  split
  · have hp := h.1
    have hb : min (s.count - 1) (s.index + 1) < s.count := by omega
    exact ⟨h.1, h.2.1, hb, h.2.2.2⟩
  · exact h

-- 前の番号は自然数減算なので0未満にならず、元のページ数未満を維持する。
theorem previous_valid (s : State) (h : Valid s) : Valid (previous s) := by
  unfold previous
  split
  · have hi := h.2.2.1
    have hb : s.index - 1 < s.count := by omega
    exact ⟨h.1, h.2.1, hb, h.2.2.2⟩
  · exact h

-- 全種類の操作に対応する個別の証明から、任意の1操作の安全性を得る。
theorem step_preserves_valid (s : State) (h : Valid s) (event : Event) :
    Valid (step s event) := by
  cases event with
  | resize n => exact resize_valid s h n
  | tap => exact tap_valid s h
  | hide => exact hide_valid s h
  | touchMode e => exact touch_mode_valid s h e
  | next => exact next_valid s h
  | previous => exact previous_valid s h

-- 操作列を順番に適用し、最後の状態を計算する。
def execute (s : State) : List Event → State
  | [] => s
  | event :: rest => execute (step s event) rest

/-- INV-OVL-03/04: every finite interaction sequence has an in-range page
and no visible controls while touch-through is active. -/
-- 安全な状態から任意の有限操作列を実行しても安全性を維持する。
-- 先頭の操作を個別証明で確認し、残りはリストの帰納法で処理する。
theorem sequence_preserves_valid (s : State) (h : Valid s) (events : List Event) :
    Valid (execute s events) := by
  induction events generalizing s with
  | nil => exact h
  | cons event rest ih => exact ih (step s event) (step_preserves_valid s h event)

-- 初期状態から任意の操作列を実行してもページ範囲と透過条件を守る。
theorem reachable_valid (events : List Event) : Valid (execute {} events) :=
  sequence_preserves_valid {} initial_valid events

-- 現在ページが末尾なら次ページ操作でも現在ページは変わらない。
theorem last_page_stays_last (s : State)
    (hi : s.index = s.count - 1) : (next s).index = s.index := by
  unfold next
  split
  · simp [hi]
  · rfl

-- 現在ページが0なら前ページ操作でも0のままになる。
theorem first_page_stays_first (s : State) (hi : s.index = 0) :
    (previous s).index = 0 := by
  unfold previous
  split <;> simp [hi]

-- タッチ透過を有効にすると操作ボタンは非表示になる。
theorem touch_through_disables_controls (s : State) :
    (touchMode s true).controls = false := rfl

-- 透過中の画像タップは状態を一切変更しない。
theorem touch_through_ignores_tap (s : State) (h : s.touchThrough = true) :
    tap s = s := by simp [tap, h]

-- 透過中の前後ページ操作はどちらも状態を変更しない。
theorem touch_through_ignores_navigation (s : State) (h : s.touchThrough = true) :
    next s = s ∧ previous s = s := by simp [next, previous, h]

-- 具体例: 全3ページで次を3回押しても末尾の2で止まる。
example : (execute {} [.resize 3, .tap, .next, .next, .next]).index = 2 := by decide
-- 具体例: ページ数99を指定しても上限16に収まる。
example : (execute {} [.resize 99, .tap, .next, .touchMode true, .tap, .next]).count = 16 := by decide
-- 具体例: 透過を有効にした後のタップや次ページ操作は現在ページを変えない。
example : (execute {} [.resize 3, .tap, .next, .touchMode true, .tap, .next]).index = 1 := by decide
-- 具体例: タップ後に非表示イベントが到着すると操作ボタンが隠れる。
example : (execute {} [.tap, .hide]).controls = false := by decide

end OverlayInteraction
