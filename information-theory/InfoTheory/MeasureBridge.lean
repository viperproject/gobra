module

public import InfoTheory.RandomVariable
public import Mathlib.InformationTheory.KullbackLeibler.Basic

/-!
# Connection with Mathlib's measure theory

On a finite alphabet, our real-valued `relEntropy` agrees with Mathlib's `InformationTheory.klDiv`,
and the law of a random variable on an arbitrary probability space is a distribution in our sense.
-/

@[expose] public section

open Finset Real MeasureTheory InformationTheory

namespace InfoTheory

variable {α : Type*} [Fintype α] [MeasurableSpace α] [MeasurableSingletonClass α]

/-- The probability mass function of a measure on a finite type. -/
noncomputable def pmfOf (μ : Measure α) : α → ℝ := fun a => μ.real {a}

lemma isPMF_pmfOf (μ : Measure α) [IsProbabilityMeasure μ] : IsPMF (pmfOf μ) := by
  refine ⟨fun a => measureReal_nonneg, ?_⟩
  simp [pmfOf]

/-- The law of a finitely-valued random variable on any probability space is a distribution. -/
lemma isPMF_pmfOf_map {Ω : Type*} [MeasurableSpace Ω] (μ : Measure Ω) [IsProbabilityMeasure μ]
    {X : Ω → α} (hX : Measurable X) : IsPMF (pmfOf (μ.map X)) := by
  have : IsProbabilityMeasure (μ.map X) :=
    ⟨by rw [Measure.map_apply hX .univ, Set.preimage_univ, measure_univ]⟩
  exact isPMF_pmfOf _

omit [Fintype α] [MeasurableSingletonClass α] in
lemma absCont_pmfOf {μ ν : Measure α} [IsFiniteMeasure μ] [IsFiniteMeasure ν] (h : μ ≪ ν) :
    AbsCont (pmfOf μ) (pmfOf ν) := by
  intro a ha
  rw [pmfOf, measureReal_eq_zero_iff] at ha ⊢
  exact h ha

/-- On a finite alphabet the Radon–Nikodym derivative is the ratio of the mass functions. -/
lemma rnDeriv_apply_mul {μ ν : Measure α} [IsFiniteMeasure μ] [IsFiniteMeasure ν] (h : μ ≪ ν)
    (a : α) : μ.rnDeriv ν a * ν {a} = μ {a} := by
  rw [← Measure.setLIntegral_rnDeriv h {a}, lintegral_singleton]

/-- `relEntropy` agrees with Mathlib's Kullback–Leibler divergence. -/
theorem toReal_klDiv_eq_relEntropy {μ ν : Measure α} [IsProbabilityMeasure μ]
    [IsProbabilityMeasure ν] (h : μ ≪ ν) :
    (klDiv μ ν).toReal = relEntropy (pmfOf μ) (pmfOf ν) := by
  rw [toReal_klDiv_of_measure_eq h (by simp), integral_fintype .of_finite]
  refine sum_congr rfl fun a _ => ?_
  rw [smul_eq_mul]
  by_cases ha : pmfOf ν a = 0
  · have := absCont_pmfOf h a ha
    rw [pmfOf] at this
    simp [pmfOf, this]
  · have h1 := congrArg ENNReal.toReal (rnDeriv_apply_mul h a)
    rw [ENNReal.toReal_mul] at h1
    have h2 : (μ.rnDeriv ν a).toReal = pmfOf μ a / pmfOf ν a := (eq_div_iff ha).2 h1
    rw [llr, h2, pmfOf]

end InfoTheory
