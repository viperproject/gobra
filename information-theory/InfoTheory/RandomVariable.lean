module

public import InfoTheory.Entropy
public import Mathlib.Algebra.BigOperators.Field
public import Mathlib.Analysis.SpecialFunctions.BinaryEntropy

/-!
# Joint, conditional and mutual information of random variables

Random variables are functions `X : Ω → α` on a finite sample space `Ω` carrying a distribution
`p : Ω → ℝ`. We prove the chain rules, "conditioning reduces entropy", nonnegativity of
(conditional) mutual information with its equality cases, the data processing inequality and
Fano's inequality.
-/

@[expose] public section

open Finset Real

namespace InfoTheory

variable {Ω α β γ : Type*} [Fintype Ω] [Fintype α] [Fintype β] [Fintype γ]
  [DecidableEq α] [DecidableEq β] [DecidableEq γ]

/-- The law (push-forward distribution) of the random variable `X`. -/
def law (p : Ω → ℝ) (X : Ω → α) : α → ℝ := fun a => ∑ ω with X ω = a, p ω

/-- Entropy `H(X)` of a random variable. -/
noncomputable def H (p : Ω → ℝ) (X : Ω → α) : ℝ := entropy (law p X)

/-- Conditional entropy `H(X | Y) = ∑ y, P(Y = y) H(X | Y = y)`. -/
noncomputable def condH (p : Ω → ℝ) (X : Ω → α) (Y : Ω → β) : ℝ :=
  ∑ y, law p Y y * entropy fun x => law p (fun ω => (X ω, Y ω)) (x, y) / law p Y y

/-- Mutual information `I(X ; Y) = D(P_XY ‖ P_X × P_Y)`. -/
noncomputable def mutInfo (p : Ω → ℝ) (X : Ω → α) (Y : Ω → β) : ℝ :=
  relEntropy (law p fun ω => (X ω, Y ω)) fun z => law p X z.1 * law p Y z.2

/-- Conditional mutual information `I(X ; Y | Z) = H(X | Z) - H(X | Y, Z)`. -/
noncomputable def condMutInfo (p : Ω → ℝ) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) : ℝ :=
  condH p X Z - condH p X fun ω => (Y ω, Z ω)

/-- `X` and `Y` are independent. -/
def Indep (p : Ω → ℝ) (X : Ω → α) (Y : Ω → β) : Prop :=
  ∀ x y, law p (fun ω => (X ω, Y ω)) (x, y) = law p X x * law p Y y

/-- `X` and `Y` are conditionally independent given `Z`; equivalently, `X → Z → Y` is a Markov
chain. The definition is stated without division. -/
def CondIndep (p : Ω → ℝ) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) : Prop :=
  ∀ x y z, law p (fun ω => (X ω, Y ω, Z ω)) (x, y, z) * law p Z z =
    law p (fun ω => (X ω, Z ω)) (x, z) * law p (fun ω => (Y ω, Z ω)) (y, z)

variable {p : Ω → ℝ} {X : Ω → α} {Y : Ω → β} {Z : Ω → γ}

/-! ### Laws -/

lemma sum_law_mul (p : Ω → ℝ) (X : Ω → α) (f : α → ℝ) :
    ∑ a, law p X a * f a = ∑ ω, p ω * f (X ω) := by
  rw [← sum_fiberwise univ X]
  refine sum_congr rfl fun a _ => ?_
  rw [law, sum_mul]
  exact sum_congr rfl fun ω hω => by rw [(mem_filter.1 hω).2]

lemma isPMF_law (hp : IsPMF p) (X : Ω → α) : IsPMF (law p X) := by
  refine ⟨fun a => sum_nonneg fun ω _ => hp.1 ω, ?_⟩
  simpa [hp.2] using sum_law_mul p X fun _ => 1

omit [Fintype α] in
lemma law_apply_ne_zero (hp : IsPMF p) (X : Ω → α) {ω : Ω} (hω : p ω ≠ 0) :
    law p X (X ω) ≠ 0 := by
  have h : p ω ≤ law p X (X ω) :=
    single_le_sum (f := p) (fun i _ => hp.1 i) (mem_filter.2 ⟨mem_univ ω, rfl⟩)
  exact (((hp.1 ω).lt_of_ne hω.symm).trans_le h).ne'

