module

public import InfoTheory.RandomVariable

/-!
# Channel capacity

The capacity of a discrete memoryless channel `W : α → β → ℝ` is the supremum over input
distributions of the mutual information between input and output. The capacities of the binary
symmetric and binary erasure channels are computed as examples.
-/

@[expose] public section

open Finset Real

namespace InfoTheory

variable {α β : Type*} [Fintype α] [Fintype β] {P : α → ℝ} {W : α → β → ℝ}

/-- Mutual information between the input and output of `W` under input distribution `P`. -/
noncomputable def channelInfo (P : α → ℝ) (W : α → β → ℝ) : ℝ :=
  ∑ a, P a * relEntropy (W a) (output P W)

/-- The capacity of a channel, in nats per use. -/
noncomputable def capacity (W : α → β → ℝ) : ℝ :=
  sSup ((fun P => channelInfo P W) '' {P | IsPMF P})

/-- The joint distribution of input and output. -/
def joint (P : α → ℝ) (W : α → β → ℝ) : α × β → ℝ := fun z => P z.1 * W z.1 z.2

lemma isPMF_joint (hP : IsPMF P) (hW : IsChannel W) : IsPMF (joint P W) := by
  refine ⟨fun z => mul_nonneg (hP.1 _) ((hW _).1 _), ?_⟩
  simp [joint, Fintype.sum_prod_type, ← mul_sum, (hW _).2, hP.2]

lemma absCont_output (hP : IsPMF P) (hW : IsChannel W) {a : α} (ha : P a ≠ 0) :
    AbsCont (W a) (output P W) := fun _ hb =>
  (mul_eq_zero.1 (eq_zero_of_output_eq_zero hP hW hb a)).resolve_left ha

/-- `channelInfo` is the mutual information of input and output in the sense of `mutInfo`. -/
theorem channelInfo_eq_mutInfo [DecidableEq α] [DecidableEq β] (hW : IsChannel W) :
    channelInfo P W = mutInfo (joint P W) Prod.fst Prod.snd := by
  have h1 : law (joint P W) Prod.fst = P := by
    funext a
    simp [law, sum_filter, Fintype.sum_prod_type, joint, ← mul_sum, (hW _).2]
  have h2 : law (joint P W) Prod.snd = output P W := by
    funext b
    simp [law, sum_filter, Fintype.sum_prod_type, joint, output]
  have h3 : (law (joint P W) fun z => (z.1, z.2)) = joint P W := by
    funext z
    simp [law, sum_filter]
  rw [mutInfo, h1, h2, h3, relEntropy, Fintype.sum_prod_type]
  refine sum_congr rfl fun a _ => ?_
  rw [relEntropy, mul_sum]
  refine sum_congr rfl fun b _ => ?_
  by_cases ha : P a = 0
  · simp [joint, ha]
  · simp only [joint]
    rw [mul_div_mul_left _ _ ha, mul_assoc]

/-- `I(X ; Y) = H(Y) - H(Y | X)` for a channel. -/
theorem channelInfo_eq (hP : IsPMF P) (hW : IsChannel W) :
    channelInfo P W = entropy (output P W) - ∑ a, P a * entropy (W a) := by
  have h1 : entropy (output P W) = ∑ a, ∑ b, P a * W a b * -log (output P W b) := by
    rw [entropy_eq_expect, expect, sum_comm]
    exact sum_congr rfl fun b _ => by rw [← sum_mul]; rfl
  rw [h1, channelInfo, ← sum_sub_distrib]
  refine sum_congr rfl fun a _ => ?_
  rw [relEntropy, entropy, mul_sum, mul_sum, ← sum_sub_distrib]
  refine sum_congr rfl fun b _ => ?_
  by_cases ha : P a = 0
  · simp [ha]
  by_cases hb : W a b = 0
  · simp [hb]
  rw [log_div hb fun h => hb (absCont_output hP hW ha b h), negMulLog]
  ring

theorem channelInfo_nonneg (hP : IsPMF P) (hW : IsChannel W) : 0 ≤ channelInfo P W := by
  refine sum_nonneg fun a _ => ?_
  by_cases ha : P a = 0
  · simp [ha]
  · exact mul_nonneg (hP.1 a)
      (relEntropy_nonneg (hW a) (isPMF_output hP hW) (absCont_output hP hW ha))

