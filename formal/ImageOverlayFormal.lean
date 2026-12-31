import Std

set_option warningAsError true

/-! # ImageOverlay: executable specification of persisted URI reference rules

This model abstracts Android URI grants as release requests. It does not model
the OS, disk failures beyond the supplied commit outcome, Kotlin execution,
bitmaps, or concurrent callbacks. Names/URIs are exact strings after validation.
-/
namespace ImageOverlay

-- Androidの文書URIを検証済みの文字列として扱う。OSの実際の権限ではない。
abbrev Uri := String
-- 検証済みマイセット名。文字列の完全一致で比較する。
abbrev Name := String

-- 現在の画像の識別子。URIが同じでもrevisionが違えば別の選択になる。
structure Selection where
  uri : Uri
  revision : Nat
  deriving DecidableEq, Repr

-- 保存セットの名前とURIだけを抽出した参照情報。編集設定や時刻はモデル外。
structure SavedRef where
  name : Name
  uri : Uri
  deriving DecidableEq, Repr

-- 現在の選択、単調増加の選択世代、保存済みセットの一覧を保持する。
structure State where
  active : Option Selection
  revision : Nat
  saved : List SavedRef
  deriving DecidableEq, Repr

-- 操作の結果。新状態と、OSへ解放を要求するURI（なければnone）を分離する。
structure Transition where
  state : State
  release : Option Uri
  deriving DecidableEq, Repr

/-- The application needs a grant if the current selection or any named set refers to it. -/
-- 現在の選択または保存セットのどれかがURIを参照していればtrue。
def referenced (s : State) (uri : Uri) : Bool :=
  (s.active.map Selection.uri == some uri) ||
  (s.saved.map SavedRef.uri).contains uri

/-- Request permission release only after checking the post-operation state. -/
-- 操作後の状態を調べ、参照が残っていればnone、なければ対象URIを返す。
def releaseUnused (s : State) (uri : Uri) : Option Uri :=
  if referenced s uri then none else some uri

-- 中断・失敗時の共通結果。状態を変更せず、権限解放も要求しない。
def unchanged (s : State) : Transition := ⟨s, none⟩

-- 新状態を確定してから旧URIの解放可否を判断する。旧URIがなければ何もしない。
def finish (next : State) (previous : Option Uri) : Transition :=
  ⟨next, previous.bind (releaseUnused next)⟩

/-- Snapshot replacement increments identity even when the URI has not changed. -/
-- 選択を更新し世代を1増やす。旧URIの解放は新状態の参照有無で判断する。
def select (s : State) (uri : Uri) : Transition :=
  finish { s with active := some ⟨uri, s.revision + 1⟩, revision := s.revision + 1 }
    (s.active.map Selection.uri)

/-- Ignore absent or stale decode callbacks, even for the same underlying image. -/
-- 非同期処理が覚えていた選択と現在の選択が一致する場合だけ解除する。
def clear (s : State) (expected : Option Selection) : Transition :=
  match expected with
  | none => unchanged s
  | some old =>
    if s.active == some old then finish { s with active := none } (some old.uri)
    else unchanged s

-- 名前が一致する最初の保存セットを探す。見つからなければnone。
def lookup (s : State) (name : Name) : Option SavedRef :=
  s.saved.find? (fun r => r.name == name)

/-- A successful save replaces the named record. Validation/consent is an input. -/
-- 許可・保存成功・現在の選択ありのときだけ同名レコードを更新する。
def save (s : State) (name : Name) (allowed committed : Bool) : Transition :=
  if allowed && committed then
    match s.active with
    | none => unchanged s
    | some current =>
      finish { s with saved := s.saved.filter (fun r => r.name != name) ++ [⟨name, current.uri⟩] }
        ((lookup s name).map SavedRef.uri)
  else unchanged s

/-- Do not release a grant when deletion cannot be committed or the name is absent. -/
-- 保存成功かつ対象が存在するときだけレコードを削除し、旧URIの解放を検討する。
def delete (s : State) (name : Name) (committed : Bool) : Transition :=
  if committed then
    match lookup s name with
    | none => unchanged s
    | some old =>
      finish { s with saved := s.saved.filter (fun r => r.name != name) } (some old.uri)
  else unchanged s

