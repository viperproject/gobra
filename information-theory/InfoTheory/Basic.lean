module

public import Mathlib.Analysis.SpecialFunctions.Log.NegMulLog
public import Mathlib.Tactic.FieldSimp
public import Mathlib.Tactic.GCongr
public import Mathlib.Tactic.Linarith
public import Mathlib.Tactic.Positivity

/-!
# Finite probability distributions

A probability distribution on a finite alphabet `α` is a nonnegative function `p : α → ℝ` with
sum one. This file sets up product distributions and the weak law of large numbers (Chebyshev form) for i.i.d. sequences.
-/

@[expose] public section

open Finset

namespace InfoTheory

variable {α β ι : Type*} [Fintype α] [Fintype β] [Fintype ι]

/-- `p` is a probability mass function on the finite type `α`. -/
abbrev IsPMF (p : α → ℝ) : Prop := (∀ a, 0 ≤ p a) ∧ ∑ a, p a = 1

namespace IsPMF

variable {p : α → ℝ}

lemma nonneg (hp : IsPMF p) (a : α) : 0 ≤ p a := hp.1 a

lemma sum_eq_one (hp : IsPMF p) : ∑ a, p a = 1 := hp.2

lemma le_one (hp : IsPMF p) (a : α) : p a ≤ 1 := by
  rw [← hp.2]
  exact single_le_sum (fun i _ => hp.1 i) (mem_univ a)

lemma nonempty (hp : IsPMF p) : Nonempty α := by
  by_contra h
  rw [not_nonempty_iff] at h
  simpa using hp.2

lemma sum_le_one (hp : IsPMF p) (s : Finset α) : ∑ a ∈ s, p a ≤ 1 := by
  rw [← hp.2]
  exact sum_le_sum_of_subset_of_nonneg (subset_univ s) fun i _ _ => hp.1 i

end IsPMF

/-- The uniform distribution. -/
noncomputable def uniform (α : Type*) [Fintype α] : α → ℝ := fun _ => (Fintype.card α : ℝ)⁻¹

lemma isPMF_uniform [Nonempty α] : IsPMF (uniform α) := by
  refine ⟨fun _ => by unfold uniform; positivity, ?_⟩
  simp [uniform]

/-- The product distribution `∏ i, p i` on `ι → α`. -/
def piProd (p : ι → α → ℝ) : (ι → α) → ℝ := fun x => ∏ i, p i (x i)

/-- The distribution of `n` i.i.d. symbols drawn from `p`. -/
def iid (p : α → ℝ) (n : ℕ) : (Fin n → α) → ℝ := piProd fun _ => p

omit [Fintype α] in
lemma iid_apply (p : α → ℝ) (n : ℕ) (x : Fin n → α) : iid p n x = ∏ i, p (x i) := rfl

section Product

variable [DecidableEq ι]

lemma isPMF_piProd {p : ι → α → ℝ} (hp : ∀ i, IsPMF (p i)) : IsPMF (piProd p) := by
  refine ⟨fun x => prod_nonneg fun i _ => (hp i).1 _, ?_⟩
  unfold piProd
  rw [← Fintype.prod_sum]
  exact prod_eq_one fun i _ => (hp i).2

lemma isPMF_iid {p : α → ℝ} (hp : IsPMF p) (n : ℕ) : IsPMF (iid p n) :=
  isPMF_piProd fun _ => hp

/-- Expectation of a product of functions of independent coordinates. -/
lemma sum_piProd_mul_prod (p g : ι → α → ℝ) :
    ∑ x, piProd p x * ∏ i, g i (x i) = ∏ i, ∑ a, p i a * g i a := by
  rw [Fintype.prod_sum]
  exact sum_congr rfl fun x _ => by rw [piProd, prod_mul_distrib]