theorem channelInfo_le_log_card (hP : IsPMF P) (hW : IsChannel W) :
    channelInfo P W ≤ log (Fintype.card β) := by
  have h1 : 0 ≤ ∑ a, P a * entropy (W a) :=
    sum_nonneg fun a _ => mul_nonneg (hP.1 a) (entropy_nonneg (hW a))
  linarith [channelInfo_eq hP hW, entropy_le_log_card (isPMF_output hP hW)]

lemma bddAbove_channelInfo (hW : IsChannel W) :
    BddAbove ((fun P => channelInfo P W) '' {P | IsPMF P}) :=
  ⟨log (Fintype.card β), by rintro _ ⟨P, hP, rfl⟩; exact channelInfo_le_log_card hP hW⟩

lemma channelInfo_le_capacity (hP : IsPMF P) (hW : IsChannel W) :
    channelInfo P W ≤ capacity W :=
  le_csSup (bddAbove_channelInfo hW) ⟨P, hP, rfl⟩

lemma nonempty_channelInfo [Nonempty α] (W : α → β → ℝ) :
    ((fun P => channelInfo P W) '' {P | IsPMF P}).Nonempty :=
  ⟨_, uniform α, isPMF_uniform, rfl⟩

theorem capacity_nonneg [Nonempty α] (hW : IsChannel W) : 0 ≤ capacity W :=
  (channelInfo_nonneg isPMF_uniform hW).trans (channelInfo_le_capacity isPMF_uniform hW)

theorem capacity_le_log_card_output [Nonempty α] (hW : IsChannel W) :
    capacity W ≤ log (Fintype.card β) :=
  csSup_le (nonempty_channelInfo W) <| by
    rintro _ ⟨P, hP, rfl⟩; exact channelInfo_le_log_card hP hW

theorem capacity_le_log_card_input [Nonempty α] (hW : IsChannel W) :
    capacity W ≤ log (Fintype.card α) := by
  classical
  refine csSup_le (nonempty_channelInfo W) ?_
  rintro _ ⟨P, hP, rfl⟩
  dsimp only
  rw [channelInfo_eq_mutInfo hW]
  have hj := isPMF_joint hP hW
  exact (mutInfo_le_H hj _ _).trans (H_le_log_card hj _)

/-- **Compensation identity**: replacing the true output distribution by `q` costs
`D(output ‖ q)`. -/
theorem sum_relEntropy_eq (hP : IsPMF P) (hW : IsChannel W) {q : β → ℝ}
    (hq : ∀ a, AbsCont (W a) q) :
    ∑ a, P a * relEntropy (W a) q = channelInfo P W + relEntropy (output P W) q := by
  have h1 : relEntropy (output P W) q =
      ∑ a, ∑ b, P a * W a b * log (output P W b / q b) := by
    rw [relEntropy, sum_comm]
    exact sum_congr rfl fun b _ => by rw [← sum_mul]; rfl
  rw [h1, channelInfo, ← sum_add_distrib]
  refine sum_congr rfl fun a _ => ?_
  rw [relEntropy, relEntropy, mul_sum, mul_sum, ← sum_add_distrib]
  refine sum_congr rfl fun b _ => ?_
  by_cases ha : P a = 0
  · simp [ha]
  by_cases hb : W a b = 0
  · simp [hb]
  have h2 : output P W b ≠ 0 := fun h => hb (absCont_output hP hW ha b h)
  have h3 : q b ≠ 0 := fun h => hb (hq a b h)
  rw [log_div hb h2, log_div hb h3, log_div h2 h3]
  ring

/-- Any output distribution `q` gives an upper bound on capacity. -/
theorem capacity_le_of_relEntropy_le [Nonempty α] (hW : IsChannel W) {q : β → ℝ} (hqP : IsPMF q)
    (hq : ∀ a, AbsCont (W a) q) {C : ℝ} (h : ∀ a, relEntropy (W a) q ≤ C) : capacity W ≤ C := by
  refine csSup_le (nonempty_channelInfo W) ?_
  rintro _ ⟨P, hP, rfl⟩
  have h1 : AbsCont (output P W) q := fun b hb =>
    sum_eq_zero fun a _ => by rw [hq a b hb, mul_zero]
  have h2 : ∑ a, P a * relEntropy (W a) q ≤ C := by
    calc _ ≤ ∑ a, P a * C := sum_le_sum fun a _ => mul_le_mul_of_nonneg_left (h a) (hP.1 a)
      _ = C := by rw [← sum_mul, hP.2, one_mul]
  linarith [sum_relEntropy_eq hP hW hq, relEntropy_nonneg (isPMF_output hP hW) hqP h1]