/-- Renaming is URI-neutral; name validation and collision checks precede the commit. -/
-- 許可・保存成功時に名前だけ変更する。URI解放要求は一切発生しない。
def rename (s : State) (oldName newName : Name) (allowed committed : Bool) : Transition :=
  if allowed && committed then
    unchanged { s with saved := s.saved.map (fun r =>
      if r.name == oldName then { r with name := newName } else r) }
  else unchanged s

/-- A saved image is decoded and revalidated before replacing the current selection. -/
-- 読み込み可能かつ要求が最新の場合だけ該当セットのURIを再選択する。
def restore (s : State) (name : Name) (readable current : Bool) : Transition :=
  if readable && current then
    match lookup s name with
    | none => unchanged s
    | some record => select s record.uri
  else unchanged s

/-- INV-URI-01: No release request may target a URI referenced in the resulting state. -/
-- 不変条件 INV-URI-01。解放要求したURIは結果状態のどこからも参照されない。
def Safe (t : Transition) : Prop :=
  ∀ uri, t.release = some uri → referenced t.state uri = false

-- 解放要求がsome vなら、そのvには参照がない。
-- 参照あり／なしの2通りに分け、参照ありの場合は解放要求自体が矛盾する。
theorem releaseUnused_safe (s : State) (u v : Uri)
    (h : releaseUnused s u = some v) : referenced s v = false := by
  cases hr : referenced s u with
  | false =>
    simp [releaseUnused, hr] at h
    subst v
    exact hr
  | true => simp [releaseUnused, hr] at h

-- 参照ありという前提から、解放結果はnoneと示す。
theorem releaseUnused_keeps_referenced (s : State) (u : Uri)
    (h : referenced s u = true) : releaseUnused s u = none := by
  simp [releaseUnused, h]

-- 参照なしという前提から、対象URIそのものの解放を示す。
theorem releaseUnused_releases_unreferenced (s : State) (u : Uri)
    (h : referenced s u = false) : releaseUnused s u = some u := by
  simp [releaseUnused, h]

-- 状態不変の操作は解放要求がnoneなので、危険な解放要求は存在し得ない。
theorem unchanged_safe (s : State) : Safe (unchanged s) := by
  intro uri h
  simp [unchanged] at h

-- 旧URIなしなら解放なし。旧URIありならreleaseUnused_safeを使って安全性を示す。
theorem finish_safe (s : State) (previous : Option Uri) : Safe (finish s previous) := by
  intro uri h
  cases previous with
  | none => simp [finish] at h
  | some old =>
    exact releaseUnused_safe s old uri (by simpa [finish] using h)

-- 選択変更はfinishを通るため、その安全性をそのまま利用できる。
theorem select_safe (s : State) (uri : Uri) : Safe (select s uri) := by
  exact finish_safe _ _

-- 対象なし・一致・不一致に分け、それぞれunchangedまたはfinishの安全性を使う。
theorem clear_safe (s : State) (expected : Option Selection) : Safe (clear s expected) := by
  cases expected with
  | none => exact unchanged_safe s
  | some old =>
    simp only [clear]
    split
    · exact finish_safe _ _
    · exact unchanged_safe _

-- 検証・保存の成否と選択の有無を場合分けし、全分岐で解放条件を守る。
theorem save_safe (s : State) (name : Name) (allowed committed : Bool) :
    Safe (save s name allowed committed) := by
  unfold save
  split
  · split
    · exact unchanged_safe _
    · exact finish_safe _ _
  · exact unchanged_safe _

-- 保存の成否と削除対象の有無を場合分けし、全分岐で解放条件を守る。
theorem delete_safe (s : State) (name : Name) (committed : Bool) :
    Safe (delete s name committed) := by
  unfold delete
  split
  · split
    · exact unchanged_safe _
    · exact finish_safe _ _
  · exact unchanged_safe _

-- 成功でも失敗でも解放要求はnoneなので安全。
theorem rename_safe (s : State) (oldName newName : Name) (allowed committed : Bool) :
    Safe (rename s oldName newName allowed committed) := by
  unfold rename
  split <;> exact unchanged_safe _

-- 復元可否と対象の有無で場合分けし、選択変更の安全性を再利用する。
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
-- モデルが受け付ける操作の列挙。I/Oの成否や最新性は外部から与える。
inductive Operation where
  | select (uri : Uri)
  | clear (expected : Option Selection)
  | save (name : Name) (allowed committed : Bool)
  | delete (name : Name) (committed : Bool)
  | rename (oldName newName : Name) (allowed committed : Bool)
  | restore (name : Name) (readable current : Bool)

