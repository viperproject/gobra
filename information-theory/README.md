# InfoTheory: Shannon information theory in Lean 4

A formalization of finite-alphabet (discrete) information theory on top of
[Mathlib](https://github.com/leanprover-community/mathlib4). It is self-contained and independent
of the Gobra build.

Mathlib already provides the measure-theoretic Kullback–Leibler divergence and the Kraft–McMillan
inequality. This library adds entropy, mutual information, and Shannon's coding theorems.

## Conventions

- A distribution on a finite type `α` is a nonnegative function `p : α → ℝ` with sum one (`IsPMF p`).
- A channel is a function `W : α → β → ℝ` whose rows are distributions (`IsChannel W`).
- Logarithms are natural, so quantities are in **nats**; divide by `log 2` for bits.
- `relEntropy` is real-valued. Where the usual convention would give `D(p‖q) = ∞`, theorems
  instead assume absolute continuity, `AbsCont p q`.

## Main results

| File | Result | Lean name |
|---|---|---|
| `Basic` | Weak law of large numbers (Chebyshev form) | `weak_law` |
| `RelEntropy` | Gibbs' inequality and its equality case | `relEntropy_nonneg`, `relEntropy_eq_zero_iff` |
| | Log-sum inequality | `log_sum_inequality` |
| | Data processing for divergence | `relEntropy_output_le` |
| `Entropy` | `0 ≤ H ≤ log \|α\|`, with equality cases | `entropy_eq_zero_iff`, `entropy_eq_log_card_iff` |
| | Concavity; additivity for product distributions | `concaveOn_entropy`, `entropy_piProd` |
| `RandomVariable` | Chain rules | `chain_rule`, `mutInfo_chain_rule` |
| | Conditioning reduces entropy; subadditivity | `condH_le`, `H_pair_le` |
| | Strong subadditivity | `condMutInfo_nonneg`, `condH_pair_le` |
| | (Conditional) mutual information is zero iff (conditionally) independent | `mutInfo_eq_zero_iff`, `condMutInfo_eq_zero_iff` |
| | Data processing inequality for Markov chains | `data_processing` |
| | Fano's inequality | `fano` |
| `SymbolCode` | Uniquely decodable codes have mean length at least the entropy | `entropy_le_expectedLength` |
| | Converse of Kraft's inequality | `exists_prefix_code_of_kraft` |
| | A prefix-free code within one symbol of the entropy; block version | `exists_prefix_code_expectedLength_lt`, `exists_block_code` |
| `AEP` | Asymptotic equipartition; size of the typical set | `prob_compl_typicalSet_le`, `card_typicalSet_le`, `le_card_typicalSet` |
| | Fixed-length source coding, with strong converse | `source_coding_achievability`, `source_coding_strong_converse` |
| `Capacity` | Channel capacity and bounds | `capacity`, `capacity_le_log_card_input` |
| | Capacity of the binary symmetric and erasure channels | `capacity_bsc`, `capacity_bec` |
| `ChannelCoding` | Feinstein's lemma | `feinstein` |
| | Weak converse | `channel_coding_converse` |
| | **Noisy-channel coding theorem**: `R` is achievable iff `R ≤ capacity W` | `noisy_channel_coding` |
| `MeasureBridge` | `relEntropy` agrees with Mathlib's `klDiv` | `toReal_klDiv_eq_relEntropy` |

## Building

With [elan](https://github.com/leanprover/elan) installed, run in this directory:

```bash
lake exe cache get   # prebuilt Mathlib
lake build           # also runs the axiom check
```

The Lean and Mathlib versions are pinned (`v4.37.1`) in `lean-toolchain` and `lakefile.toml`.

`InfoTheory/AxiomCheck.lean` fails the build if a headline theorem depends on anything beyond
Lean's three standard axioms (in particular on `sorry`).

## Not covered

Continuous alphabets and differential entropy, rate–distortion theory, multi-user channels, and the
strong converse of the channel coding theorem.
