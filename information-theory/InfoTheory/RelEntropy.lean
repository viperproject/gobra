module

public import InfoTheory.Basic

/-!
# Relative entropy (Kullback–Leibler divergence) on finite alphabets

All logarithms are natural, so information is measured in nats.

Since `relEntropy` is real-valued, the usual convention `D(p‖q) = ∞` when `p` is not absolutely
continuous with respect to `q` is replaced by an explicit hypothesis `AbsCont p q`. The connection
with Mathlib's extended-valued `InformationTheory.klDiv` is in `InfoTheory.MeasureBridge`.
-/

@[expose] public section

open Finset Real

namespace InfoTheory

variable {α β ι : Type*} [Fintype α] [Fintype β] [Fintype ι]

/-- `p` is absolutely continuous with respect to `q`. -/
def AbsCont (p q : α → ℝ) : Prop := ∀ a, q a = 0 → p a = 0

/-- Relative entropy `D(p‖q) = ∑ p log (p / q)`, in nats. -/
noncomputable def relEntropy (p q : α → ℝ) : ℝ := ∑ a, p a * log (p a / q a)

lemma sub_le_mul_log_div {x y : ℝ} (hx : 0 ≤ x) (hy : 0 ≤ y) (h : y = 0 → x = 0) :
    x - y ≤ x * log (x / y) := by
  rcases hy.eq_or_lt with rfl | hy
  · simp [h rfl]
  · have := self_sub_one_le_mul_log (div_nonneg hx hy.le)
    have := mul_le_mul_of_nonneg_left this hy.le
    calc x - y = y * (x / y - 1) := by field_simp
      _ ≤ y * (x / y * log (x / y)) := this
      _ = x * log (x / y) := by rw [← mul_assoc, mul_div_cancel₀ _ hy.ne']

lemma eq_of_mul_log_div_eq {x y : ℝ} (hx : 0 ≤ x) (hy : 0 ≤ y) (h : y = 0 → x = 0)
    (heq : x * log (x / y) = x - y) : x = y := by
  rcases hy.eq_or_lt with rfl | hy
  · exact h rfl
  · by_contra hne
    have := self_sub_one_lt_mul_log (div_nonneg hx hy.le)
      (fun h1 => hne ((div_eq_one_iff_eq hy.ne').1 h1))
    have := mul_lt_mul_of_pos_left this hy
    have h1 : y * (x / y - 1) = x - y := by field_simp
    have h2 : y * (x / y * log (x / y)) = x * log (x / y) := by
      rw [← mul_assoc, mul_div_cancel₀ _ hy.ne']
    linarith

/-- Gibbs' inequality for unnormalised nonnegative weights. -/
lemma sum_sub_sum_le_relEntropy {p q : α → ℝ} (hp : ∀ a, 0 ≤ p a) (hq : ∀ a, 0 ≤ q a)
    (h : AbsCont p q) : ∑ a, p a - ∑ a, q a ≤ relEntropy p q := by
  rw [← sum_sub_distrib]
  exact sum_le_sum fun a _ => sub_le_mul_log_div (hp a) (hq a) (h a)

/-- **Gibbs' inequality**: relative entropy is nonnegative. -/
theorem relEntropy_nonneg {p q : α → ℝ} (hp : IsPMF p) (hq : IsPMF q) (h : AbsCont p q) :
    0 ≤ relEntropy p q := by
  simpa [hp.2, hq.2] using sum_sub_sum_le_relEntropy hp.1 hq.1 h

@[simp] lemma relEntropy_self (p : α → ℝ) : relEntropy p p = 0 := by
  refine sum_eq_zero fun a _ => ?_
  by_cases h : p a = 0 <;> simp [h]

/-- Relative entropy vanishes exactly when the distributions agree. -/
theorem relEntropy_eq_zero_iff {p q : α → ℝ} (hp : IsPMF p) (hq : IsPMF q) (h : AbsCont p q) :
    relEntropy p q = 0 ↔ p = q := by
  refine ⟨fun h0 => ?_, by rintro rfl; simp⟩
  have hs : ∑ a, (p a - q a) = ∑ a, p a * log (p a / q a) := by
    rw [sum_sub_distrib, hp.2, hq.2, sub_self]; exact h0.symm
  have := (sum_eq_sum_iff_of_le fun a _ =>
    sub_le_mul_log_div (hp.1 a) (hq.1 a) (h a)).1 hs
  funext a
  exact eq_of_mul_log_div_eq (hp.1 a) (hq.1 a) (h a) (this a (mem_univ a)).symm

omit [Fintype ι] in
/-- **Log-sum inequality.** -/
theorem log_sum_inequality {s : Finset ι} {a b : ι → ℝ} (ha : ∀ i ∈ s, 0 ≤ a i)
    (hb : ∀ i ∈ s, 0 ≤ b i) (h : ∀ i ∈ s, b i = 0 → a i = 0) :
    (∑ i ∈ s, a i) * log ((∑ i ∈ s, a i) / ∑ i ∈ s, b i) ≤ ∑ i ∈ s, a i * log (a i / b i) := by
  set A := ∑ i ∈ s, a i with hA
  set B := ∑ i ∈ s, b i with hB
  rcases (sum_nonneg ha).eq_or_lt with hA0 | hApos
  · have h0 := (sum_eq_zero_iff_of_nonneg ha).1 hA0.symm
    rw [hA, ← hA0, zero_mul]
    exact (sum_eq_zero fun i hi => by rw [h0 i hi, zero_mul]).ge
  have hBpos : 0 < B := by
    refine (sum_nonneg hb).lt_of_ne fun hB0 => hApos.ne' ?_
    have h0 := (sum_eq_zero_iff_of_nonneg hb).1 hB0.symm
    exact sum_eq_zero fun i hi => h i hi (h0 i hi)
  have hc : 0 < A / B := div_pos hApos hBpos
  have key : ∑ i ∈ s, (a i - A / B * b i) ≤ ∑ i ∈ s, (a i * log (a i / b i) - a i * log (A / B)) := by
    refine sum_le_sum fun i hi => ?_
    have h1 := sub_le_mul_log_div (ha i hi) (mul_nonneg hc.le (hb i hi)) fun h0 =>
      h i hi ((mul_eq_zero.1 h0).resolve_left hc.ne')
    refine h1.trans_eq ?_
    by_cases hai : a i = 0
    · simp [hai]
    · have hbi : b i ≠ 0 := fun h0 => hai (h i hi h0)
      rw [mul_comm (A / B), ← div_div, log_div (div_ne_zero hai hbi) hc.ne', mul_sub]
  rw [sum_sub_distrib, sum_sub_distrib, ← mul_sum, ← sum_mul, ← hA, ← hB,
    div_mul_cancel₀ _ hBpos.ne', sub_self] at key
  linarith

/-! ### Channels and data processing -/

/-- A (discrete memoryless) channel: `W a` is the output distribution on input `a`. -/
def IsChannel (W : α → β → ℝ) : Prop := ∀ a, IsPMF (W a)

/-- The output distribution of channel `W` on input distribution `P`. -/
def output (P : α → ℝ) (W : α → β → ℝ) : β → ℝ := fun b => ∑ a, P a * W a b

lemma isPMF_output {P : α → ℝ} {W : α → β → ℝ} (hP : IsPMF P) (hW : IsChannel W) :
    IsPMF (output P W) := by
  refine ⟨fun b => sum_nonneg fun a _ => mul_nonneg (hP.1 a) ((hW a).1 b), ?_⟩
  unfold output
  rw [sum_comm]
  simp [← mul_sum, (hW _).2, hP.2]

lemma eq_zero_of_output_eq_zero {P : α → ℝ} {W : α → β → ℝ} (hP : IsPMF P) (hW : IsChannel W)
    {b : β} (h : output P W b = 0) (a : α) : P a * W a b = 0 :=
  (sum_eq_zero_iff_of_nonneg fun a _ => mul_nonneg (hP.1 a) ((hW a).1 b)).1 h a (mem_univ a)

/-- **Data processing inequality** for relative entropy: passing two distributions through the
same channel cannot make them easier to distinguish. -/
theorem relEntropy_output_le {p q : α → ℝ} {W : α → β → ℝ} (hp : IsPMF p) (hq : IsPMF q)
    (hW : IsChannel W) (h : AbsCont p q) :
    relEntropy (output p W) (output q W) ≤ relEntropy p q := by
  calc relEntropy (output p W) (output q W)
      ≤ ∑ b, ∑ a, p a * W a b * log (p a * W a b / (q a * W a b)) := by
        refine sum_le_sum fun b _ => ?_
        refine log_sum_inequality (fun a _ => mul_nonneg (hp.1 a) ((hW a).1 b))
          (fun a _ => mul_nonneg (hq.1 a) ((hW a).1 b)) fun a _ h0 => ?_
        rcases mul_eq_zero.1 h0 with h0 | h0
        · rw [h a h0, zero_mul]
        · rw [h0, mul_zero]
    _ = ∑ a, ∑ b, W a b * (p a * log (p a / q a)) := by
        rw [sum_comm]
        refine sum_congr rfl fun a _ => sum_congr rfl fun b _ => ?_
        by_cases hb : W a b = 0
        · simp [hb]
        · rw [mul_div_mul_right _ _ hb]; ring
    _ = relEntropy p q := by simp [← sum_mul, (hW _).2, relEntropy]

/-- Relative entropy is additive over product distributions. -/
theorem relEntropy_piProd [DecidableEq ι] {p q : ι → α → ℝ} (hp : ∀ i, IsPMF (p i))
    (h : ∀ i, AbsCont (p i) (q i)) :
    relEntropy (piProd p) (piProd q) = ∑ i, relEntropy (p i) (q i) := by
  have h1 : ∀ x, piProd p x * log (piProd p x / piProd q x) =
      ∑ i, piProd p x * log (p i (x i) / q i (x i)) := by
    intro x
    by_cases hx : piProd p x = 0
    · simp [hx]
    · have hpi : ∀ i, p i (x i) ≠ 0 := fun i => (prod_ne_zero_iff.1 hx) i (mem_univ i)
      rw [← mul_sum, piProd, piProd, ← prod_div_distrib, log_prod]
      exact fun i _ => div_ne_zero (hpi i) fun h0 => hpi i (h i _ h0)
  unfold relEntropy
  simp_rw [h1]
  rw [sum_comm]
  exact sum_congr rfl fun i _ => sum_piProd_mul_apply hp i fun a => log (p i a / q i a)

end InfoTheory