/-- **Sufficient optimality condition**: if all inputs are equally far (at distance `C`) from the
output distribution of `P`, then `P` achieves capacity and the capacity is `C`. -/
theorem capacity_eq_of_relEntropy_eq [Nonempty α] (hP : IsPMF P) (hW : IsChannel W)
    (hac : ∀ a, AbsCont (W a) (output P W)) {C : ℝ}
    (h : ∀ a, relEntropy (W a) (output P W) = C) : capacity W = C := by
  refine le_antisymm
    (capacity_le_of_relEntropy_le hW (isPMF_output hP hW) hac fun a => (h a).le) ?_
  have h1 : channelInfo P W = C := by simp only [channelInfo, h, ← sum_mul, hP.2, one_mul]
  exact h1 ▸ channelInfo_le_capacity hP hW

/-! ### Examples -/

/-- The binary symmetric channel with crossover probability `e`. -/
def bsc (e : ℝ) : Bool → Bool → ℝ := fun a b => if a = b then 1 - e else e

lemma isChannel_bsc {e : ℝ} (h0 : 0 ≤ e) (h1 : e ≤ 1) : IsChannel (bsc e) := by
  intro a
  refine ⟨fun b => ?_, ?_⟩
  · unfold bsc; split_ifs <;> linarith
  · cases a <;> simp [bsc]

/-- The capacity of the binary symmetric channel is `log 2 - h(e)`, i.e. `1 - h₂(e)` bits. -/
theorem capacity_bsc {e : ℝ} (h0 : 0 ≤ e) (h1 : e ≤ 1) :
    capacity (bsc e) = log 2 - binEntropy e := by
  have hout : output (uniform Bool) (bsc e) = uniform Bool := by
    funext b
    cases b <;> simp [output, uniform, bsc] <;> ring
  refine capacity_eq_of_relEntropy_eq isPMF_uniform (isChannel_bsc h0 h1) ?_ fun a => ?_
  · rw [hout]; exact fun a => absCont_uniform _
  · have h2 := entropy_eq_log_card_sub (isChannel_bsc h0 h1 a)
    have h3 : entropy (bsc e a) = binEntropy e := by
      rw [binEntropy_eq_negMulLog_add_negMulLog_one_sub]
      cases a <;> simp [entropy, bsc, add_comm]
    rw [hout]
    simp only [Fintype.card_bool, Nat.cast_ofNat] at h2
    linarith

/-- The binary erasure channel with erasure probability `e`; `none` is the erasure symbol. -/
def bec (e : ℝ) : Bool → Option Bool → ℝ
  | _, none => e
  | a, some b => if a = b then 1 - e else 0

lemma isChannel_bec {e : ℝ} (h0 : 0 ≤ e) (h1 : e ≤ 1) : IsChannel (bec e) := by
  intro a
  refine ⟨?_, ?_⟩
  · rintro (_ | b)
    · exact h0
    · simp only [bec]; split_ifs <;> linarith
  · cases a <;> simp [bec, Fintype.sum_option]

/-- The capacity of the binary erasure channel is `(1 - e) log 2`, i.e. `1 - e` bits. -/
theorem capacity_bec {e : ℝ} (h0 : 0 ≤ e) (h1 : e ≤ 1) :
    capacity (bec e) = (1 - e) * log 2 := by
  have hn : output (uniform Bool) (bec e) none = e := by
    simp [output, uniform, bec]
  have hs : ∀ b, output (uniform Bool) (bec e) (some b) = (1 - e) / 2 := by
    intro b
    cases b <;> simp [output, uniform, bec] <;> ring
  refine capacity_eq_of_relEntropy_eq isPMF_uniform (isChannel_bec h0 h1) ?_ fun a => ?_
  · rintro a (_ | b) h
    · rw [hn] at h; exact h
    · rw [hs] at h
      simp only [bec]; split_ifs <;> linarith
  · have h2 : (1 - e) * log ((1 - e) / ((1 - e) / 2)) = (1 - e) * log 2 := by
      by_cases h : 1 - e = 0
      · simp [h]
      · congr 2; field_simp
    rw [relEntropy, Fintype.sum_option, hn]
    simp only [hs]
    cases a <;> simp [bec, h2]

end InfoTheory
