import Std

set_option warningAsError true

/-! # Logical overlay lifecycle and interaction specification
The model represents an accepted current render, not physical WindowManager
visibility during an Android callback or a previous frame's removal. Events
are serialized and asynchronous results carry the request's immutable token.
-/
namespace OverlayLifecycle

inductive ImagePhase
  | none | pending | ready | unready
  deriving DecidableEq, Repr

inductive DisplayPhase
  | stopped | waitingImage | waitingPermission | starting | showing
  deriving DecidableEq, Repr

inductive Result
  | success | missing | memoryError | otherError
  deriving DecidableEq, Repr

structure State where
  image : ImagePhase := .none
  permission : Bool := false
  requested : Bool := false
  rendered : Bool := false
  previewTicket : Nat := 0
  renderTicket : Nat := 0
  deriving DecidableEq, Repr

/-- A render requires user intent, a usable current image, and OS permission. -/
def canRender (s : State) : Bool :=
  s.requested && s.image == .ready && s.permission

def phase (s : State) : DisplayPhase :=
  if !s.requested then .stopped
  else if s.image != .ready then .waitingImage
  else if !s.permission then .waitingPermission
  else if s.rendered then .showing
  else .starting

/-- Both UI toggles are projections of one logical requested state. -/
def toggle (s : State) : Bool × Bool :=
  (s.requested, s.requested || s.image != .none)

def stop (s : State) : State :=
  { s with requested := false, rendered := false, renderTicket := s.renderTicket + 1 }

def clearImage (s : State) : State :=
  { stop s with image := .none, previewTicket := s.previewTicket + 1 }

/-- A new source invalidates both the preview and overlay render results. -/
def chooseImage (s : State) : State :=
  { s with image := .pending, rendered := false, previewTicket := s.previewTicket + 1, renderTicket := s.renderTicket + 1 }

def requestShow (s : State) : State :=
  if s.image == .none then s
  else if s.image == .unready then
    { s with image := .pending, requested := true, rendered := false, previewTicket := s.previewTicket + 1, renderTicket := s.renderTicket + 1 }
  else { s with requested := true }

def previewResult (s : State) (ticket : Nat) (result : Result) : State :=
  if s.previewTicket == ticket && s.image == .pending then
    match result with
    | .success => { s with image := .ready }
    | .missing | .otherError => clearImage s
    | .memoryError => { stop s with image := .unready }
  else s

def renderResult (s : State) (ticket : Nat) (result : Result) : State :=
  if s.renderTicket == ticket && canRender s then
    match result with
    | .success => { s with rendered := true }
    | .missing => clearImage s
    | .memoryError | .otherError => stop s
  else s

def permissionResult (s : State) (allowed : Bool) : State :=
  if allowed then { s with permission := true }
  else { stop s with permission := false }

def refresh (s : State) : State :=
  if canRender s then
    { s with rendered := false, renderTicket := s.renderTicket + 1 }
  else s

def reboot (s : State) : State :=
  { stop s with
    image := if s.image == .none then .none else .pending,
    previewTicket := s.previewTicket + 1 }

inductive Event
  | choose | clear | show | stop | toggle
  | preview (ticket : Nat) (result : Result)
  | render (ticket : Nat) (result : Result)
  | permission (allowed : Bool)
  | refresh | reboot
  deriving DecidableEq, Repr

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
def Valid (s : State) : Prop :=
  (s.requested = true → s.image ≠ .none) ∧
  (s.rendered = true → s.requested = true ∧ s.image = .ready ∧ s.permission = true)

theorem initial_valid : Valid {} := by unfold Valid; decide

theorem stop_valid (s : State) : Valid (stop s) := by simp [Valid, stop]

theorem clear_valid (s : State) : Valid (clearImage s) := by simp [Valid, clearImage, stop]

theorem choose_valid (s : State) : Valid (chooseImage s) := by simp [Valid, chooseImage]

theorem show_valid (s : State) (h : Valid s) : Valid (requestShow s) := by
  unfold requestShow
  split
  · exact h
  · split
    · simp [Valid]
    · simp_all [Valid]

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

theorem permission_valid (s : State) (h : Valid s) (allowed : Bool) :
    Valid (permissionResult s allowed) := by
  cases allowed
  · simp [permissionResult, Valid, stop]
  · constructor
    · exact h.1
    · intro hr
      exact ⟨(h.2 hr).1, (h.2 hr).2.1, rfl⟩

theorem refresh_valid (s : State) (h : Valid s) : Valid (refresh s) := by
  unfold refresh
  split
  · exact ⟨h.1, by simp⟩
  · exact h

theorem reboot_valid (s : State) : Valid (reboot s) := by simp [Valid, reboot, stop]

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

def execute (s : State) : List Event → State
  | [] => s
  | event :: rest => execute (step s event) rest