/-- Expectation of a function of one coordinate under a product distribution. -/
lemma sum_piProd_mul_apply {p : ι → α → ℝ} (hp : ∀ i, IsPMF (p i)) (j : ι) (f : α → ℝ) :
    ∑ x, piProd p x * f (x j) = ∑ a, p j a * f a := by
  have h := sum_piProd_mul_prod p fun i a => if i = j then f a else 1
  simp only [prod_ite_eq', mem_univ, ite_true] at h
  rw [h, prod_eq_single j]
  · simp
  · intro i _ hij
    simp [hij, (hp i).2]
  · simp

/-- Expectation of a product of functions of two distinct coordinates. -/
lemma sum_piProd_mul_apply_mul_apply {p : ι → α → ℝ} (hp : ∀ i, IsPMF (p i)) {j k : ι}
    (hjk : j ≠ k) (f g : α → ℝ) :
    ∑ x, piProd p x * (f (x j) * g (x k)) = (∑ a, p j a * f a) * ∑ a, p k a * g a := by
  have h := sum_piProd_mul_prod p fun i a => (if i = j then f a else 1) * if i = k then g a else 1
  simp only [prod_mul_distrib, prod_ite_eq', mem_univ, ite_true] at h
  rw [h, ← mul_prod_erase univ _ (mem_univ j),
    ← mul_prod_erase (univ.erase j) _ (mem_erase.2 ⟨hjk.symm, mem_univ k⟩), prod_eq_one]
  · simp [hjk, hjk.symm]
  · intro i hi
    simp only [mem_erase, mem_univ, and_true] at hi
    simp [hi.1, hi.2, (hp i).2]

end Product

/-! ### The weak law of large numbers -/

/-- Expectation of `f` under `p`. -/
def expect (p f : α → ℝ) : ℝ := ∑ a, p a * f a

/-- Variance of `f` under `p`. -/
def variance (p f : α → ℝ) : ℝ := ∑ a, p a * (f a - expect p f) ^ 2

lemma variance_nonneg {p : α → ℝ} (hp : IsPMF p) (f : α → ℝ) : 0 ≤ variance p f :=
  sum_nonneg fun a _ => mul_nonneg (hp.1 a) (sq_nonneg _)

/-- The variance of a sum of `n` i.i.d. variables is `n` times the variance of one. -/
lemma sum_iid_mul_sq {p : α → ℝ} (hp : IsPMF p) (f : α → ℝ) (n : ℕ) :
    ∑ x, iid p n x * (∑ i, f (x i) - n * expect p f) ^ 2 = n * variance p f := by
  set g : α → ℝ := fun a => f a - expect p f with hg
  have hg0 : ∑ a, p a * g a = 0 := by
    simp only [hg, mul_sub, sum_sub_distrib, ← sum_mul, hp.2, expect, one_mul, sub_self]
  have h1 : ∀ x : Fin n → α, (∑ i, f (x i) - n * expect p f) ^ 2 =
      ∑ i, ∑ j, g (x i) * g (x j) := by
    intro x
    rw [← sum_mul_sum, ← sq]
    simp [hg, sum_sub_distrib]
  simp_rw [h1, mul_sum]
  rw [sum_comm]
  have h2 : ∀ i : Fin n, ∑ x, ∑ j, iid p n x * (g (x i) * g (x j)) = variance p f := by
    intro i
    rw [sum_comm, sum_eq_single i]
    · simp only [iid, sum_piProd_mul_apply (fun _ : Fin n => hp) i fun a => g a * g a, variance, sq]
      rfl
    · intro j _ hj
      rw [iid, sum_piProd_mul_apply_mul_apply (fun _ => hp) hj.symm g g, hg0, zero_mul]
    · simp
  simp [h2]

/-- **Weak law of large numbers**, in Chebyshev form. -/
theorem weak_law {p : α → ℝ} (hp : IsPMF p) (f : α → ℝ) {n : ℕ} (hn : 0 < n) {δ : ℝ}
    (hδ : 0 < δ) :
    ∑ x with n * δ ≤ |∑ i, f (x i) - n * expect p f|, iid p n x ≤
      variance p f / (n * δ ^ 2) := by
  have hn' : (0 : ℝ) < n := by exact_mod_cast hn
  have hP := isPMF_iid hp n
  rw [le_div_iff₀ (by positivity), ← mul_le_mul_iff_right₀ hn', ← sum_iid_mul_sq hp f n]
  calc (n : ℝ) * ((∑ x with n * δ ≤ |∑ i, f (x i) - n * expect p f|, iid p n x) * (n * δ ^ 2))
      = ∑ x with n * δ ≤ |∑ i, f (x i) - n * expect p f|, iid p n x * (n * δ) ^ 2 := by
        rw [← sum_mul]; ring
    _ ≤ ∑ x with n * δ ≤ |∑ i, f (x i) - n * expect p f|,
          iid p n x * (∑ i, f (x i) - n * expect p f) ^ 2 := by
        refine sum_le_sum fun x hx => mul_le_mul_of_nonneg_left ?_ (hP.1 x)
        rw [← sq_abs (∑ i, f (x i) - n * expect p f)]
        exact pow_le_pow_left₀ (by positivity) (mem_filter.1 hx).2 2
    _ ≤ _ := sum_le_sum_of_subset_of_nonneg (filter_subset _ _) fun x _ _ =>
        mul_nonneg (hP.1 x) (sq_nonneg _)

/-- The bound in `weak_law` eventually drops below any positive threshold. -/
lemma exists_forall_div_le (v : ℝ) {δ ε : ℝ} (hδ : 0 < δ) (hε : 0 < ε) :
    ∃ N : ℕ, 0 < N ∧ ∀ n ≥ N, v / (n * δ ^ 2) ≤ ε := by
  obtain ⟨N, hN⟩ := exists_nat_ge (v / (δ ^ 2 * ε))
  refine ⟨N + 1, N.succ_pos, fun n hn => ?_⟩
  have hn' : (N : ℝ) + 1 ≤ n := by exact_mod_cast hn
  have hn0 : (0 : ℝ) < n := by linarith [N.cast_nonneg (α := ℝ)]
  rw [div_le_iff₀ (by positivity)] at hN ⊢
  have : (N : ℝ) * (δ ^ 2 * ε) ≤ n * (δ ^ 2 * ε) := by gcongr; linarith
  linarith

end InfoTheory