omit [Fintype α] [Fintype β] in
/-- An event is at most as likely as any coarser event. -/
lemma law_le_law (hp : IsPMF p) {X : Ω → α} {Y : Ω → β} {a : α} {b : β}
    (h : ∀ ω, X ω = a → Y ω = b) : law p X a ≤ law p Y b := by
  refine sum_le_sum_of_subset_of_nonneg (fun ω hω => ?_) fun ω _ _ => hp.1 ω
  simp only [mem_filter, mem_univ, true_and] at hω ⊢
  exact h ω hω

omit [Fintype β] in
lemma law_eq_zero_of_law_eq_zero (hp : IsPMF p) {X : Ω → α} {Y : Ω → β} {a : α} {b : β}
    (h : ∀ ω, X ω = a → Y ω = b) (h0 : law p Y b = 0) : law p X a = 0 :=
  le_antisymm (h0 ▸ law_le_law hp h) ((isPMF_law hp X).1 a)

omit [Fintype β] in
lemma sum_law_pair_left (p : Ω → ℝ) (X : Ω → α) (Y : Ω → β) (y : β) :
    ∑ x, law p (fun ω => (X ω, Y ω)) (x, y) = law p Y y := by
  simp only [law, sum_filter, Prod.mk.injEq]
  rw [sum_comm]
  refine sum_congr rfl fun ω _ => ?_
  simp [ite_and]

/-! ### Entropy as an expectation -/

lemma H_eq_sum (p : Ω → ℝ) (X : Ω → α) : H p X = ∑ ω, p ω * -log (law p X (X ω)) := by
  rw [H, entropy_eq_expect, expect, sum_law_mul p X fun a => -log (law p X a)]

lemma relEntropy_law (p : Ω → ℝ) (X : Ω → α) (q : α → ℝ) :
    relEntropy (law p X) q = ∑ ω, p ω * log (law p X (X ω) / q (X ω)) :=
  sum_law_mul p X fun a => log (law p X a / q a)

lemma H_nonneg (hp : IsPMF p) (X : Ω → α) : 0 ≤ H p X := entropy_nonneg (isPMF_law hp X)

lemma H_le_log_card (hp : IsPMF p) (X : Ω → α) : H p X ≤ log (Fintype.card α) :=
  entropy_le_log_card (isPMF_law hp X)

/-- Relabelling the values of a random variable injectively does not change its entropy. -/
lemma H_comp_of_injective (p : Ω → ℝ) (X : Ω → α) {f : α → β} (hf : Function.Injective f) :
    H p (fun ω => f (X ω)) = H p X := by
  simp only [H_eq_sum, law, hf.eq_iff]

lemma H_pair_comm (p : Ω → ℝ) (X : Ω → α) (Y : Ω → β) :
    H p (fun ω => (X ω, Y ω)) = H p fun ω => (Y ω, X ω) :=
  (H_comp_of_injective p (fun ω => (X ω, Y ω)) Prod.swap_injective).symm

lemma condH_nonneg (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) : 0 ≤ condH p X Y := by
  refine sum_nonneg fun y _ => mul_nonneg ((isPMF_law hp Y).1 y) ?_
  refine sum_nonneg fun x _ => negMulLog_nonneg
    (div_nonneg ((isPMF_law hp _).1 _) ((isPMF_law hp Y).1 y)) ?_
  exact div_le_one_of_le₀ (law_le_law hp fun ω h => (Prod.mk.inj h).2) ((isPMF_law hp Y).1 y)

