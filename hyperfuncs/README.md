# Hyperfunctions for Viper

A [Viper](https://www.pm.inf.ethz.ch/research/viper.html) plugin that adds **hyperfunctions** to Viper's
information-flow (SIF) plugin. It supports branches on secrets.

```viper
hyperfunction NonInterf(input: Int, output: Int): Bool
{ low(input) ==> low(output) }

method Abs(x: Int) returns (res: Int)
  ensures NonInterf(x, res)
{
  res := x
  if (x < 0) { res := -x }   // a branch on a secret
}
```

## Language

Relational assertions relate k executions, numbered `0 … k-1`. This plugin's product relates k = 2.

| construct | meaning |
|---|---|
| `hyperfunction H(x: T, ...): R requires P ensures Q { E }` | a function over the executions; each parameter has a value per execution, the result one value for all |
| `rel(e, i)` | `e` in execution `i`; defined only if `active(i)` |
| `low(e)` | `e` has the same value in all active executions |
| `active(i)` | execution `i` is active here |
| `lowEvent` | all executions reach this point, or none does |
| `forall i: Exec :: E`, `exists i: Exec :: E` | quantifiers over the executions, unrolled |
| `Exec` | execution identifiers, for hyperfunction parameters and quantified variables; arguments may be literals `0 … k-1`; only `==` and `!=` |

- **Lifting:** a boolean assertion that may differ between executions must hold in each active execution.
- Hyperfunctions may be abstract, recursive (with `decreases`), read the heap, have postconditions, and call other
  hyperfunctions.

### Secret control flow

With branches and loops on secrets, an execution may be *inactive* at a program point.

- `rel(e, i)` is **partial**: it needs `active(i)`. Errors read "Assertion active(i) might not hold".
- `low` relates the active executions, so it is total.
- **Activity is explicit.** A hyperfunction that reads an execution requires that it is active:

  ```viper
  hyperfunction Agree(x: Int, i: Exec, j: Exec): Bool
    requires active(i) && active(j)
  { rel(x, i) == rel(x, j) }
  ```

  The activity precondition comes first: preconditions are checked in order.
- **No implicit guards.** Methods are verified for every activation. A contract that uses a partial hyperfunction
  requires `AllActive()`, or guards it: `AllActive() ==> Dist(x) <= 1`.
- Relational atoms are evaluated in each active execution. (The SIF plugin evaluates them only where all executions
  are active, so there `!low(x)` holds vacuously where one is inactive.)

### Static rules

Violations are consistency errors.

- **One value for all executions** ([Multiplicity.scala](src/main/scala/viper/hyperfuncs/Multiplicity.scala)):
  - `low`, `rel`, `active`, `lowEvent` and hyperfunction calls have one value.
  - Variables have a value per execution, except bound variables and `Exec` variables.
  - Heap reads, permissions, `old` and calls of ordinary functions have a value per execution.
  - Anything else has one value if its parts have.
- A non-boolean hyperfunction body has one value. Use `rel(e, i)` for a value that may differ. Boolean bodies are
  lifted.
- In a quantifier with `low`, `rel`, `active` or a hyperfunction call, everything outside of these has one value.
  Example: `forall i: Int :: 0 <= i && i < rel(|s|, 0) ==> low(s[i])`. Quantifiers over `Exec` only are exempt.
- Relational constructs appear only in hyperfunctions, method contracts, loop invariants, `assert`, `assume`,
  `inhale`, `exhale`, predicate bodies and `if` conditions. Not in ordinary functions, domains, other statements, or
  `while` conditions.
- The argument of `low` and `rel` contains no relational construct.
- `Exec` is only for hyperfunction parameters and quantified variables. Executions passed to `rel`, `active` and
  `Exec` parameters are literals or `Exec` variables.
- `lowEvent` is not allowed in hyperfunctions. Triggers contain no relational constructs other than `rel`.

## Implementation

| file | what |
|---|---|
| [HyperfuncsPlugin.scala](src/main/scala/viper/hyperfuncs/HyperfuncsPlugin.scala) | syntax and pipeline; `hyperfunction` becomes a function annotated `@hf()`, so Viper checks it like any function |
| [HyperfuncsChecks.scala](src/main/scala/viper/hyperfuncs/HyperfuncsChecks.scala) | the static rules |
| [Multiplicity.scala](src/main/scala/viper/hyperfuncs/Multiplicity.scala) | which expressions are relational, and which have one value |
| [HyperfuncsPreprocessing.scala](src/main/scala/viper/hyperfuncs/HyperfuncsPreprocessing.scala) | inlines relational `let`s, unrolls `Exec` quantifiers, lowers `Exec` to `Int`, and hides `low`/`rel`/`active` from the termination plugin |
| [HyperfuncSignatures.scala](src/main/scala/viper/hyperfuncs/HyperfuncSignatures.scala) | what every product shares: the signature of a hyperfunction over k executions, and its calls |
| [ExtendedProduct.scala](src/main/scala/viper/hyperfuncs/ExtendedProduct.scala) | the SIF plugin's product (k = 2), extended by subclassing: `rel`, `active`, `low`, calls, contracts and bodies of hyperfunctions, termination proofs |
| [HyperfuncsAst.scala](src/main/scala/viper/hyperfuncs/HyperfuncsAst.scala), [HyperfuncsPAst.scala](src/main/scala/viper/hyperfuncs/HyperfuncsPAst.scala) | AST nodes: `active`, `rel` with an `Exec` index, execution literals |
| [HyperfuncsAnnotations.scala](src/main/scala/viper/hyperfuncs/HyperfuncsAnnotations.scala) | how front ends that build Viper ASTs mark hyperfunctions |
| [HyperfuncsConfig.scala](src/main/scala/viper/hyperfuncs/HyperfuncsConfig.scala) | options; front ends attach them to the program |

### Design

- **Shared signatures.** `HyperfuncSignatures` fixes how a hyperfunction and its calls look over k executions:
  activation flags (if executions may be inactive), execution parameters once, the other parameters per execution.
  Each product translates the contracts and bodies of hyperfunctions with its own translation of assertions.
- **Subclassing.** `ExtendedProduct` extends silver's `SIFExtendedTransformer`. A change to silver that breaks it shows
  up in the plugin's tests.

## Building and testing

The plugin is the sbt subproject `hyperfuncs`. It depends only on Viper.

```bash
export Z3_EXE=/path/to/z3
sbt hyperfuncs/test
```

To use it, put it on Silicon's classpath and pass `--plugin viper.hyperfuncs.HyperfuncsPlugin`.

Tests are in [src/test/resources/hyperfuncs](src/test/resources/hyperfuncs). Expected errors are annotated with
`//:: ExpectedOutput(error.id:reason.id)` on the line before.

| test | what |
|---|---|
| `activation01.vpr` | methods are verified for every activation |
| `extended01.vpr` | hyperfunctions with secret control flow |
| `features01.vpr` | execution quantifiers and parameters, activity preconditions, `let`, relational predicates, loops, `lowEvent`, relational `if` conditions, termination |
| `restrictions01-04.vpr` | the static rules and type errors |
| `termination01.vpr` | termination proofs with relational preconditions in negative positions |
