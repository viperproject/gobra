module

public import InfoTheory.Capacity

/-!
# Shannon's noisy-channel coding theorem

For a discrete memoryless channel `W`, a rate `R` is achievable (with vanishing maximal error
probability) if and only if `R ≤ capacity W`.

* Achievability uses Feinstein's greedy one-shot construction together with the weak law of large
  numbers for the information density.
* The converse compares the code with a guess that is independent of the message, via the log-sum
  inequality, and single-letterises the resulting divergence.
-/

@[expose] public section

open Finset Real

namespace InfoTheory

/-- A code with `M` messages: an encoder and a decoder, which may declare failure (`none`). -/
structure Code (A B : Type*) (M : ℕ) where
  /-- The codeword of each message. -/
  enc : Fin M → A
  /-- The decoded message, if any. -/
  dec : B → Option (Fin M)

section OneShot

variable {A B : Type*} [Fintype A] [Fintype B] {M : ℕ}

/-- The probability that message `m` is not decoded correctly over the channel `V`. -/
def errorProb (V : A → B → ℝ) (c : Code A B M) (m : Fin M) : ℝ :=
  1 - ∑ y with c.dec y = some m, V (c.enc m) y

/-- The error probability averaged over uniformly distributed messages. -/
noncomputable def avgError (V : A → B → ℝ) (c : Code A B M) : ℝ :=
  (∑ m, errorProb V c m) / M