/-- **Chain rule**: `H(X, Y) = H(Y) + H(X | Y)`. -/
theorem chain_rule (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    H p (fun ω => (X ω, Y ω)) = H p Y + condH p X Y := by
  rw [H, H, entropy, Fintype.sum_prod_type_right, entropy, condH, ← sum_add_distrib]
  refine sum_congr rfl fun y _ => ?_
  by_cases hy : law p Y y = 0
  · have : ∀ x, law p (fun ω => (X ω, Y ω)) (x, y) = 0 := fun x =>
      law_eq_zero_of_law_eq_zero hp (fun ω h => (Prod.mk.inj h).2) hy
    simp [hy, this]
  · have h1 : ∀ x, law p Y y * negMulLog (law p (fun ω => (X ω, Y ω)) (x, y) / law p Y y) =
        negMulLog (law p (fun ω => (X ω, Y ω)) (x, y)) +
          law p (fun ω => (X ω, Y ω)) (x, y) * log (law p Y y) := by
      intro x
      by_cases hx : law p (fun ω => (X ω, Y ω)) (x, y) = 0
      · simp [hx]
      · rw [negMulLog, negMulLog, log_div hx hy]
        field_simp
        ring
    rw [entropy, mul_sum, sum_congr rfl fun x _ => h1 x, sum_add_distrib, ← sum_mul,
      sum_law_pair_left, negMulLog]
    ring

lemma condH_eq (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    condH p X Y = H p (fun ω => (X ω, Y ω)) - H p Y := by
  linarith [chain_rule hp X Y]

/-- Applying a function cannot increase entropy. -/
theorem H_comp_le (hp : IsPMF p) (X : Ω → α) (f : α → β) : H p (fun ω => f (X ω)) ≤ H p X := by
  have h1 : H p (fun ω => (X ω, f (X ω))) = H p X :=
    H_comp_of_injective p X (f := fun a => (a, f a)) fun a b h => (Prod.mk.inj h).1
  linarith [chain_rule hp X fun ω => f (X ω), condH_nonneg hp X fun ω => f (X ω)]

/-! ### Mutual information -/

/-- `I(X ; Y) = H(X) + H(Y) - H(X, Y)`. -/
theorem mutInfo_eq (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    mutInfo p X Y = H p X + H p Y - H p fun ω => (X ω, Y ω) := by
  rw [mutInfo, relEntropy_law, H_eq_sum, H_eq_sum, H_eq_sum, ← sum_add_distrib, ← sum_sub_distrib]
  refine sum_congr rfl fun ω _ => ?_
  by_cases hω : p ω = 0
  · simp [hω]
  · have hX := law_apply_ne_zero hp X hω
    have hY := law_apply_ne_zero hp Y hω
    have hXY := law_apply_ne_zero hp (fun ω => (X ω, Y ω)) hω
    dsimp only at hXY ⊢
    rw [log_div hXY (mul_ne_zero hX hY), log_mul hX hY]
    ring

/-- `I(X ; Y) = H(X) - H(X | Y)`. -/
theorem mutInfo_eq_H_sub_condH (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    mutInfo p X Y = H p X - condH p X Y := by
  rw [mutInfo_eq hp, condH_eq hp]; ring

theorem mutInfo_comm (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    mutInfo p X Y = mutInfo p Y X := by
  rw [mutInfo_eq hp, mutInfo_eq hp, H_pair_comm p X Y]; ring

/-- The mutual information of a variable with itself is its entropy. -/
theorem mutInfo_self (hp : IsPMF p) (X : Ω → α) : mutInfo p X X = H p X := by
  have h1 : H p (fun ω => (X ω, X ω)) = H p X :=
    H_comp_of_injective p X (f := fun a => (a, a)) fun a b h => (Prod.mk.inj h).1
  rw [mutInfo_eq hp, h1]; ring

lemma isPMF_law_mul_law (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    IsPMF fun z : α × β => law p X z.1 * law p Y z.2 := by
  refine ⟨fun z => mul_nonneg ((isPMF_law hp X).1 _) ((isPMF_law hp Y).1 _), ?_⟩
  rw [Fintype.sum_prod_type, ← sum_mul_sum, (isPMF_law hp X).2, (isPMF_law hp Y).2, one_mul]

lemma absCont_law_pair (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    AbsCont (law p fun ω => (X ω, Y ω)) fun z => law p X z.1 * law p Y z.2 := by
  rintro ⟨x, y⟩ h
  rcases mul_eq_zero.1 h with h | h
  · exact law_eq_zero_of_law_eq_zero hp (fun ω h => (Prod.mk.inj h).1) h
  · exact law_eq_zero_of_law_eq_zero hp (fun ω h => (Prod.mk.inj h).2) h

theorem mutInfo_nonneg (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) : 0 ≤ mutInfo p X Y :=
  relEntropy_nonneg (isPMF_law hp _) (isPMF_law_mul_law hp X Y) (absCont_law_pair hp X Y)

/-- Mutual information vanishes exactly for independent variables. -/
theorem mutInfo_eq_zero_iff (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    mutInfo p X Y = 0 ↔ Indep p X Y := by
  rw [mutInfo, relEntropy_eq_zero_iff (isPMF_law hp _) (isPMF_law_mul_law hp X Y)
    (absCont_law_pair hp X Y), funext_iff, Prod.forall]
  rfl

/-- **Conditioning reduces entropy.** -/
theorem condH_le (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) : condH p X Y ≤ H p X := by
  linarith [mutInfo_nonneg hp X Y, mutInfo_eq_H_sub_condH hp X Y]

/-- **Subadditivity** of entropy. -/
theorem H_pair_le (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    H p (fun ω => (X ω, Y ω)) ≤ H p X + H p Y := by
  linarith [mutInfo_nonneg hp X Y, mutInfo_eq hp X Y]

/-- Entropy is additive exactly for independent variables. -/
theorem H_pair_eq_iff (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) :
    H p (fun ω => (X ω, Y ω)) = H p X + H p Y ↔ Indep p X Y := by
  rw [← mutInfo_eq_zero_iff hp, mutInfo_eq hp]
  constructor <;> intro h <;> linarith

theorem mutInfo_le_H (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) : mutInfo p X Y ≤ H p X := by
  linarith [condH_nonneg hp X Y, mutInfo_eq_H_sub_condH hp X Y]

/-! ### Conditional mutual information -/

lemma condMutInfo_eq (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) :
    condMutInfo p X Y Z = H p (fun ω => (X ω, Z ω)) + H p (fun ω => (Y ω, Z ω))
      - H p (fun ω => (X ω, Y ω, Z ω)) - H p Z := by
  rw [condMutInfo, condH_eq hp, condH_eq hp]; ring

/-- The distribution with the same `(X, Z)` and `(Y, Z)` laws making `X`, `Y` conditionally
independent given `Z`. -/
noncomputable def condProd (p : Ω → ℝ) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) : α × β × γ → ℝ :=
  fun t => law p (fun ω => (X ω, Z ω)) (t.1, t.2.2) * law p (fun ω => (Y ω, Z ω)) (t.2.1, t.2.2)
    / law p Z t.2.2

lemma isPMF_condProd (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) :
    IsPMF (condProd p X Y Z) := by
  refine ⟨fun t => div_nonneg (mul_nonneg ((isPMF_law hp _).1 _) ((isPMF_law hp _).1 _))
    ((isPMF_law hp Z).1 _), ?_⟩
  have h1 : ∀ z, ∑ x, ∑ y, condProd p X Y Z (x, y, z) = law p Z z := by
    intro z
    simp only [condProd]
    simp only [← sum_div]
    rw [← sum_mul_sum, sum_law_pair_left, sum_law_pair_left, mul_self_div_self]
  rw [Fintype.sum_prod_type]
  simp only [Fintype.sum_prod_type_right]
  rw [sum_comm, sum_congr rfl fun z _ => h1 z, (isPMF_law hp Z).2]

lemma absCont_condProd (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) :
    AbsCont (law p fun ω => (X ω, Y ω, Z ω)) (condProd p X Y Z) := by
  rintro ⟨x, y, z⟩ h
  rcases div_eq_zero_iff.1 h with h | h
  · rcases mul_eq_zero.1 h with h | h
    · refine law_eq_zero_of_law_eq_zero hp (fun ω h => ?_) h
      simp only [Prod.mk.injEq] at h ⊢
      exact ⟨h.1, h.2.2⟩
    · exact law_eq_zero_of_law_eq_zero hp (fun ω h => (Prod.mk.inj h).2) h
  · refine law_eq_zero_of_law_eq_zero hp (fun ω h => ?_) h
    simp only [Prod.mk.injEq] at h
    exact h.2.2

lemma condMutInfo_eq_relEntropy (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) :
    condMutInfo p X Y Z = relEntropy (law p fun ω => (X ω, Y ω, Z ω)) (condProd p X Y Z) := by
  rw [condMutInfo_eq hp, relEntropy_law, H_eq_sum, H_eq_sum, H_eq_sum, H_eq_sum,
    ← sum_add_distrib, ← sum_sub_distrib, ← sum_sub_distrib]
  refine sum_congr rfl fun ω _ => ?_
  by_cases hω : p ω = 0
  · simp [hω]
  · have h1 := law_apply_ne_zero hp (fun ω => (X ω, Z ω)) hω
    have h2 := law_apply_ne_zero hp (fun ω => (Y ω, Z ω)) hω
    have h3 := law_apply_ne_zero hp (fun ω => (X ω, Y ω, Z ω)) hω
    have h4 := law_apply_ne_zero hp Z hω
    dsimp only [condProd] at h1 h2 h3 ⊢
    rw [log_div h3 (div_ne_zero (mul_ne_zero h1 h2) h4), log_div (mul_ne_zero h1 h2) h4,
      log_mul h1 h2]
    ring

/-- Conditional mutual information is nonnegative (**strong subadditivity** of entropy). -/
theorem condMutInfo_nonneg (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) :
    0 ≤ condMutInfo p X Y Z := by
  rw [condMutInfo_eq_relEntropy hp]
  exact relEntropy_nonneg (isPMF_law hp _) (isPMF_condProd hp X Y Z) (absCont_condProd hp X Y Z)

/-- Conditional mutual information vanishes exactly under conditional independence. -/
theorem condMutInfo_eq_zero_iff (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) :
    condMutInfo p X Y Z = 0 ↔ CondIndep p X Y Z := by
  rw [condMutInfo_eq_relEntropy hp, relEntropy_eq_zero_iff (isPMF_law hp _)
    (isPMF_condProd hp X Y Z) (absCont_condProd hp X Y Z), funext_iff]
  simp only [Prod.forall]
  refine forall_congr' fun x => forall_congr' fun y => forall_congr' fun z => ?_
  by_cases hz : law p Z z = 0
  · have h1 : law p (fun ω => (X ω, Y ω, Z ω)) (x, y, z) = 0 := by
      refine law_eq_zero_of_law_eq_zero hp (fun ω h => ?_) hz
      simp only [Prod.mk.injEq] at h
      exact h.2.2
    have h2 : law p (fun ω => (X ω, Z ω)) (x, z) = 0 :=
      law_eq_zero_of_law_eq_zero hp (fun ω h => (Prod.mk.inj h).2) hz
    simp [condProd, hz, h1, h2]
  · rw [condProd, eq_div_iff hz]

/-- More conditioning reduces entropy further: `H(X | Y, Z) ≤ H(X | Z)`. -/
theorem condH_pair_le (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) :
    condH p X (fun ω => (Y ω, Z ω)) ≤ condH p X Z :=
  sub_nonneg.1 (condMutInfo_nonneg hp X Y Z)

/-- **Chain rule for mutual information**: `I(X ; Y, Z) = I(X ; Z) + I(X ; Y | Z)`. -/
theorem mutInfo_chain_rule (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (Z : Ω → γ) :
    mutInfo p X (fun ω => (Y ω, Z ω)) = mutInfo p X Z + condMutInfo p X Y Z := by
  rw [mutInfo_eq_H_sub_condH hp, mutInfo_eq_H_sub_condH hp, condMutInfo]; ring

/-- **Data processing inequality**: if `X → Y → Z` is a Markov chain then
`I(X ; Z) ≤ I(X ; Y)`. -/
theorem data_processing (hp : IsPMF p) (h : CondIndep p X Z Y) :
    mutInfo p X Z ≤ mutInfo p X Y := by
  have h1 := (condMutInfo_eq_zero_iff hp X Z Y).2 h
  have h2 := condMutInfo_nonneg hp X Y Z
  have h3 : H p (fun ω => (X ω, Z ω, Y ω)) = H p fun ω => (X ω, Y ω, Z ω) :=
    H_comp_of_injective p (fun ω => (X ω, Y ω, Z ω)) (f := fun t => (t.1, t.2.2, t.2.1)) <| by
      rintro ⟨a, b, c⟩ ⟨a', b', c'⟩ h
      simp only [Prod.mk.injEq] at h ⊢
      exact ⟨h.1, h.2.2, h.2.1⟩
  rw [condMutInfo_eq hp] at h1 h2
  rw [mutInfo_eq hp, mutInfo_eq hp]
  linarith [H_pair_comm p Z Y]

/-- Post-processing one variable cannot increase mutual information. -/
theorem mutInfo_comp_le (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (f : β → γ) :
    mutInfo p X (fun ω => f (Y ω)) ≤ mutInfo p X Y := by
  refine data_processing hp ((condMutInfo_eq_zero_iff hp _ _ _).1 ?_)
  have h1 : H p (fun ω => (f (Y ω), Y ω)) = H p Y :=
    H_comp_of_injective p Y (f := fun b => (f b, b)) fun a b h => (Prod.mk.inj h).2
  have h2 : H p (fun ω => (X ω, f (Y ω), Y ω)) = H p fun ω => (X ω, Y ω) :=
    H_comp_of_injective p (fun ω => (X ω, Y ω)) (f := fun t => (t.1, f t.2, t.2)) <| by
      rintro ⟨a, b⟩ ⟨a', b'⟩ h
      simp only [Prod.mk.injEq] at h ⊢
      exact ⟨h.1, h.2.2⟩
  rw [condMutInfo_eq hp, h1, h2]; ring

/-! ### Fano's inequality -/

/-- **Fano's inequality**: if `X` is estimated from `Y` by `g`, with error probability `e`, then
`H(X | Y) ≤ h(e) + e log (|α| - 1)`. -/
theorem fano (hp : IsPMF p) (X : Ω → α) (Y : Ω → β) (g : β → α) {e : ℝ}
    (he : e = ∑ ω with X ω ≠ g (Y ω), p ω) :
    condH p X Y ≤ binEntropy e + e * log (Fintype.card α - 1) := by
  have hc : ∑ ω with X ω = g (Y ω), p ω = 1 - e := by
    rw [he, ← hp.2, ← sum_filter_add_sum_filter_not univ (fun ω => X ω = g (Y ω))]; ring
  have he0 : 0 ≤ e := he ▸ sum_nonneg fun ω _ => hp.1 ω
  have he1 : 0 ≤ 1 - e := hc ▸ sum_nonneg fun ω _ => hp.1 ω
  have hcard : 1 ≤ Fintype.card α := by
    obtain ⟨ω⟩ := hp.nonempty
    exact Fintype.card_pos_iff.2 ⟨X ω⟩
  have hn : (0 : ℝ) ≤ Fintype.card α - 1 := by
    have : (1 : ℝ) ≤ Fintype.card α := by exact_mod_cast hcard
    linarith
  -- if an error is possible the alphabet has at least two letters
  have hn' : ∀ x y : α, x ≠ y → (Fintype.card α : ℝ) - 1 ≠ 0 := by
    intro x y hxy
    have : (1 : ℝ) < Fintype.card α := by exact_mod_cast Fintype.one_lt_card_iff.2 ⟨x, y, hxy⟩
    linarith
  set k : α → β → ℝ := fun x y => if x = g y then 1 - e else e / (Fintype.card α - 1) with hk
  have hk0 : ∀ x y, 0 ≤ k x y := fun x y => by
    simp only [hk]; split_ifs
    · exact he1
    · exact div_nonneg he0 hn
  have hksum : ∀ y, ∑ x, k x y ≤ 1 := by
    intro y
    have : ∑ x, k x y = (1 - e) + (Fintype.card α - 1) * (e / (Fintype.card α - 1)) := by
      rw [← add_sum_erase univ _ (mem_univ (g y))]
      congr 1
      · simp [hk]
      · rw [sum_congr rfl fun x hx => ite_eq_right (ne_of_mem_erase hx)]
        simp [card_erase_of_mem, Nat.cast_sub hcard]
    rw [this]
    by_cases h0 : (Fintype.card α : ℝ) - 1 = 0
    · rw [h0]; simp [he0]
    · rw [mul_div_cancel₀ _ h0]; linarith
  set q : α × β → ℝ := fun z => law p Y z.2 * k z.1 z.2 with hq
  have hqsum : ∑ z, q z ≤ 1 := by
    rw [Fintype.sum_prod_type_right, ← (isPMF_law hp Y).2]
    refine sum_le_sum fun y _ => ?_
    simp only [hq, ← mul_sum]
    exact mul_le_of_le_one_right ((isPMF_law hp Y).1 y) (hksum y)
  have hkpos : ∀ ω, p ω ≠ 0 → k (X ω) (Y ω) ≠ 0 := by
    intro ω hω
    have hpos := (hp.1 ω).lt_of_ne hω.symm
    simp only [hk]
    split_ifs with h
    · have : p ω ≤ 1 - e := hc ▸ single_le_sum (f := p) (fun i _ => hp.1 i)
        (mem_filter.2 ⟨mem_univ ω, h⟩)
      linarith
    · have : p ω ≤ e := he ▸ single_le_sum (f := p) (fun i _ => hp.1 i)
        (mem_filter.2 ⟨mem_univ ω, h⟩)
      exact div_ne_zero (by linarith) (hn' _ _ h)
  have hac : AbsCont (law p fun ω => (X ω, Y ω)) q := by
    rintro ⟨x, y⟩ h
    rcases mul_eq_zero.1 h with h | h
    · exact law_eq_zero_of_law_eq_zero hp (fun ω h => (Prod.mk.inj h).2) h
    · refine sum_eq_zero fun ω hω => ?_
      by_contra hne
      obtain ⟨h1, h2⟩ := Prod.mk.inj (mem_filter.1 hω).2
      exact hkpos ω hne (by rw [h1, h2]; exact h)
  have hgibbs := sum_sub_sum_le_relEntropy (isPMF_law hp _).1
    (fun z => mul_nonneg ((isPMF_law hp Y).1 _) (hk0 _ _)) hac
  rw [(isPMF_law hp _).2] at hgibbs
  have hD : relEntropy (law p fun ω => (X ω, Y ω)) q =
      H p Y - H p (fun ω => (X ω, Y ω)) - ∑ ω, p ω * log (k (X ω) (Y ω)) := by
    rw [relEntropy_law, H_eq_sum, H_eq_sum, ← sum_sub_distrib, ← sum_sub_distrib]
    refine sum_congr rfl fun ω _ => ?_
    by_cases hω : p ω = 0
    · simp [hω]
    · have h1 := law_apply_ne_zero hp Y hω
      have h2 := law_apply_ne_zero hp (fun ω => (X ω, Y ω)) hω
      rw [log_div h2 (mul_ne_zero h1 (hkpos ω hω)), log_mul h1 (hkpos ω hω)]
      ring
  have hlog : ∑ ω, p ω * log (k (X ω) (Y ω)) =
      (1 - e) * log (1 - e) + e * log (e / (Fintype.card α - 1)) := by
    rw [← sum_filter_add_sum_filter_not univ (fun ω => X ω = g (Y ω))]
    congr 1
    · rw [← hc, sum_mul, hc]
      exact sum_congr rfl fun ω hω => by simp only [hk, ite_eq_left (mem_filter.1 hω).2]
    · rw [sum_congr rfl fun ω hω => by
        rw [show k (X ω) (Y ω) = e / (Fintype.card α - 1) from
          ite_eq_right (mem_filter.1 hω).2], ← sum_mul]
      exact congrArg (· * log (e / ((Fintype.card α : ℝ) - 1))) he.symm
  have hsplit : e * log (e / (Fintype.card α - 1)) = e * log e - e * log (Fintype.card α - 1) := by
    by_cases h0 : e = 0
    · simp [h0]
    · obtain ⟨ω, hω, -⟩ := exists_ne_zero_of_sum_ne_zero (he ▸ h0)
      rw [log_div h0 (hn' _ _ (mem_filter.1 hω).2)]
      ring
  rw [condH_eq hp, binEntropy_eq_negMulLog_add_negMulLog_one_sub, negMulLog, negMulLog]
  rw [hD, hlog, hsplit] at hgibbs
  linarith

end InfoTheory