/-- Every finite event prefix preserves the display safety invariant. -/
theorem sequence_preserves_valid (s : State) (h : Valid s) (events : List Event) :
    Valid (execute s events) := by
  induction events generalizing s with
  | nil => exact h
  | cons event rest ih => exact ih (step s event) (step_preserves_valid s h event)

theorem reachable_valid (events : List Event) : Valid (execute {} events) :=
  sequence_preserves_valid {} initial_valid events

/-- INV-OVL-02: a stale preview result cannot modify any part of the state. -/
theorem stale_preview_ignored (s : State) (ticket : Nat) (r : Result)
    (h : s.previewTicket ≠ ticket) : previewResult s ticket r = s := by
  simp [previewResult, h]

theorem stale_render_ignored (s : State) (ticket : Nat) (r : Result)
    (h : s.renderTicket ≠ ticket) : renderResult s ticket r = s := by
  simp [renderResult, h]

theorem stop_cancels_request (s : State) : phase (stop s) = .stopped := by
  simp [stop, phase]

/-- A render completion for a stopped request must not reopen the overlay. -/
theorem stopped_render_ignored (s : State) (ticket : Nat) (r : Result) :
    renderResult (stop s) ticket r = stop s := by
  simp [renderResult, canRender, stop]

/-- A late permission grant cannot initiate a stopped overlay. -/
theorem stopped_permission_cannot_restart (s : State) :
    phase (permissionResult (stop s) true) = .stopped := by
  simp [permissionResult, stop, phase]

theorem permission_denial_stops (s : State) :
    phase (permissionResult s false) = .stopped := by
  simp [permissionResult, stop, phase]

theorem clear_stops_and_removes_image (s : State) :
    phase (clearImage s) = .stopped ∧ (clearImage s).image = .none := by
  simp [clearImage, stop, phase]

theorem preview_missing_clears (s : State) (hp : s.image = .pending) :
    previewResult s s.previewTicket .missing = clearImage s := by
  simp [previewResult, hp]

theorem render_missing_clears (s : State) (h : canRender s = true) :
    renderResult s s.renderTicket .missing = clearImage s := by
  simp [renderResult, h]

theorem render_memory_error_preserves_selection (s : State) (h : canRender s = true) :
    (renderResult s s.renderTicket .memoryError).image = s.image ∧
    phase (renderResult s s.renderTicket .memoryError) = .stopped := by
  simp [renderResult, h, stop, phase]

theorem no_auto_show_after_reboot (s : State) : phase (reboot s) = .stopped := by
  simp [reboot, stop, phase]

theorem no_selection_cannot_start (s : State) (h : s.image = .none) :
    requestShow s = s := by simp [requestShow, h]

theorem waiting_permission_cannot_render (s : State) (h : s.permission = false)
    (ticket : Nat) (r : Result) : renderResult s ticket r = s := by
  simp [renderResult, canRender, h]

theorem stopped_preview_cannot_restart (s : State) (ticket : Nat) :
    phase (previewResult (stop s) ticket .success) = .stopped := by
  unfold previewResult
  split <;> simp [stop, phase]

theorem new_selection_invalidates_preview (s : State) (r : Result) :
    previewResult (chooseImage s) s.previewTicket r = chooseImage s := by
  apply stale_preview_ignored
  simp [chooseImage]

theorem new_selection_invalidates_render (s : State) (r : Result) :
    renderResult (chooseImage s) s.renderTicket r = chooseImage s := by
  apply stale_render_ignored
  simp [chooseImage]

theorem preview_memory_error_preserves_selection (s : State) (h : s.image = .pending) :
    (previewResult s s.previewTicket .memoryError).image = .unready ∧
    phase (previewResult s s.previewTicket .memoryError) = .stopped := by
  simp [previewResult, h, stop, phase]

theorem unselected_toggle_disabled (s : State) (h : s.image = .none)
    (hs : s.requested = false) : toggle s = (false, false) := by
  simp [toggle, h, hs]

theorem requested_toggle_can_stop (s : State) (h : s.requested = true) :
    toggle s = (true, true) := by simp [toggle, h]

-- Concrete event sequence: grant may arrive after stop; it cannot open the overlay.
example : phase (execute {} [.choose, .show, .preview 1 .success, .stop,
  .permission true, .render 1 .success]) = .stopped := by decide

example : phase (execute {} [.choose, .show, .preview 1 .success,
  .permission true, .render 1 .success]) = .showing := by decide

example : phase (execute {} [.choose, .show, .preview 1 .success,
  .permission true, .refresh, .render 1 .success]) = .starting := by decide

end OverlayLifecycle

namespace OverlayInteraction

structure State where
  count : Nat := 1
  index : Nat := 0
  touchThrough : Bool := false
  controls : Bool := false
  deriving DecidableEq, Repr

