module

public import InfoTheory.Entropy
public import Mathlib.InformationTheory.Coding.KraftMcMillan
public import Mathlib.InformationTheory.Coding.PrefixFree

/-!
# Variable-length source coding

Shannon's source coding theorem for symbol codes `c : α → List κ`:

* every uniquely decodable code has expected length at least `H(p) / log |κ|`
  (via Mathlib's Kraft–McMillan inequality);
* some prefix-free code has expected length less than `H(p) / log |κ| + 1`
  (via the converse of Kraft's inequality, proved here).
-/

@[expose] public section

open Finset Real InformationTheory

namespace InfoTheory

variable {α κ : Type*} [Fintype α] [Fintype κ]

/-- The expected codeword length of a symbol code. -/
def expectedLength (p : α → ℝ) (c : α → List κ) : ℝ := ∑ a, p a * (c a).length

/-! ### Lower bound -/

/-- If the lengths `l` satisfy Kraft's inequality, their mean is at least the entropy. -/
theorem entropy_le_of_kraft {p : α → ℝ} (hp : IsPMF p) {D : ℝ} (hD : 0 < D) (l : α → ℕ)
    (hl : ∑ a, (1 / D) ^ l a ≤ 1) : entropy p ≤ (∑ a, p a * l a) * log D := by
  have hq : ∀ a, 0 < (1 / D) ^ l a := fun a => by positivity
  have h := sum_sub_sum_le_relEntropy hp.1 (fun a => (hq a).le)
    (fun a h0 => absurd h0 (hq a).ne')
  have h1 : relEntropy p (fun a => (1 / D) ^ l a) = (∑ a, p a * l a) * log D - entropy p := by
    rw [relEntropy, entropy, sum_mul, ← sum_sub_distrib]
    refine sum_congr rfl fun a _ => ?_
    by_cases ha : p a = 0
    · simp [ha]
    · rw [log_div ha (hq a).ne', log_pow, one_div, log_inv, negMulLog]; ring
  rw [hp.2, h1] at h
  linarith

/-- **Source coding theorem, converse part**: no uniquely decodable code beats the entropy. -/
theorem entropy_le_expectedLength [Nonempty κ] {p : α → ℝ} (hp : IsPMF p) {c : α → List κ}
    (hc : Function.Injective c) (hud : IsUniquelyDecodable (Set.range c)) :
    entropy p ≤ expectedLength p c * log (Fintype.card κ) := by
  classical
  refine entropy_le_of_kraft hp (by exact_mod_cast Fintype.card_pos) (fun a => (c a).length) ?_
  have h := IsUniquelyDecodable.finsetSum_one_div_card_pow_length_le_one (S := univ.image c)
    (by simpa using hud)
  rwa [sum_image fun a _ b _ h => hc h] at h

/-! ### The converse of Kraft's inequality -/

/-- All words of length `n`. -/
def words (κ : Type*) [Fintype κ] [DecidableEq κ] (n : ℕ) : Finset (List κ) :=
  univ.image fun f : Fin n → κ => List.ofFn f

lemma mem_words [DecidableEq κ] {n : ℕ} {w : List κ} : w ∈ words κ n ↔ w.length = n := by
  constructor
  · intro h
    obtain ⟨f, -, rfl⟩ := mem_image.1 h
    simp
  · rintro rfl
    exact mem_image.2 ⟨w.get, mem_univ _, List.ofFn_get w⟩

lemma card_words [DecidableEq κ] (n : ℕ) : (words κ n).card = Fintype.card κ ^ n := by
  rw [words, card_image_of_injective _ List.ofFn_injective]
  simp

/-- **Converse of Kraft's inequality**: any lengths satisfying Kraft's inequality are the codeword
lengths of a code in which no codeword is a prefix of another. -/
theorem exists_prefix_code_of_kraft [Nonempty κ] (l : α → ℕ)
    (hl : ∑ a, (1 / Fintype.card κ : ℝ) ^ l a ≤ 1) :
    ∃ c : α → List κ, (∀ a, (c a).length = l a) ∧ ∀ a b, c a <+: c b → a = b := by
  classical
  have hD : (0 : ℝ) < Fintype.card κ := by exact_mod_cast Fintype.card_pos
  -- choose codewords in order of increasing length
  suffices h : ∀ s : Finset α, ∑ a ∈ s, (1 / Fintype.card κ : ℝ) ^ l a ≤ 1 →
      ∃ c : α → List κ, (∀ a ∈ s, (c a).length = l a) ∧
        ∀ a ∈ s, ∀ b ∈ s, c a <+: c b → a = b by
    obtain ⟨c, h1, h2⟩ := h univ hl
    exact ⟨c, fun a => h1 a (mem_univ a), fun a b => h2 a (mem_univ a) b (mem_univ b)⟩
  intro s
  induction s using Finset.induction_on_max_value l with
  | empty => exact fun _ => ⟨fun _ => [], by simp, by simp⟩
  | insert a s has hmax ih =>
    intro hs
    rw [sum_insert has] at hs
    have hpos : (0 : ℝ) < (1 / Fintype.card κ : ℝ) ^ l a := by positivity
    obtain ⟨c, hlen, hpre⟩ := ih (by linarith)
    -- words of length `l a` having some earlier codeword as a prefix
    let bad : Finset (List κ) := s.biUnion fun i => (words κ (l a - l i)).image (c i ++ ·)
    have hbad : bad.card < (words κ (l a)).card := by
      have h1 : (bad.card : ℝ) ≤ ∑ i ∈ s, (Fintype.card κ : ℝ) ^ (l a - l i) := by
        have : bad.card ≤ ∑ i ∈ s, Fintype.card κ ^ (l a - l i) :=
          card_biUnion_le.trans (sum_le_sum fun i _ => card_image_le.trans (card_words _).le)
        exact_mod_cast this
      have h2 : ∑ i ∈ s, (Fintype.card κ : ℝ) ^ (l a - l i) =
          (Fintype.card κ : ℝ) ^ l a * ∑ i ∈ s, (1 / Fintype.card κ : ℝ) ^ l i := by
        rw [mul_sum]
        refine sum_congr rfl fun i hi => ?_
        rw [pow_sub₀ _ hD.ne' (hmax i hi), one_div, inv_pow]
      have h3 : (bad.card : ℝ) < (Fintype.card κ : ℝ) ^ l a := by
        rw [h2] at h1
        refine h1.trans_lt (mul_lt_of_lt_one_right (by positivity) (by linarith))
      rw [card_words]
      exact_mod_cast h3
    obtain ⟨w, hw, hwbad⟩ := exists_mem_notMem_of_card_lt_card hbad
    rw [mem_words] at hw
    have hnot : ∀ i ∈ s, ¬ c i <+: w := by
      rintro i hi ⟨t, rfl⟩
      refine hwbad (mem_biUnion.2 ⟨i, hi, mem_image.2 ⟨t, mem_words.2 ?_, rfl⟩⟩)
      rw [← hw, List.length_append, hlen i hi]; omega
    have hne : ∀ i ∈ s, i ≠ a := fun i hi h => has (h ▸ hi)
    refine ⟨Function.update c a w, ?_, ?_⟩
    · intro i hi
      rcases mem_insert.1 hi with rfl | hi
      · simpa using hw
      · rw [Function.update_of_ne (hne i hi)]; exact hlen i hi
    · intro i hi j hj hij
      rcases mem_insert.1 hi with rfl | hi' <;> rcases mem_insert.1 hj with rfl | hj'
      · rfl
      · rw [Function.update_self, Function.update_of_ne (hne j hj')] at hij
        have := hij.eq_of_length_le (by rw [hlen j hj', hw]; exact hmax j hj')
        exact absurd (this ▸ List.prefix_refl _) (hnot j hj')
      · rw [Function.update_self, Function.update_of_ne (hne i hi')] at hij
        exact absurd hij (hnot i hi')
      · rw [Function.update_of_ne (hne i hi'), Function.update_of_ne (hne j hj')] at hij
        exact hpre i hi' j hj' hij

/-! ### Achievability -/

/-- **Source coding theorem, achievability part**: some prefix-free code is within one symbol of
the entropy bound. -/
theorem exists_prefix_code_expectedLength_lt (hκ : 1 < Fintype.card κ) {p : α → ℝ}
    (hp : IsPMF p) (hpos : ∀ a, 0 < p a) :
    ∃ c : α → List κ, Function.Injective c ∧ IsPrefixFree (Set.range c) ∧
      expectedLength p c * log (Fintype.card κ) < entropy p + log (Fintype.card κ) := by
  have : Nonempty κ := Fintype.card_pos_iff.1 (by omega)
  have := hp.nonempty
  have hD : (1 : ℝ) < Fintype.card κ := by exact_mod_cast hκ
  have hD0 : (0 : ℝ) < Fintype.card κ := by linarith
  have hlogD : 0 < log (Fintype.card κ) := log_pos hD
  -- Shannon's code lengths
  let l : α → ℕ := fun a => ⌈-log (p a) / log (Fintype.card κ)⌉₊
  have hkraft : ∑ a, (1 / Fintype.card κ : ℝ) ^ l a ≤ 1 := by
    refine (sum_le_sum fun a _ => ?_).trans_eq hp.2
    have h1 : -log (p a) ≤ l a * log (Fintype.card κ) :=
      (div_le_iff₀ hlogD).1 (Nat.le_ceil _)
    rw [← log_le_log_iff (by positivity) (hpos a), log_pow, one_div, log_inv]
    linarith
  obtain ⟨c, hlen, hpre⟩ := exists_prefix_code_of_kraft l hkraft
  refine ⟨c, fun a b h => hpre a b (h ▸ List.prefix_refl _), ?_, ?_⟩
  · rintro _ ⟨a, rfl⟩ _ ⟨b, rfl⟩ h
    rw [hpre a b h]
  · have h1 : ∀ a, p a * (l a * log (Fintype.card κ)) <
        negMulLog (p a) + p a * log (Fintype.card κ) := by
      intro a
      have h2 : (l a : ℝ) < -log (p a) / log (Fintype.card κ) + 1 :=
        Nat.ceil_lt_add_one (div_nonneg (by linarith [log_nonpos (hp.1 a) (hp.le_one a)]) hlogD.le)
      have h3 : (l a : ℝ) * log (Fintype.card κ) < -log (p a) + log (Fintype.card κ) := by
        have := mul_lt_mul_of_pos_right h2 hlogD
        rwa [add_mul, div_mul_cancel₀ _ hlogD.ne', one_mul] at this
      have := mul_lt_mul_of_pos_left h3 (hpos a)
      rw [negMulLog]; linarith
    calc expectedLength p c * log (Fintype.card κ)
        = ∑ a, p a * (l a * log (Fintype.card κ)) := by
          rw [expectedLength, sum_mul]
          exact sum_congr rfl fun a _ => by rw [hlen]; ring
      _ < ∑ a, (negMulLog (p a) + p a * log (Fintype.card κ)) :=
          sum_lt_sum_of_nonempty univ_nonempty fun a _ => h1 a
      _ = _ := by rw [sum_add_distrib, ← sum_mul, hp.2, one_mul, entropy]

/-- Coding blocks of `n` i.i.d. symbols brings the expected length per source symbol within
`1 / n` code symbols of the entropy. -/
theorem exists_block_code (hκ : 1 < Fintype.card κ) {p : α → ℝ} (hp : IsPMF p)
    (hpos : ∀ a, 0 < p a) {n : ℕ} (hn : 0 < n) :
    ∃ c : (Fin n → α) → List κ, Function.Injective c ∧ IsPrefixFree (Set.range c) ∧
      expectedLength (iid p n) c / n * log (Fintype.card κ) <
        entropy p + log (Fintype.card κ) / n := by
  obtain ⟨c, h1, h2, h3⟩ := exists_prefix_code_expectedLength_lt hκ (isPMF_iid hp n)
    fun x => by rw [iid_apply]; exact prod_pos fun i _ => hpos (x i)
  refine ⟨c, h1, h2, ?_⟩
  have hn' : (0 : ℝ) < n := by exact_mod_cast hn
  rw [entropy_iid hp] at h3
  have := div_lt_div_of_pos_right h3 hn'
  rw [add_div, mul_div_cancel_left₀ _ hn'.ne'] at this
  rwa [div_mul_eq_mul_div]

end InfoTheory
