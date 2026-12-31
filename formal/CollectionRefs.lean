import Std

set_option warningAsError true

/-! # Multiple-image URI references
画像の順序や重複に関わらず、実際の権限解放は確定後の参照集合に対して行う。
このモデルはKotlinの永続化・Androidの権限APIそのものを証明するものではない。
-/
namespace CollectionRefs

-- 現在編集中の全URIと、保存セットごとの全URI。
structure State where
  active : List String
  saved : List (List String)

-- 保存対象を平坦化して、現在の選択と合わせて参照を判定する。
def referenced (s : State) (uri : String) : Bool :=
  s.active.contains uri || s.saved.any (fun set => set.contains uri)

-- commit失敗時は権限解放要求を発行しない。
def releaseOnCommit (next : State) (uri : String) (committed : Bool) : Option String :=
  if committed && !(referenced next uri) then some uri else none

-- 現在または保存セットが参照するURIは決して解放しない。
theorem keepsReferenced (next : State) (uri : String) (committed : Bool)
    (h : referenced next uri = true) : releaseOnCommit next uri committed = none := by
  simp [releaseOnCommit, h]

-- ディスク確定に失敗したときも解放しない。
theorem failedCommit (next : State) (uri : String) :
    releaseOnCommit next uri false = none := by
  simp [releaseOnCommit]

-- 参照が残らず、確定に成功していれば対象そのものを解放できる。
theorem lastReference (next : State) (uri : String)
    (h : referenced next uri = false) :
    releaseOnCommit next uri true = some uri := by
  simp [releaseOnCommit, h]

end CollectionRefs