def Valid (s : State) : Prop :=
  1 ≤ s.count ∧ s.count ≤ 16 ∧ s.index < s.count ∧
  (s.touchThrough = true → s.controls = false)

def resize (s : State) (n : Nat) : State :=
  { s with count := min 16 (max 1 n), index := 0 }

def tap (s : State) : State :=
  if s.touchThrough then s else { s with controls := true }

def hide (s : State) : State := { s with controls := false }

def touchMode (s : State) (enabled : Bool) : State :=
  { s with touchThrough := enabled, controls := false }

def next (s : State) : State :=
  if s.controls && !s.touchThrough then
    { s with index := min (s.count - 1) (s.index + 1) }
  else s

def previous (s : State) : State :=
  if s.controls && !s.touchThrough then { s with index := s.index - 1 } else s

inductive Event
  | resize (n : Nat) | tap | hide | touchMode (enabled : Bool) | next | previous
  deriving DecidableEq, Repr

def step (s : State) : Event → State
  | .resize n => resize s n
  | .tap => tap s
  | .hide => hide s
  | .touchMode enabled => touchMode s enabled
  | .next => next s
  | .previous => previous s

theorem initial_valid : Valid {} := by unfold Valid; decide

theorem resize_valid (s : State) (h : Valid s) (n : Nat) : Valid (resize s n) := by
  have hpos : 1 ≤ min 16 (max 1 n) := by omega
  have hmax : min 16 (max 1 n) ≤ 16 := by omega
  exact ⟨hpos, hmax, by change 0 < min 16 (max 1 n); omega, h.2.2.2⟩

theorem tap_valid (s : State) (h : Valid s) : Valid (tap s) := by
  unfold tap
  split
  · exact h
  · rename_i hc
    exact ⟨h.1, h.2.1, h.2.2.1, by simp_all⟩

theorem hide_valid (s : State) (h : Valid s) : Valid (hide s) :=
  ⟨h.1, h.2.1, h.2.2.1, by intro; rfl⟩

theorem touch_mode_valid (s : State) (h : Valid s) (enabled : Bool) :
    Valid (touchMode s enabled) := ⟨h.1, h.2.1, h.2.2.1, by intro; rfl⟩

theorem next_valid (s : State) (h : Valid s) : Valid (next s) := by
  unfold next
  split
  · have hp := h.1
    have hb : min (s.count - 1) (s.index + 1) < s.count := by omega
    exact ⟨h.1, h.2.1, hb, h.2.2.2⟩
  · exact h

theorem previous_valid (s : State) (h : Valid s) : Valid (previous s) := by
  unfold previous
  split
  · have hi := h.2.2.1
    have hb : s.index - 1 < s.count := by omega
    exact ⟨h.1, h.2.1, hb, h.2.2.2⟩
  · exact h

theorem step_preserves_valid (s : State) (h : Valid s) (event : Event) :
    Valid (step s event) := by
  cases event with
  | resize n => exact resize_valid s h n
  | tap => exact tap_valid s h
  | hide => exact hide_valid s h
  | touchMode e => exact touch_mode_valid s h e
  | next => exact next_valid s h
  | previous => exact previous_valid s h

def execute (s : State) : List Event → State
  | [] => s
  | event :: rest => execute (step s event) rest

/-- INV-OVL-03/04: every finite interaction sequence has an in-range page
and no visible controls while touch-through is active. -/
theorem sequence_preserves_valid (s : State) (h : Valid s) (events : List Event) :
    Valid (execute s events) := by
  induction events generalizing s with
  | nil => exact h
  | cons event rest ih => exact ih (step s event) (step_preserves_valid s h event)

theorem reachable_valid (events : List Event) : Valid (execute {} events) :=
  sequence_preserves_valid {} initial_valid events

theorem last_page_stays_last (s : State)
    (hi : s.index = s.count - 1) : (next s).index = s.index := by
  unfold next
  split
  · simp [hi]
  · rfl

theorem first_page_stays_first (s : State) (hi : s.index = 0) :
    (previous s).index = 0 := by
  unfold previous
  split <;> simp [hi]

theorem touch_through_disables_controls (s : State) :
    (touchMode s true).controls = false := rfl

theorem touch_through_ignores_tap (s : State) (h : s.touchThrough = true) :
    tap s = s := by simp [tap, h]

theorem touch_through_ignores_navigation (s : State) (h : s.touchThrough = true) :
    next s = s ∧ previous s = s := by simp [next, previous, h]

example : (execute {} [.resize 3, .tap, .next, .next, .next]).index = 2 := by decide
example : (execute {} [.resize 99, .tap, .next, .touchMode true, .tap, .next]).count = 16 := by decide
example : (execute {} [.resize 3, .tap, .next, .touchMode true, .tap, .next]).index = 1 := by decide
example : (execute {} [.tap, .hide]).controls = false := by decide

end OverlayInteraction