-- 操作の種類に応じて対応する状態遷移関数を呼ぶ。
def step (s : State) : Operation → Transition
  | .select uri => select s uri
  | .clear expected => clear s expected
  | .save name allowed committed => save s name allowed committed
  | .delete name committed => delete s name committed
  | .rename oldName newName allowed committed => rename s oldName newName allowed committed
  | .restore name readable current => restore s name readable current

-- 任意の1操作がSafeを満たすことを、操作ごとの証明で網羅する。
theorem step_safe (s : State) (op : Operation) : Safe (step s op) := by
  cases op with
  | select uri => exact select_safe s uri
  | clear expected => exact clear_safe s expected
  | save name a c => exact save_safe s name a c
  | delete name c => exact delete_safe s name c
  | rename a b ok c => exact rename_safe s a b ok c
  | restore name r c => exact restore_safe s name r c

-- 操作列を順番に適用し、各操作の結果を記録する。空の列なら空の結果。
def execute (s : State) : List Operation → List Transition
  | [] => []
  | op :: rest => let t := step s op; t :: execute t.state rest

-- 任意の長さの操作列について全結果がSafeであることを証明する。
-- 空列は自明。先頭操作はstep_safe、残りは帰納法の仮定で保証する。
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
-- 現在の選択が古い選択と不一致なら、解除処理をしても状態は変わらない。
theorem stale_clear_unchanged (s : State) (old : Selection)
    (h : s.active ≠ some old) : clear s (some old) = unchanged s := by
  simp [clear, h]

/-- Every new selection gets the next revision, including reselecting the same URI. -/
-- 新規選択は必ず世代を1増やす。同じURIの再選択でも古い結果を区別できる。
theorem select_increments_revision (s : State) (uri : Uri) :
    (select s uri).state.active = some ⟨uri, s.revision + 1⟩ := by
  rfl

/-- INV-SET-01: unsuccessful persistence produces no logical update or release. -/
-- 保存が失敗すれば選択・セット・解放要求のすべてが変更されない。
theorem failed_save_unchanged (s : State) (name : Name) (allowed : Bool) :
    save s name allowed false = unchanged s := by
  simp [save]

-- 削除の永続化が失敗すれば状態を変更せず、権限も解放しない。
theorem failed_delete_unchanged (s : State) (name : Name) :
    delete s name false = unchanged s := by
  simp [delete]

-- 名前変更の永続化が失敗すれば旧状態のままにする。
theorem failed_rename_unchanged (s : State) (oldName newName : Name) (allowed : Bool) :
    rename s oldName newName allowed false = unchanged s := by
  simp [rename]

/-- INV-SET-02: unreadable or stale restore attempts preserve the previous selection. -/
-- 画像を読み込めないセットの復元は、現在の選択を含め状態不変。
theorem unreadable_restore_unchanged (s : State) (name : Name) (current : Bool) :
    restore s name false current = unchanged s := by
  simp [restore]

-- 古い復元処理の完了結果は現在の選択を上書きしない。
theorem stale_restore_unchanged (s : State) (name : Name) (readable : Bool) :
    restore s name readable false = unchanged s := by
  simp [restore]

/-- INV-SET-03: renaming changes no source URI, even if names differ. -/
-- 名前変更前後のURIの並びは完全に一致する。
-- リストの帰納法で、各レコードの名前が変わる場合も変わらない場合もURIは同じと示す。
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
-- 具体例用の初期状態。AとBが同じreceipt URIを共有し、現在の選択はない。
private def shared : State :=
  ⟨none, 1, [⟨"A", "receipt"⟩, ⟨"B", "receipt"⟩]⟩

-- 具体例: Aを削除してもBが参照中なので解放しない。
example : (delete shared "A" true).release = none := by decide
-- 具体例: Aに続いて最後のBを削除するとreceiptの解放を要求する。
example : (delete (delete shared "A" true).state "B" true).release = some "receipt" := by decide
-- 具体例: Aを別URIで上書きしてもBがreceiptを参照するので解放しない。
example : (save { shared with active := some ⟨"new", 2⟩ } "A" true true).release = none := by decide
-- 具体例: 同じURIの再選択後、古い世代の解除通知を無視する。
example : (clear (select shared "receipt").state (some ⟨"receipt", 1⟩)).release = none := by decide

end ImageOverlay
