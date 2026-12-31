import Std

set_option warningAsError true

/-! # ImageOverlay: executable specification of persisted URI reference rules

This model abstracts Android URI grants as release requests. It does not model
the OS, disk failures beyond the supplied commit outcome, Kotlin execution,
bitmaps, or concurrent callbacks. Names/URIs are exact strings after validation.
-/
namespace ImageOverlay

abbrev Uri := String
abbrev Name := String

structure Selection where
  uri : Uri
  revision : Nat
  deriving DecidableEq, Repr

structure SavedRef where
  name : Name
  uri : Uri
  deriving DecidableEq, Repr

structure State where
  active : Option Selection
  revision : Nat
  saved : List SavedRef
  deriving DecidableEq, Repr

structure Transition where
  state : State
  release : Option Uri
  deriving DecidableEq, Repr

/-- The application needs a grant if the current selection or any named set refers to it. -/
def referenced (s : State) (uri : Uri) : Bool :=
  (s.active.map Selection.uri == some uri) ||
  (s.saved.map SavedRef.uri).contains uri

/-- Request permission release only after checking the post-operation state. -/
def releaseUnused (s : State) (uri : Uri) : Option Uri :=
  if referenced s uri then none else some uri

def unchanged (s : State) : Transition := ⟨s, none⟩

def finish (next : State) (previous : Option Uri) : Transition :=
  ⟨next, previous.bind (releaseUnused next)⟩

/-- Snapshot replacement increments identity even when the URI has not changed. -/
def select (s : State) (uri : Uri) : Transition :=
  finish { s with active := some ⟨uri, s.revision + 1⟩, revision := s.revision + 1 }
    (s.active.map Selection.uri)

/-- Ignore absent or stale decode callbacks, even for the same underlying image. -/
def clear (s : State) (expected : Option Selection) : Transition :=
  match expected with
  | none => unchanged s
  | some old =>
    if s.active == some old then finish { s with active := none } (some old.uri)
    else unchanged s

def lookup (s : State) (name : Name) : Option SavedRef :=
  s.saved.find? (fun r => r.name == name)

/-- A successful save replaces the named record. Validation/consent is an input. -/
def save (s : State) (name : Name) (allowed committed : Bool) : Transition :=
  if allowed && committed then
    match s.active with
    | none => unchanged s
    | some current =>
      finish { s with saved := s.saved.filter (fun r => r.name != name) ++ [⟨name, current.uri⟩] }
        ((lookup s name).map SavedRef.uri)
  else unchanged s

/-- Do not release a grant when deletion cannot be committed or the name is absent. -/
def delete (s : State) (name : Name) (committed : Bool) : Transition :=
  if committed then
    match lookup s name with
    | none => unchanged s
    | some old =>
      finish { s with saved := s.saved.filter (fun r => r.name != name) } (some old.uri)
  else unchanged s

/-- Renaming is URI-neutral; name validation and collision checks precede the commit. -/
def rename (s : State) (oldName newName : Name) (allowed committed : Bool) : Transition :=
  if allowed && committed then
    unchanged { s with saved := s.saved.map (fun r =>
      if r.name == oldName then { r with name := newName } else r) }
  else unchanged s

/-- A saved image is decoded and revalidated before replacing the current selection. -/
def restore (s : State) (name : Name) (readable current : Bool) : Transition :=
  if readable && current then
    match lookup s name with
    | none => unchanged s
    | some record => select s record.uri
  else unchanged s

/-- INV-URI-01: No release request may target a URI referenced in the resulting state. -/
def Safe (t : Transition) : Prop :=
  ∀ uri, t.release = some uri → referenced t.state uri = false

theorem releaseUnused_safe (s : State) (u v : Uri)
    (h : releaseUnused s u = some v) : referenced s v = false := by
  cases hr : referenced s u with
  | false =>
    simp [releaseUnused, hr] at h
    subst v
    exact hr
  | true => simp [releaseUnused, hr] at h

theorem releaseUnused_keeps_referenced (s : State) (u : Uri)
    (h : referenced s u = true) : releaseUnused s u = none := by
  simp [releaseUnused, h]

theorem releaseUnused_releases_unreferenced (s : State) (u : Uri)
    (h : referenced s u = false) : releaseUnused s u = some u := by
  simp [releaseUnused, h]

theorem unchanged_safe (s : State) : Safe (unchanged s) := by
  intro uri h
  simp [unchanged] at h

theorem finish_safe (s : State) (previous : Option Uri) : Safe (finish s previous) := by
  intro uri h
  cases previous with
  | none => simp [finish] at h
  | some old =>
    exact releaseUnused_safe s old uri (by simpa [finish] using h)

theorem select_safe (s : State) (uri : Uri) : Safe (select s uri) := by
  exact finish_safe _ _

theorem clear_safe (s : State) (expected : Option Selection) : Safe (clear s expected) := by
  cases expected with
  | none => exact unchanged_safe s
  | some old =>
    simp only [clear]
    split
    · exact finish_safe _ _
    · exact unchanged_safe _

