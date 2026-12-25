module

public import InfoTheory.RelEntropy

/-!
# Shannon entropy of a finite distribution
-/

@[expose] public section

open Finset Real

namespace InfoTheory

variable {α β ι : Type*} [Fintype α] [Fintype β] [Fintype ι]

/-- Shannon entropy `H(p) = -∑ p log p`, in nats. -/
noncomputable def entropy (p : α → ℝ) : ℝ := ∑ a, negMulLog (p a)

/-- Entropy is the expected surprisal. -/
lemma entropy_eq_expect (p : α → ℝ) : entropy p = expect p fun a => -log (p a) :=
  sum_congr rfl fun a _ => by rw [negMulLog]; ring

theorem entropy_nonneg {p : α → ℝ} (hp : IsPMF p) : 0 ≤ entropy p :=
  sum_nonneg fun a _ => negMulLog_nonneg (hp.1 a) (hp.le_one a)

/-- Entropy vanishes exactly for deterministic distributions. -/
theorem entropy_eq_zero_iff [DecidableEq α] {p : α → ℝ} (hp : IsPMF p) :
    entropy p = 0 ↔ ∃ a, p = Pi.single a 1 := by
  constructor
  · intro h
    have h0 := (sum_eq_zero_iff_of_nonneg fun a _ =>
      negMulLog_nonneg (hp.1 a) (hp.le_one a)).1 h
    have h01 : ∀ a, p a = 0 ∨ p a = 1 := by
      intro a
      have ha := h0 a (mem_univ a)
      rw [negMulLog, neg_mul, neg_eq_zero, mul_eq_zero] at ha
      rcases ha with ha | ha
      · exact .inl ha
      · rcases log_eq_zero.1 ha with ha | ha | ha
        · exact .inl ha
        · exact .inr ha
        · linarith [hp.1 a]
    obtain ⟨a, ha⟩ : ∃ a, p a = 1 := by
      by_contra hne
      push Not at hne
      have := hp.2
      rw [sum_eq_zero fun a _ => (h01 a).resolve_right (hne a)] at this
      exact zero_ne_one this
    refine ⟨a, funext fun b => ?_⟩
    by_cases hb : b = a
    · subst hb; simp [ha]
    · rw [Pi.single_eq_of_ne hb]
      refine (h01 b).resolve_right fun hb1 => ?_
      have h2 := hp.sum_le_one {a, b}
      rw [sum_pair (Ne.symm hb), ha, hb1] at h2
      norm_num at h2
  · rintro ⟨a, rfl⟩
    refine sum_eq_zero fun b _ => ?_
    by_cases hb : b = a
    · subst hb; simp
    · simp [Pi.single_eq_of_ne hb]

lemma absCont_uniform [Nonempty α] (p : α → ℝ) : AbsCont p (uniform α) := fun a h => by
  simp [uniform] at h

/-- Entropy is the gap between `log |α|` and the divergence from uniform. -/
theorem entropy_eq_log_card_sub [Nonempty α] {p : α → ℝ} (hp : IsPMF p) :
    entropy p = log (Fintype.card α) - relEntropy p (uniform α) := by
  have hc : (Fintype.card α : ℝ) ≠ 0 := by simp
  have : ∀ a, p a * log (p a / uniform α a) =
      p a * log (Fintype.card α) - negMulLog (p a) := by
    intro a
    by_cases ha : p a = 0
    · simp [ha]
    · rw [uniform, div_inv_eq_mul, log_mul ha hc, negMulLog]; ring
  simp only [relEntropy, this, sum_sub_distrib, ← sum_mul, hp.2, entropy]
  ring

/-- Entropy is at most `log |α|`. -/
theorem entropy_le_log_card {p : α → ℝ} (hp : IsPMF p) : entropy p ≤ log (Fintype.card α) := by
  have := hp.nonempty
  linarith [entropy_eq_log_card_sub hp, relEntropy_nonneg hp isPMF_uniform (absCont_uniform p)]

/-- The uniform distribution is the unique maximiser of entropy. -/
theorem entropy_eq_log_card_iff [Nonempty α] {p : α → ℝ} (hp : IsPMF p) :
    entropy p = log (Fintype.card α) ↔ p = uniform α := by
  rw [← relEntropy_eq_zero_iff hp isPMF_uniform (absCont_uniform p), entropy_eq_log_card_sub hp]
  constructor <;> intro h <;> linarith

/-- Entropy is concave on the simplex. -/
theorem concaveOn_entropy : ConcaveOn ℝ {p : α → ℝ | IsPMF p} entropy := by
  refine ⟨fun p hp q hq s t hs ht hst => ⟨fun a => ?_, ?_⟩, fun p hp q hq s t hs ht hst => ?_⟩
  · exact add_nonneg (mul_nonneg hs (hp.1 a)) (mul_nonneg ht (hq.1 a))
  · simp [sum_add_distrib, ← mul_sum, hp.2, hq.2, hst]
  simp only [entropy, smul_sum, ← sum_add_distrib]
  exact sum_le_sum fun a _ => concaveOn_negMulLog.2 (hp.1 a) (hq.1 a) hs ht hst

/-- Entropy is additive over product distributions. -/
theorem entropy_piProd [DecidableEq ι] {p : ι → α → ℝ} (hp : ∀ i, IsPMF (p i)) :
    entropy (piProd p) = ∑ i, entropy (p i) := by
  have h1 : ∀ x, piProd p x * -log (piProd p x) = ∑ i, piProd p x * -log (p i (x i)) := by
    intro x
    by_cases hx : piProd p x = 0
    · simp [hx]
    · rw [← mul_sum, sum_neg_distrib, piProd, log_prod]
      exact fun i hi => (prod_ne_zero_iff.1 hx) i hi
  simp only [entropy_eq_expect, expect, h1]
  rw [sum_comm]
  exact sum_congr rfl fun i _ => sum_piProd_mul_apply hp i fun a => -log (p i a)

/-- `n` i.i.d. symbols carry `n` times the entropy of one symbol. -/
theorem entropy_iid {p : α → ℝ} (hp : IsPMF p) (n : ℕ) : entropy (iid p n) = n * entropy p := by
  simp [iid, entropy_piProd fun _ : Fin n => hp]

end InfoTheory
