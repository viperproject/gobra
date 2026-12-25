module

public import InfoTheory.Entropy

/-!
# Asymptotic equipartition and fixed-length source coding

The typical set `typicalSet p n δ` consists of the sequences whose probability is within a factor
`exp (n δ)` of `exp (-n H(p))`. It has probability tending to one and about `exp (n H(p))`
elements. Consequently `H(p)` is the exact threshold rate for fixed-length source coding, with a
strong converse.
-/

@[expose] public section

open Finset Real

namespace InfoTheory

variable {α : Type*} [Fintype α] {p : α → ℝ}

open Classical in
/-- Sequences of probability between `exp (-n (H + δ))` and `exp (-n (H - δ))`. -/
noncomputable def typicalSet (p : α → ℝ) (n : ℕ) (δ : ℝ) : Finset (Fin n → α) :=
  {x | exp (-(n * (entropy p + δ))) ≤ iid p n x ∧ iid p n x ≤ exp (-(n * (entropy p - δ)))}

lemma mem_typicalSet {n : ℕ} {δ : ℝ} {x : Fin n → α} : x ∈ typicalSet p n δ ↔
    exp (-(n * (entropy p + δ))) ≤ iid p n x ∧ iid p n x ≤ exp (-(n * (entropy p - δ))) := by
  simp [typicalSet]

/-- **Asymptotic equipartition property**: the typical set carries almost all probability. -/
theorem prob_compl_typicalSet_le [DecidableEq α] (hp : IsPMF p) {n : ℕ} (hn : 0 < n) {δ : ℝ}
    (hδ : 0 < δ) :
    ∑ x ∈ (typicalSet p n δ)ᶜ, iid p n x ≤ variance p (fun a => -log (p a)) / (n * δ ^ 2) := by
  refine le_trans ?_ (weak_law hp _ hn hδ)
  have hP := isPMF_iid hp n
  rw [← sum_filter_ne_zero]
  refine sum_le_sum_of_subset_of_nonneg (fun x hx => ?_) fun x _ _ => hP.1 x
  obtain ⟨hx, hx0⟩ := mem_filter.1 hx
  rw [mem_compl, mem_typicalSet] at hx
  refine mem_filter.2 ⟨mem_univ x, ?_⟩
  by_contra hlt
  push Not at hlt
  have hpos : 0 < iid p n x := (hP.1 x).lt_of_ne hx0.symm
  have hlog : log (iid p n x) = -∑ i, -log (p (x i)) := by
    rw [sum_neg_distrib, neg_neg, iid_apply, log_prod]
    exact fun i hi => (prod_ne_zero_iff.1 (iid_apply p n x ▸ hx0)) i hi
  rw [← entropy_eq_expect, abs_lt] at hlt
  refine hx ⟨?_, ?_⟩
  · rw [← le_log_iff_exp_le hpos, hlog]; linarith [hlt.2]
  · rw [← log_le_iff_le_exp hpos, hlog]; linarith [hlt.1]

theorem card_typicalSet_le [DecidableEq α] (hp : IsPMF p) (n : ℕ) (δ : ℝ) :
    ((typicalSet p n δ).card : ℝ) ≤ exp (n * (entropy p + δ)) := by
  have h : ((typicalSet p n δ).card : ℝ) * exp (-(n * (entropy p + δ))) ≤ 1 := by
    refine le_trans ?_ ((isPMF_iid hp n).sum_le_one (typicalSet p n δ))
    rw [← nsmul_eq_mul]
    exact card_nsmul_le_sum _ _ _ fun x hx => (mem_typicalSet.1 hx).1
  rwa [exp_neg, ← div_eq_mul_inv, div_le_one (exp_pos _)] at h

theorem le_card_typicalSet [DecidableEq α] (hp : IsPMF p) {n : ℕ} (hn : 0 < n) {δ : ℝ}
    (hδ : 0 < δ) :
    (1 - variance p (fun a => -log (p a)) / (n * δ ^ 2)) * exp (n * (entropy p - δ)) ≤
      (typicalSet p n δ).card := by
  have h1 := prob_compl_typicalSet_le hp hn hδ
  have h2 := sum_add_sum_compl (typicalSet p n δ) (iid p n)
  rw [(isPMF_iid hp n).2] at h2
  have h3 : ∑ x ∈ typicalSet p n δ, iid p n x ≤
      (typicalSet p n δ).card * exp (-(n * (entropy p - δ))) := by
    rw [← nsmul_eq_mul]
    exact sum_le_card_nsmul _ _ _ fun x hx => (mem_typicalSet.1 hx).2
  rw [exp_neg, ← div_eq_mul_inv] at h3
  rw [← le_div_iff₀ (exp_pos _)]
  linarith

