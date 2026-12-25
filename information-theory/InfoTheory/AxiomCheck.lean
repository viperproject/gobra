import InfoTheory.AEP
import InfoTheory.ChannelCoding
import InfoTheory.MeasureBridge
import InfoTheory.SymbolCode

/-!
# Axiom check

Elaborating this file fails if any headline theorem depends on axioms other than Lean's standard
three; in particular it fails if one of them depends on `sorry`.
-/

open Lean Elab Command in
/-- `#assert_standard_axioms foo bar` fails unless each constant uses only standard axioms. -/
elab "#assert_standard_axioms " ids:ident+ : command => do
  for id in ids do
    let name ← liftCoreM <| realizeGlobalConstNoOverloadWithInfo id
    for ax in ← liftCoreM <| collectAxioms name do
      unless ax ∈ [``propext, ``Classical.choice, ``Quot.sound] do
        throwErrorAt id "{name} depends on the non-standard axiom {ax}"

open InfoTheory

#assert_standard_axioms weak_law
  relEntropy_nonneg relEntropy_eq_zero_iff log_sum_inequality relEntropy_output_le
  entropy_eq_zero_iff entropy_eq_log_card_iff concaveOn_entropy entropy_piProd
  chain_rule mutInfo_chain_rule condH_le H_pair_le condMutInfo_nonneg condH_pair_le
  mutInfo_eq_zero_iff condMutInfo_eq_zero_iff data_processing fano
  entropy_le_expectedLength exists_prefix_code_of_kraft exists_prefix_code_expectedLength_lt
  exists_block_code
  prob_compl_typicalSet_le card_typicalSet_le le_card_typicalSet
  source_coding_achievability source_coding_strong_converse
  capacity_le_log_card_input channelInfo_eq_mutInfo capacity_bsc capacity_bec
  feinstein channel_coding_converse noisy_channel_coding
  toReal_klDiv_eq_relEntropy