omit [Fintype A] in
lemma avgError_le {V : A → B → ℝ} {c : Code A B M} {ε : ℝ} (hM : 0 < M)
    (h : ∀ m, errorProb V c m ≤ ε) : avgError V c ≤ ε := by
  have hM' : (0 : ℝ) < M := by exact_mod_cast hM
  rw [avgError, div_le_iff₀ hM']
  calc ∑ m, errorProb V c m ≤ ∑ _m : Fin M, ε := sum_le_sum fun m _ => h m
    _ = ε * M := by simp [mul_comm]

/-- **Feinstein's lemma.** Let `Q` be the output distribution of `P`. If the event
`V(y|x) ≤ γ Q(y)` has probability at most `ε - M / γ`, there is a code with `M` messages and
maximal error probability at most `ε`. -/
theorem feinstein {P : A → ℝ} {V : A → B → ℝ} (hP : IsPMF P) (hV : IsChannel V) {γ ε : ℝ}
    (hγ : 0 < γ) (M : ℕ)
    (h : ∑ x, P x * ∑ y with V x y ≤ γ * output P V y, V x y + M / γ ≤ ε) :
    ∃ c : Code A B M, (∀ m, errorProb V c m ≤ ε) ∧
      ∑ y with (c.dec y).isSome, output P V y ≤ M / γ := by
  classical
  induction M with
  | zero => exact ⟨⟨Fin.elim0, fun _ => none⟩, fun m => m.elim0, by simp⟩
  | succ M ih =>
    have hstep : ((M + 1 : ℕ) : ℝ) / γ = M / γ + 1 / γ := by push_cast; ring
    have hγ' : 0 < 1 / γ := by positivity
    rw [hstep] at h
    obtain ⟨c, hc, hU⟩ := ih (by linarith)
    -- some input still has a large enough decoding set disjoint from the earlier ones
    obtain ⟨x, hx⟩ : ∃ x, 1 - ε ≤
        ∑ y with ¬ V x y ≤ γ * output P V y ∧ ¬ (c.dec y).isSome, V x y := by
      by_contra hne
      replace hne := fun x => not_le.1 (not_exists.1 hne x)
      have h1 : ∀ x, 1 ≤ ∑ y with V x y ≤ γ * output P V y, V x y + (1 - ε) +
          ∑ y with (c.dec y).isSome, V x y := by
        intro x
        have e1 := (hV x).2
        rw [← sum_filter_add_sum_filter_not univ (fun y => V x y ≤ γ * output P V y),
          ← sum_filter_add_sum_filter_not
            (univ.filter fun y => ¬ V x y ≤ γ * output P V y) (fun y => (c.dec y).isSome),
          filter_filter, filter_filter] at e1
        have e2 : ∑ y with ¬ V x y ≤ γ * output P V y ∧ (c.dec y).isSome, V x y ≤
            ∑ y with (c.dec y).isSome, V x y :=
          sum_le_sum_of_subset_of_nonneg
            (fun y hy => mem_filter.2 ⟨mem_univ y, (mem_filter.1 hy).2.2⟩)
            fun y _ _ => (hV x).1 y
        have e3 := (hne x).le
        linarith
      have h2 : ∑ x, P x * 1 ≤ ∑ x, P x * (∑ y with V x y ≤ γ * output P V y, V x y + (1 - ε) +
          ∑ y with (c.dec y).isSome, V x y) :=
        sum_le_sum fun x _ => mul_le_mul_of_nonneg_left (h1 x) (hP.1 x)
      have h3 : ∑ x, P x * ∑ y with (c.dec y).isSome, V x y =
          ∑ y with (c.dec y).isSome, output P V y := by
        simp only [mul_sum, output]
        rw [sum_comm]
      simp only [mul_add, sum_add_distrib, ← sum_mul, hP.2, h3] at h2
      linarith
    set D : Finset B := {y | ¬ V x y ≤ γ * output P V y ∧ ¬ (c.dec y).isSome} with hD
    have hDmem : ∀ y, y ∈ D ↔ ¬ V x y ≤ γ * output P V y ∧ ¬ (c.dec y).isSome := by simp [hD]
    have hQD : ∑ y ∈ D, output P V y ≤ 1 / γ := by
      rw [le_div_iff₀ hγ, sum_mul]
      refine le_trans (sum_le_sum fun y hy => ?_) ((hV x).sum_le_one D)
      linarith [not_le.1 ((hDmem y).1 hy).1]
    refine ⟨⟨Fin.cons x c.enc, fun y => if y ∈ D then some 0 else (c.dec y).map Fin.succ⟩,
      ?_, ?_⟩
    · intro m
      refine Fin.cases ?_ (fun m => ?_) m
      · have : (univ.filter fun y => (if y ∈ D then some (0 : Fin (M + 1)) else
            (c.dec y).map Fin.succ) = some 0) = D := by
          ext y
          by_cases hy : y ∈ D <;> simp [hy, Fin.succ_ne_zero]
        simp only [errorProb, this, Fin.cons_zero]
        linarith
      · have : (univ.filter fun y => (if y ∈ D then some (0 : Fin (M + 1)) else
            (c.dec y).map Fin.succ) = some m.succ) = univ.filter fun y => c.dec y = some m := by
          ext y
          by_cases hy : y ∈ D
          · have hn : c.dec y = none := by simpa using ((hDmem y).1 hy).2
            simp [hy, hn, (Fin.succ_ne_zero m).symm]
          · simp [hy]
        simp only [errorProb, this, Fin.cons_succ]
        exact hc m
    · have hsub : (univ.filter fun y => ((if y ∈ D then some (0 : Fin (M + 1)) else
            (c.dec y).map Fin.succ)).isSome) ⊆ (univ.filter fun y => (c.dec y).isSome) ∪ D := by
        intro y hy
        by_cases hyD : y ∈ D
        · exact mem_union_right _ hyD
        · refine mem_union_left _ ?_
          simpa [hyD] using hy
      have hQ := (isPMF_output hP hV).1
      calc _ ≤ ∑ y ∈ (univ.filter fun y => (c.dec y).isSome) ∪ D, output P V y :=
            sum_le_sum_of_subset_of_nonneg hsub fun y _ _ => hQ y
        _ ≤ ∑ y with (c.dec y).isSome, output P V y + ∑ y ∈ D, output P V y := by
            rw [← sum_union_inter]
            exact le_add_of_nonneg_right (sum_nonneg fun y _ => hQ y)
        _ ≤ _ := by rw [hstep]; linarith

lemma mul_log_div_anti {x y z : ℝ} (hx : 0 ≤ x) (hy : 0 ≤ y) (hyz : y ≤ z) (h : y = 0 → x = 0) :
    x * log (x / z) ≤ x * log (x / y) := by
  rcases hx.eq_or_lt with rfl | hx
  · simp
  have hy : 0 < y := hy.lt_of_ne fun h0 => hx.ne' (h h0.symm)
  have hz : 0 < z := hy.trans_le hyz
  gcongr

omit [Fintype A] in
/-- **One-shot converse**: any code's rate is limited by the average divergence of its codewords'
output distributions from an arbitrary reference distribution `q`. -/
theorem one_shot_converse {V : A → B → ℝ} (hV : IsChannel V) {q : B → ℝ} (hq : IsPMF q)
    (hM : 0 < M) (c : Code A B M) (hac : ∀ m, AbsCont (V (c.enc m)) q) {ε : ℝ}
    (hε : avgError V c ≤ ε) :
    (1 - ε) * log M - log 2 ≤ ∑ m, uniform (Fin M) m * relEntropy (V (c.enc m)) q := by
  classical
  have hM' : (0 : ℝ) < M := by exact_mod_cast hM
  let a : Fin M × B → ℝ := fun z => V (c.enc z.1) z.2
  let b : Fin M × B → ℝ := fun z => q z.2
  let S : Finset (Fin M × B) := {z | c.dec z.2 = some z.1}
  have ha : ∀ z, 0 ≤ a z := fun z => (hV _).1 _
  have hb : ∀ z, 0 ≤ b z := fun z => hq.1 _
  have hab : ∀ z, b z = 0 → a z = 0 := fun z h => hac _ _ h
  set s := ∑ z ∈ S, a z with hs
  have hsa : s + ∑ z ∈ Sᶜ, a z = M := by
    rw [hs, sum_add_sum_compl, Fintype.sum_prod_type]
    simp [a, (hV _).2]
  have hsum_b : ∑ z ∈ S, b z + ∑ z ∈ Sᶜ, b z = M := by
    rw [sum_add_sum_compl, Fintype.sum_prod_type]
    simp [b, hq.2]
  have hbS : ∑ z ∈ S, b z ≤ 1 := by
    rw [sum_filter, Fintype.sum_prod_type_right, ← hq.2]
    refine sum_le_sum fun y _ => ?_
    rw [← sum_filter]
    simp only [b, sum_const, nsmul_eq_mul]
    refine mul_le_of_le_one_left (hq.1 y) ?_
    have : (univ.filter fun m => c.dec y = some m).card ≤ 1 :=
      card_le_one.2 fun m hm n hn => by
        simp only [mem_filter, mem_univ, true_and] at hm hn
        exact Option.some_injective _ (hm.symm.trans hn)
    exact_mod_cast this
  have hbSc : ∑ z ∈ Sᶜ, b z ≤ M := by linarith [sum_nonneg fun z (_ : z ∈ S) => hb z]
  have hs0 : 0 ≤ s := sum_nonneg fun z _ => ha z
  have hsc0 : 0 ≤ ∑ z ∈ Sᶜ, a z := sum_nonneg fun z _ => ha z
  have hz : ∀ T : Finset (Fin M × B), ∑ z ∈ T, b z = 0 → ∑ z ∈ T, a z = 0 := fun T h =>
    sum_eq_zero fun z hz => hab z ((sum_eq_zero_iff_of_nonneg fun z _ => hb z).1 h z hz)
  -- coarse-grain the divergence to the events "correct" and "incorrect"
  have h1 : s * log (s / 1) ≤ ∑ z ∈ S, a z * log (a z / b z) :=
    (mul_log_div_anti hs0 (sum_nonneg fun z _ => hb z) hbS (hz S)).trans
      (log_sum_inequality (fun z _ => ha z) (fun z _ => hb z) fun z _ => hab z)
  have h2 : (∑ z ∈ Sᶜ, a z) * log ((∑ z ∈ Sᶜ, a z) / M) ≤ ∑ z ∈ Sᶜ, a z * log (a z / b z) :=
    (mul_log_div_anti hsc0 (sum_nonneg fun z _ => hb z) hbSc (hz Sᶜ)).trans
      (log_sum_inequality (fun z _ => ha z) (fun z _ => hb z) fun z _ => hab z)
  have h3 : ∑ z ∈ S, a z * log (a z / b z) + ∑ z ∈ Sᶜ, a z * log (a z / b z) =
      M * ∑ m, uniform (Fin M) m * relEntropy (V (c.enc m)) q := by
    rw [sum_add_sum_compl, Fintype.sum_prod_type, mul_sum]
    refine sum_congr rfl fun m _ => ?_
    simp only [uniform, Fintype.card_fin]
    rw [mul_inv_cancel_left₀ hM'.ne']
    rfl
  have hσ : 1 - ε ≤ s / M := by
    have : ∑ m, errorProb V c m = M - s := by
      simp only [errorProb, sum_sub_distrib]
      rw [hs, sum_filter, Fintype.sum_prod_type]
      simp [a, sum_filter]
    rw [avgError, this, sub_div, div_self hM'.ne'] at hε
    linarith
  set σ := s / M with hσdef
  have hsσ : s = M * σ := by rw [hσdef, mul_div_cancel₀ _ hM'.ne']
  have hcσ : ∑ z ∈ Sᶜ, a z = M * (1 - σ) := by rw [mul_sub, ← hsσ]; linarith
  have e1 : s * log (s / 1) = M * (σ * log M + σ * log σ) := by
    rw [div_one, hsσ]
    by_cases h0 : σ = 0
    · simp [h0]
    · rw [log_mul hM'.ne' h0]; ring
  have e2 : (∑ z ∈ Sᶜ, a z) * log ((∑ z ∈ Sᶜ, a z) / M) = M * ((1 - σ) * log (1 - σ)) := by
    rw [hcσ, mul_div_cancel_left₀ _ hM'.ne', mul_assoc]
  have h4 : σ * log M + σ * log σ + (1 - σ) * log (1 - σ) ≤
      ∑ m, uniform (Fin M) m * relEntropy (V (c.enc m)) q := by
    refine le_of_mul_le_mul_left ?_ hM'
    rw [← h3, mul_add, ← e1, ← e2]
    exact add_le_add h1 h2
  have h5 : binEntropy σ ≤ log 2 := binEntropy_le_log_two
  rw [binEntropy_eq_negMulLog_add_negMulLog_one_sub, negMulLog, negMulLog] at h5
  have h6 : (1 - ε) * log M ≤ σ * log M :=
    mul_le_mul_of_nonneg_right hσ (log_nonneg (by exact_mod_cast hM))
  linarith

end OneShot

section Memoryless

variable {α β : Type*} [Fintype α] [Fintype β] {P : α → ℝ} {W : α → β → ℝ}

/-- `n` independent uses of the channel `W`. -/
def channelPow (W : α → β → ℝ) (n : ℕ) : (Fin n → α) → (Fin n → β) → ℝ :=
  fun x => piProd fun i => W (x i)

omit [Fintype α] in
lemma isChannel_channelPow (hW : IsChannel W) (n : ℕ) : IsChannel (channelPow W n) :=
  fun x => isPMF_piProd fun i => hW (x i)

omit [Fintype β] in
lemma output_iid (P : α → ℝ) (W : α → β → ℝ) (n : ℕ) :
    output (iid P n) (channelPow W n) = iid (output P W) n := by
  funext y
  exact sum_piProd_mul_prod (fun _ : Fin n => P) fun i a => W a (y i)

/-- **Weak converse**: `(1 - ε) log M ≤ n C + log 2` for every code of length `n` with `M`
messages and average error probability at most `ε`. -/
theorem channel_coding_converse (hW : IsChannel W) {n M : ℕ} (hM : 0 < M)
    (c : Code (Fin n → α) (Fin n → β) M) {ε : ℝ} (hε : avgError (channelPow W n) c ≤ ε) :
    (1 - ε) * log M ≤ n * capacity W + log 2 := by
  classical
  have : Nonempty (Fin M) := ⟨⟨0, hM⟩⟩
  have hu : IsPMF (uniform (Fin M)) := isPMF_uniform
  have hu0 : ∀ m : Fin M, uniform (Fin M) m ≠ 0 := fun m => by
    simp [uniform, hM.ne']
  -- the distribution of the `i`-th input symbol for a uniformly random message
  let Pi : Fin n → α → ℝ := fun i => law (uniform (Fin M)) fun m => c.enc m i
  have hPi : ∀ i, IsPMF (Pi i) := fun i => isPMF_law hu _
  have hac : ∀ m i, AbsCont (W (c.enc m i)) (output (Pi i) W) := fun m i =>
    absCont_output (hPi i) hW (law_apply_ne_zero hu (fun m => c.enc m i) (hu0 m))
  have hD : ∀ m, relEntropy (channelPow W n (c.enc m)) (piProd fun i => output (Pi i) W) =
      ∑ i, relEntropy (W (c.enc m i)) (output (Pi i) W) := fun m =>
    relEntropy_piProd (fun i => hW _) (hac m)
  have hacn : ∀ m, AbsCont (channelPow W n (c.enc m)) (piProd fun i => output (Pi i) W) := by
    intro m y hy
    obtain ⟨i, hi, h0⟩ := prod_eq_zero_iff.1 hy
    exact prod_eq_zero hi (hac m i _ h0)
  have h := one_shot_converse (isChannel_channelPow hW n)
    (isPMF_piProd fun i => isPMF_output (hPi i) hW) hM c hacn hε
  have h2 : ∑ m, uniform (Fin M) m *
      relEntropy (channelPow W n (c.enc m)) (piProd fun i => output (Pi i) W) ≤
        n * capacity W := by
    simp only [hD, mul_sum]
    rw [sum_comm]
    calc _ = ∑ i, channelInfo (Pi i) W := sum_congr rfl fun i _ =>
          (sum_law_mul (uniform (Fin M)) (fun m => c.enc m i)
            fun a => relEntropy (W a) (output (Pi i) W)).symm
      _ ≤ ∑ _i : Fin n, capacity W :=
          sum_le_sum fun i _ => channelInfo_le_capacity (hPi i) hW
      _ = n * capacity W := by simp
  linarith

/-- The information density `log (W(b|a) / Q(b))`. -/
noncomputable def infoDensity (P : α → ℝ) (W : α → β → ℝ) : α × β → ℝ :=
  fun z => log (W z.1 z.2 / output P W z.2)

lemma expect_infoDensity (P : α → ℝ) (W : α → β → ℝ) :
    expect (joint P W) (infoDensity P W) = channelInfo P W := by
  rw [expect, Fintype.sum_prod_type, channelInfo]
  refine sum_congr rfl fun a _ => ?_
  rw [relEntropy, mul_sum]
  exact sum_congr rfl fun b _ => mul_assoc _ _ _

/-- By the law of large numbers, the likelihood ratio between the true output and the output
distribution is rarely below `exp (n (I - δ))`. -/
lemma prob_infoDensity_le (hP : IsPMF P) (hW : IsChannel W) {n : ℕ} (hn : 0 < n) {δ : ℝ}
    (hδ : 0 < δ) :
    ∑ x, iid P n x * ∑ y with channelPow W n x y ≤ exp (n * (channelInfo P W - δ)) *
        output (iid P n) (channelPow W n) y, channelPow W n x y ≤
      variance (joint P W) (infoDensity P W) / (n * δ ^ 2) := by
  classical
  have hj := isPMF_joint hP hW
  refine le_trans ?_ (weak_law hj (infoDensity P W) hn hδ)
  rw [output_iid]
  simp only [sum_filter, mul_sum]
  rw [← Fintype.sum_prod_type' fun x y => iid P n x *
    if channelPow W n x y ≤ exp (n * (channelInfo P W - δ)) * iid (output P W) n y
      then channelPow W n x y else 0]
  let e : (Fin n → α × β) ≃ (Fin n → α) × (Fin n → β) :=
    ⟨fun z => (fun i => (z i).1, fun i => (z i).2), fun w i => (w.1 i, w.2 i),
      fun _ => rfl, fun _ => rfl⟩
  rw [← e.sum_comp]
  refine sum_le_sum fun z _ => ?_
  have hz : iid P n (e z).1 * channelPow W n (e z).1 (e z).2 = iid (joint P W) n z := by
    simp only [iid_apply, joint, prod_mul_distrib]; rfl
  have hz0 : 0 ≤ iid (joint P W) n z := (isPMF_iid hj n).1 z
  rw [mul_ite, mul_zero, hz]
  split_ifs with h1 h2 h2
  · exact le_rfl
  · refine le_of_eq ?_
    by_contra hne
    refine h2 ?_
    rw [iid_apply] at hne
    have hji : ∀ i, joint P W (z i) ≠ 0 := fun i => (prod_ne_zero_iff.1 hne) i (mem_univ i)
    have hWi : ∀ i, W (z i).1 (z i).2 ≠ 0 := fun i => right_ne_zero_of_mul (hji i)
    have hQi : ∀ i, output P W (z i).2 ≠ 0 := fun i h =>
      hji i (eq_zero_of_output_eq_zero hP hW h (z i).1)
    have hWe : channelPow W n (e z).1 (e z).2 = ∏ i, W (z i).1 (z i).2 := rfl
    have hQe : iid (output P W) n (e z).2 = ∏ i, output P W (z i).2 := rfl
    have hWn : 0 < channelPow W n (e z).1 (e z).2 :=
      hWe ▸ prod_pos fun i _ => ((hW _).1 _).lt_of_ne (hWi i).symm
    have hQn : 0 < iid (output P W) n (e z).2 :=
      hQe ▸ prod_pos fun i _ => ((isPMF_output hP hW).1 _).lt_of_ne (hQi i).symm
    have hsum : ∑ i, infoDensity P W (z i) =
        log (channelPow W n (e z).1 (e z).2) - log (iid (output P W) n (e z).2) := by
      have l1 : log (channelPow W n (e z).1 (e z).2) = ∑ i, log (W (z i).1 (z i).2) :=
        hWe ▸ log_prod fun i _ => hWi i
      have l2 : log (iid (output P W) n (e z).2) = ∑ i, log (output P W (z i).2) :=
        hQe ▸ log_prod fun i _ => hQi i
      rw [l1, l2, ← sum_sub_distrib]
      exact sum_congr rfl fun i _ => log_div (hWi i) (hQi i)
    have hle := log_le_log hWn h1
    rw [log_mul (exp_pos _).ne' hQn.ne', log_exp] at hle
    rw [expect_infoDensity, le_abs, hsum]
    right
    linarith
  · exact hz0
  · exact le_rfl

/-- **Achievability**: below capacity there are codes with at least `exp (n R)` messages and
arbitrarily small maximal error probability, for all large `n`. -/
theorem channel_coding_achievability [Nonempty α] (hW : IsChannel W) {R ε : ℝ}
    (hR : R < capacity W) (hε : 0 < ε) :
    ∃ N : ℕ, ∀ n ≥ N, ∃ (M : ℕ) (c : Code (Fin n → α) (Fin n → β) M),
      exp (n * R) ≤ M ∧ ∀ m, errorProb (channelPow W n) c m ≤ ε := by
  -- it suffices to treat nonnegative rates
  wlog hR0 : 0 ≤ R generalizing R
  · rcases (capacity_nonneg hW).eq_or_lt with h0 | hpos
    · -- zero capacity: a single message suffices
      obtain ⟨b⟩ := (hW (Classical.arbitrary α)).nonempty
      refine ⟨0, fun n _ => ⟨1, ⟨fun _ _ => Classical.arbitrary α, fun _ => some 0⟩, ?_, ?_⟩⟩
      · rw [Nat.cast_one, exp_le_one_iff]
        exact mul_nonpos_of_nonneg_of_nonpos n.cast_nonneg (not_le.1 hR0).le
      · intro m
        have := (isChannel_channelPow hW n fun _ => Classical.arbitrary α).2
        simp [errorProb, Subsingleton.elim m 0, this, hε.le]
    · obtain ⟨N, hN⟩ := this hpos le_rfl
      refine ⟨N, fun n hn => ?_⟩
      obtain ⟨M, c, h1, h2⟩ := hN n hn
      refine ⟨M, c, le_trans (exp_le_exp.2 ?_) h1, h2⟩
      exact mul_le_mul_of_nonneg_left (not_le.1 hR0).le n.cast_nonneg
  obtain ⟨_, ⟨P, hP, rfl⟩, hPR⟩ := exists_lt_of_lt_csSup (nonempty_channelInfo W) hR
  dsimp only at hPR
  set δ := (channelInfo P W - R) / 2 with hδdef
  have hδ : 0 < δ := by rw [hδdef]; linarith
  obtain ⟨N₁, hN0, hN₁⟩ :=
    exists_forall_div_le (variance (joint P W) (infoDensity P W)) hδ (half_pos hε)
  obtain ⟨N₂, hN₂⟩ := exists_nat_ge (-log (ε / 4) / δ)
  refine ⟨max N₁ N₂, fun n hn => ?_⟩
  have hn₁ : N₁ ≤ n := (le_max_left _ _).trans hn
  have hn₂ : (N₂ : ℝ) ≤ n := by exact_mod_cast (le_max_right _ _).trans hn
  have h1 := (prob_infoDensity_le hP hW (hN0.trans_le hn₁) hδ).trans (hN₁ n hn₁)
  have hMle : ((⌈exp (n * R)⌉₊ : ℕ) : ℝ) ≤ 2 * exp (n * R) := by
    have h2 := (Nat.ceil_lt_add_one (exp_pos (n * R)).le).le
    have h3 : 1 ≤ exp (n * R) := one_le_exp (mul_nonneg n.cast_nonneg hR0)
    linarith
  have h2 : (⌈exp (n * R)⌉₊ : ℝ) / exp (n * (channelInfo P W - δ)) ≤ ε / 2 := by
    rw [div_le_iff₀ (exp_pos _)]
    have h3 : exp (n * R) = exp (-(n * δ)) * exp (n * (channelInfo P W - δ)) := by
      rw [← exp_add, hδdef]; congr 1; ring
    have h4 : exp (-(n * δ)) ≤ ε / 4 := by
      rw [← le_log_iff_exp_le (by positivity)]
      have : -log (ε / 4) ≤ n * δ := (div_le_iff₀ hδ).1 (hN₂.trans hn₂)
      linarith
    have h5 := mul_le_mul_of_nonneg_right h4 (exp_pos (n * (channelInfo P W - δ))).le
    rw [← h3] at h5
    linarith
  obtain ⟨c, hc, -⟩ := feinstein (isPMF_iid hP n) (isChannel_channelPow hW n)
    (exp_pos (n * (channelInfo P W - δ))) ⌈exp (n * R)⌉₊ (ε := ε) (by linarith)
  exact ⟨_, c, Nat.le_ceil _, hc⟩

/-- A rate `R` (nats per channel use) is achievable if for every `δ, ε > 0`, all sufficiently long
block lengths admit codes of rate at least `R - δ` with maximal error probability at most `ε`. -/
def Achievable (W : α → β → ℝ) (R : ℝ) : Prop :=
  ∀ δ > 0, ∀ ε > 0, ∃ N : ℕ, ∀ n ≥ N, ∃ (M : ℕ) (c : Code (Fin n → α) (Fin n → β) M),
    exp (n * (R - δ)) ≤ M ∧ ∀ m, errorProb (channelPow W n) c m ≤ ε

/-- **Shannon's noisy-channel coding theorem**: the achievable rates of a discrete memoryless
channel are exactly those not exceeding its capacity. -/
theorem noisy_channel_coding [Nonempty α] (hW : IsChannel W) (R : ℝ) :
    Achievable W R ↔ R ≤ capacity W := by
  constructor
  · intro h
    by_contra hlt
    push Not at hlt
    have hC := capacity_nonneg hW
    set C := capacity W with hCdef
    set δ := (R - C) / 2 with hδdef
    have hδ : 0 < δ := by rw [hδdef]; linarith
    have hCδ : 0 < C + δ := by linarith
    set ε := δ / (2 * (C + δ)) with hεdef
    have hε : 0 < ε := by positivity
    have hεmul : ε * (C + δ) = δ / 2 := by rw [hεdef]; field_simp
    have hε1 : ε ≤ 1 := by
      rw [hεdef, div_le_one (by positivity)]; linarith
    obtain ⟨N, hN⟩ := h δ hδ ε hε
    obtain ⟨K, hK⟩ := exists_nat_gt (log 2 / (δ / 2))
    obtain ⟨n, hnN, hnK⟩ : ∃ n, N ≤ n ∧ K ≤ n := ⟨max N K, le_max_left _ _, le_max_right _ _⟩
    obtain ⟨M, c, hM, herr⟩ := hN n hnN
    replace hnK : (K : ℝ) ≤ n := by exact_mod_cast hnK
    have hMpos : (0 : ℝ) < M := (exp_pos _).trans_le hM
    have hM0 : 0 < M := by exact_mod_cast hMpos
    have h1 := channel_coding_converse hW hM0 c (avgError_le hM0 herr)
    have h2 : n * (C + δ) ≤ log M := by
      rw [le_log_iff_exp_le hMpos]
      convert hM using 3
      rw [hδdef]; ring
    have h3 := mul_le_mul_of_nonneg_left h2 (sub_nonneg.2 hε1)
    have h4 : (1 - ε) * (n * (C + δ)) = n * C + n * (δ / 2) := by
      linear_combination (-(n : ℝ)) * hεmul
    have h5 : log 2 < n * (δ / 2) := by
      rw [div_lt_iff₀ (by positivity)] at hK
      exact hK.trans_le (mul_le_mul_of_nonneg_right hnK (by positivity))
    linarith
  · intro h δ hδ ε hε
    exact channel_coding_achievability hW (by linarith) hε

end Memoryless

end InfoTheory