/-- **Fixed-length source coding, achievability**: at any rate `R > H(p)`, a codebook of
`exp (n R)` sequences eventually captures the source output with probability `≥ 1 - ε`. -/
theorem source_coding_achievability [DecidableEq α] (hp : IsPMF p) {R ε : ℝ}
    (hR : entropy p < R) (hε : 0 < ε) :
    ∃ N : ℕ, ∀ n ≥ N, ∃ S : Finset (Fin n → α),
      (S.card : ℝ) ≤ exp (n * R) ∧ 1 - ε ≤ ∑ x ∈ S, iid p n x := by
  have hδ : 0 < R - entropy p := sub_pos.2 hR
  obtain ⟨N, hN0, hN⟩ := exists_forall_div_le (variance p fun a => -log (p a)) hδ hε
  refine ⟨N, fun n hn => ⟨typicalSet p n (R - entropy p), ?_, ?_⟩⟩
  · simpa using card_typicalSet_le hp n (R - entropy p)
  · have h1 := prob_compl_typicalSet_le hp (hN0.trans_le hn) hδ
    have h2 := sum_add_sum_compl (typicalSet p n (R - entropy p)) (iid p n)
    rw [(isPMF_iid hp n).2] at h2
    linarith [hN n hn]

/-- **Fixed-length source coding, strong converse**: at any rate `R < H(p)`, every codebook of
at most `exp (n R)` sequences eventually captures at most `ε` of the probability. -/
theorem source_coding_strong_converse [DecidableEq α] (hp : IsPMF p) {R ε : ℝ}
    (hR : R < entropy p) (hε : 0 < ε) :
    ∃ N : ℕ, ∀ n ≥ N, ∀ S : Finset (Fin n → α),
      (S.card : ℝ) ≤ exp (n * R) → ∑ x ∈ S, iid p n x ≤ ε := by
  set δ := (entropy p - R) / 2 with hδdef
  have hδ : 0 < δ := by rw [hδdef]; linarith
  obtain ⟨N₁, hN0, hN₁⟩ :=
    exists_forall_div_le (variance p fun a => -log (p a)) hδ (half_pos hε)
  obtain ⟨N₂, hN₂⟩ := exists_nat_ge (-log (ε / 2) / δ)
  refine ⟨max N₁ N₂, fun n hn S hS => ?_⟩
  have hn₁ : N₁ ≤ n := (le_max_left _ _).trans hn
  have hn₂ : (N₂ : ℝ) ≤ n := by exact_mod_cast (le_max_right _ _).trans hn
  have hP := isPMF_iid hp n
  have h1 : ∑ x ∈ S with x ∈ typicalSet p n δ, iid p n x ≤ ε / 2 := by
    calc ∑ x ∈ S with x ∈ typicalSet p n δ, iid p n x
        ≤ (S.filter (· ∈ typicalSet p n δ)).card • exp (-(n * (entropy p - δ))) :=
          sum_le_card_nsmul _ _ _ fun x hx => (mem_typicalSet.1 (mem_filter.1 hx).2).2
      _ ≤ exp (n * R) * exp (-(n * (entropy p - δ))) := by
          rw [nsmul_eq_mul]
          refine mul_le_mul_of_nonneg_right (le_trans ?_ hS) (exp_pos _).le
          exact_mod_cast card_filter_le _ _
      _ = exp (-(n * δ)) := by rw [← exp_add, hδdef]; congr 1; ring
      _ ≤ ε / 2 := by
          rw [← le_log_iff_exp_le (half_pos hε)]
          have : -log (ε / 2) ≤ n * δ := (div_le_iff₀ hδ).1 (hN₂.trans hn₂)
          linarith
  have h2 : ∑ x ∈ S with x ∉ typicalSet p n δ, iid p n x ≤ ε / 2 := by
    refine le_trans (sum_le_sum_of_subset_of_nonneg (fun x hx => ?_) fun x _ _ => hP.1 x)
      ((prob_compl_typicalSet_le hp (hN0.trans_le hn₁) hδ).trans (hN₁ n hn₁))
    exact mem_compl.2 (mem_filter.1 hx).2
  rw [← sum_filter_add_sum_filter_not S (· ∈ typicalSet p n δ)]
  linarith

end InfoTheory