theorem save_safe (s : State) (name : Name) (allowed committed : Bool) :
    Safe (save s name allowed committed) := by
  unfold save
  split
  · split
    · exact unchanged_safe _
    · exact finish_safe _ _
  · exact unchanged_safe _

theorem delete_safe (s : State) (name : Name) (committed : Bool) :
    Safe (delete s name committed) := by
  unfold delete
  split
  · split
    · exact unchanged_safe _
    · exact finish_safe _ _
  · exact unchanged_safe _

theorem rename_safe (s : State) (oldName newName : Name) (allowed committed : Bool) :
    Safe (rename s oldName newName allowed committed) := by
  unfold rename
  split <;> exact unchanged_safe _

theorem restore_safe (s : State) (name : Name) (readable current : Bool) :
    Safe (restore s name readable current) := by
  unfold restore
  split
  · split
    · exact unchanged_safe _
    · exact select_safe _ _
  · exact unchanged_safe _

/-- Any finite sequence of model transitions is pointwise safe if every step is safe.
The concrete operation theorems above prove this premise individually. -/
inductive Operation where
  | select (uri : Uri)
  | clear (expected : Option Selection)
  | save (name : Name) (allowed committed : Bool)
  | delete (name : Name) (committed : Bool)
  | rename (oldName newName : Name) (allowed committed : Bool)
  | restore (name : Name) (readable current : Bool)

def step (s : State) : Operation → Transition
  | .select uri => select s uri
  | .clear expected => clear s expected
  | .save name allowed committed => save s name allowed committed
  | .delete name committed => delete s name committed
  | .rename oldName newName allowed committed => rename s oldName newName allowed committed
  | .restore name readable current => restore s name readable current

theorem step_safe (s : State) (op : Operation) : Safe (step s op) := by
  cases op with
  | select uri => exact select_safe s uri
  | clear expected => exact clear_safe s expected
  | save name a c => exact save_safe s name a c
  | delete name c => exact delete_safe s name c
  | rename a b ok c => exact rename_safe s a b ok c
  | restore name r c => exact restore_safe s name r c

def execute (s : State) : List Operation → List Transition
  | [] => []
  | op :: rest => let t := step s op; t :: execute t.state rest

theorem sequence_safe (s : State) (ops : List Operation) :
    ∀ t ∈ execute s ops, Safe t := by
  induction ops generalizing s with
  | nil => simp [execute]
  | cons op rest ih =>
    intro t h
    simp only [execute, List.mem_cons] at h
    rcases h with h | h
    · subst t
      exact step_safe s op
    · exact ih (step s op).state t h

/-- INV-STATE-01: a mismatched callback cannot clear a different selection. -/
theorem stale_clear_unchanged (s : State) (old : Selection)
    (h : s.active ≠ some old) : clear s (some old) = unchanged s := by
  simp [clear, h]

/-- Every new selection gets the next revision, including reselecting the same URI. -/
theorem select_increments_revision (s : State) (uri : Uri) :
    (select s uri).state.active = some ⟨uri, s.revision + 1⟩ := by
  rfl

/-- INV-SET-01: unsuccessful persistence produces no logical update or release. -/
theorem failed_save_unchanged (s : State) (name : Name) (allowed : Bool) :
    save s name allowed false = unchanged s := by
  simp [save]

theorem failed_delete_unchanged (s : State) (name : Name) :
    delete s name false = unchanged s := by
  simp [delete]

theorem failed_rename_unchanged (s : State) (oldName newName : Name) (allowed : Bool) :
    rename s oldName newName allowed false = unchanged s := by
  simp [rename]

/-- INV-SET-02: unreadable or stale restore attempts preserve the previous selection. -/
theorem unreadable_restore_unchanged (s : State) (name : Name) (current : Bool) :
    restore s name false current = unchanged s := by
  simp [restore]

theorem stale_restore_unchanged (s : State) (name : Name) (readable : Bool) :
    restore s name readable false = unchanged s := by
  simp [restore]

/-- INV-SET-03: renaming changes no source URI, even if names differ. -/
theorem rename_preserves_uris (s : State) (oldName newName : Name) (allowed committed : Bool) :
    (rename s oldName newName allowed committed).state.saved.map SavedRef.uri =
      s.saved.map SavedRef.uri := by
  unfold rename
  split
  · simp only [unchanged]
    induction s.saved with
    | nil => rfl
    | cons r rest ih =>
      simp only [List.map_cons]
      split <;> simp_all
  · rfl

-- Concrete regression witnesses also exercise the executable specification.
private def shared : State :=
  ⟨none, 1, [⟨"A", "receipt"⟩, ⟨"B", "receipt"⟩]⟩

example : (delete shared "A" true).release = none := by decide
example : (delete (delete shared "A" true).state "B" true).release = some "receipt" := by decide
example : (save { shared with active := some ⟨"new", 2⟩ } "A" true true).release = none := by decide
example : (clear (select shared "receipt").state (some ⟨"receipt", 1⟩)).release = none := by decide

end ImageOverlay
