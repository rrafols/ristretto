# Architecture

This document is for contributors. It explains how a run flows through the modules, the few ideas everything else depends on, and where to add things.

## Pipeline

`Ristretto.run(options)` in `ristretto-core` drives one run:

```
configuration ─► load ─► keep rules ─► shrink ─► optimize (rounds) ─► make final ─► strip ─► mangle ─► write ─► verify ─► [runtime] ─► report
                  │                      ▲                 │
                  │                      └── shrink again ◄┘   (after every round)
                  └── metrics, profile
```

1. **Configuration**: config files (`ristretto-config`), then inline `--keep` rules, then CLI overrides.
2. **Load** (`ristretto-model`): program classes go into a `ClassPool` as ASM `ClassNode`s. Library classes (the JDK through `jrt:/`, plus `--lib` jars) are loaded lazily. Resources are kept for rewriting.
3. **Keep** (`ristretto-analysis`): `KeepRuleMatcher` turns rules into per-item flags (`NO_SHRINK`, `NO_OPTIMIZE`, `NO_OBFUSCATE`), each with a reason. `ImplicitKeeps` adds the manifest entry points.
4. **Shrink** (`ShrinkPass`, built on `Reachability`): rapid type analysis from the roots. On the way it applies implicit rules (enums, serialization, records, services, natives) and detects reflection with constant arguments. Every live item records the first `Reason` it became live; the report's why-chains come from these.
5. **Optimize** (`ristretto-opt`): rounds of `inline-trivial`, `inline-methods`, `peephole` and `write-only-fields`, each followed by shrinking, until nothing changes or the round limit is reached. Round 1 also runs `assume-no-side-effects`. Inlined code keeps line numbers of its own: each callee line gets a new number above the caller's lines, and `InlineFrames` (in the `PassContext`) records the frames it stands for, innermost first, composing them when inlined code is inlined again. `ManglePass` copies the ones still in the code into the `Mapping`, and `MappingWriter` writes them as ProGuard/R8 inline frames; `Retrace` (and `ristretto retrace`) reads them back. Findings that a later round may resolve (e.g. "not inlined because…") are *deferred*. `ReportBlockedPass` journals the ones that still hold at the end.
6. **Finish**: `make-final`, then `strip-attributes`, then `mangle` (`ristretto-mangle`), which renames everything in one `ClassRemapper` pass and rewrites service files and the manifest.
7. **Write and verify**: frames are recomputed only for classes whose code changed. The output goes through ASM's `SimpleVerifier`, using a hierarchy built from the pool.
8. **Runtime** (`ristretto-jit`, only with `--jit`): `JitRunner` runs the original and the written output on each `JavaRuntime`, alternating timed runs, then one JFR run per version with `ristretto.jfc` (which turns on `jdk.CompilerInlining`). `JfrJitParser` reads each recording into a `JitRecording`, mapping optimized names back to original ids (`MethodNames`). `JitAnalysis` compares the two sides and produces findings, which are also journaled. It gets the static facts it needs (what was inlined, what was removed) from the journal.
9. **Report** (`ristretto-report`): built from the `ReportInput`, which holds original bytes, final bytes, the journal, reachability, keep info, mapping, metrics, profile and the runtime comparison.

## Core ideas

**Ids.** Classes and members are identified by strings: `com/example/Main`, `com/example/Main#run(I)V` and `com/example/Main#count:I` (see `Ids`). Journal events always use *original* ids, so the report can tell the whole story of an item that was renamed or removed. `ClassInfo.originalId(member)` maps current names back.

**The journal is the product.** Every decision is an `Event` with a kind (`REMOVED`, `INLINED`, `BLOCKED`, `KEPT`, `WARNING`…), the pass, the round, the target, a summary, a detail text, a stable `reasonCode` and an estimate of bytes saved. The report and the advice engine only read the journal. Never change bytecode without journaling it. When a pass decides *not* to do something a user could fix, journal a `BLOCKED` event with a specific reason code.

**Reason codes drive advice and explanations.** `AdviceEngine` groups `BLOCKED` and `WARNING` events by `reasonCode` and turns each group into a recommendation: what happened, why it matters, how to avoid it. `ChangeCatalog` maps the reason codes of changes to a type of change with a plain-language explanation (what it does, why it was safe, effect, trade-off), used by the Changes page and the class pages. A new reason code for a change belongs in a `ChangeCatalog` group; a new code for a missed optimization should come with an advice case, or at least a clear event detail.

**Keep flags have precise meanings.**
- `NO_SHRINK`: a root, never removed.
- `NO_OPTIMIZE`: never inlined, never changed in signature or access, never made final.
- `NO_OBFUSCATE`: keeps its name.

Implicit pins use the narrowest flag that preserves behavior.

**Behavior preservation is tested end to end.** `ristretto-it` runs real programs before and after optimization in separate JVMs. Any new optimization should come with a unit test in the pass's module that checks both the transformation and the behavior (see `Fixture` in `ristretto-opt`'s tests). Ideally it should also extend the stress program.

## Module dependencies

```
journal ◄── model ◄── analysis ◄── opt ◄── mangle ◄── report ◄── core ◄── cli
  ▲           ▲          ▲                              │         ▲
  │           │          │                              │         └── maven-plugin
  │        config ───────┘                              │    testkit (tests only)
  └──────────────────── jit ◄───────────────────────────┘
```

## Adding an optimization pass

1. Implement `Pass` in `ristretto-opt` (`id()`, `title()`, `run(PassContext)` returning whether anything changed).
2. Check `ctx.isOptimizable(id)` before touching an item. Call `ClassInfo.markCodeModified()` when you change code, so frames are recomputed.
3. Journal what you did, and what you could not do, with reason codes.
4. Register the pass in `Ristretto.process` (inside the rounds loop if it can enable other passes).
5. Add unit tests using `Fixture`. If the pass blocks things users can fix, add an advice case to `AdviceEngine`.

## The report

The templates are [jte](https://jte.gg) files in `ristretto-report/src/main/jte`, precompiled at build time, so there is no template engine work at runtime. `ReportBuilder` turns the `ReportInput` into view records (`Views`); `ChangesBuilder` builds the impact and change explanations. Sizes shown as exact are measured by parsing the original and final class files (`ClassFileStats`, `InstanceLayout`); per-event byte counts are the passes' estimates and are shown with ≈. `HtmlReport` renders the pages, copies `assets/` and writes `data/search.js` (class search) and `report.json`. `RuntimeBuilder` builds the Runtime page. `Charts` draws the charts as inline SVG at report time: colors come from `--viz-*` CSS variables (light and dark), gray means original, blue optimized, red an increase, and every mark has a `data-tip` that `app.js` shows on hover and focus. All links are relative, so the report works from `file://` and can be zipped or published as is. The core tests check that no link is broken.

## Not done yet (good places to contribute)

- Class merging; unused-argument removal; constant propagation across fields.
- A Gradle plugin on top of `ristretto-core` (the Maven plugin exists).
- Multi-release jars and `module-info` handling beyond copying.
