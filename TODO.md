# TODO

Roadmap for two goals:
- **Part A:** a report that says clearly what changed, why, and what it was worth.
- **Part B:** a runtime layer that shows how the JVM compiles the original and optimized jars to machine code, across engines and CPU architectures.

Suggested order: **A1 → B1 → A2 → B2 → B3 → B4**. A1 and B1 need no native tools and already answer "did this change matter at runtime?".

## Decisions

- [x] **Workload:** a main class with arguments (`--main`, `--jit-args`, `--jit-jvm-arg`). Scripts and JMH can come later.
- [x] **hsdis:** only detect a copy the user installed.
- [x] **Engines:** HotSpot C1/C2 first, then Graal JIT, then OpenJ9.
- [x] **Architectures:** local JDKs (`--runtime`, repeatable) first, then a CI matrix.
- [x] **Decompiled view:** Vineflower, as an optional dependency (confirm its license when adding it).
- [x] The runtime layer is opt-in (`--jit`) and lives in its own module, `ristretto-jit`.

---

## Part A: what changed, why, and what it was worth

### A0. Done with the data we already had

- [x] Overview: where the savings come from, measured from the class files (removed classes, bytecode, stack maps, debug info and metadata, constant pools, structure), and what it means in plain terms.
- [x] Changes page: every change grouped by type, each with *what / why it was safe / effect / trade-off* (`ChangeCatalog`).
- [x] Class pages: one-sentence summary, change cards, blocked changes.
- [x] Bytes per object when fields are removed (64-bit HotSpot, classic and compact headers, stated assumptions).

What is still missing is attribution **per pass** and per-change evidence beyond what the events record: that needs the snapshots below.

### A1. Exact impact and evidence

- [x] A `ClassFileStats` snapshot of every class after each pass run (`ReportInput.sizeSteps`, `sizeSteps` in `report.json`), so every pass has an exact byte delta per class and per part (code, stack maps, constant pool, debug info…). Passes show measured sizes; per-event figures stay estimates.
- [x] Waterfall by pass on the Passes page (input → re-encoding → shrink → … → mangle → output) and a step-by-step table on each class page.
- [ ] Per method, plus a stepper through the bytecode after each pass (needs method-level snapshots; class-level ones are cheap enough to take always).
- [x] Evidence per change: events carry `evidence` (how the call target is known, size against the limit, null check kept, access widened, stack values moved, nothing extends the class), shown under "Why it was allowed" on each item.
- [x] A **change card** for every single change: each item on the Changes and class pages shows
  - **What:** the code before and after at each place (events carry `rewrites`), e.g. `invokevirtual Order.id()` → `getfield Order.id` ×3, for inlined getters/setters and methods, removed side-effect-free calls and write-only field stores;
  - **Why it was allowed:** the evidence the decision used;
  - **Impact:** bytes, and with a profile how hot the code was (CPU samples);
  - **Trade-off:** per type of change, shared by its items.
- [ ] Rewrites for the remaining passes (peephole folds, eliminated locals, constant returns), and calls avoided per run from a profile with call counts.
- [x] Cards for **blocked** changes, grouped by reason, with what it costs and what would unblock it (`BlockedCatalog`, shared with the Advice page), on the Changes and class pages. Every blocked reason code now has its own advice.
- [ ] Class summaries with exact per-change bytes (today the sentence uses counts and the class's measured total).

### A2. Impact in units people care about

- [x] **Object layout per instance** when fields are removed (estimate; done in A0). Later: check it against JOL or `-XX:+PrintFieldLayout`, and handle library superclasses' fields.
- [ ] Classes to load and verify (startup), and interpreter work avoided.
- [x] Methods that cross the JIT's size limits (35 bytes, 325 bytes for hot call sites, 8000 bytes for compiling at all), in both directions: journaled by `JitLimits`, shown as advice and on the overview. `--jit` confirms whether C2's inlining changed.
- [ ] **Decompiled Java view** of each method before and after, next to the bytecode.

---

## Part B: from bytecode to machine code

### Background: what each JVM makes available

| Engine | Compilations and inlining | Deoptimizations | Machine code |
|---|---|---|---|
| HotSpot C1/C2 | JFR `jdk.Compilation` and `jdk.CompilerInlining` (needs a custom `.jfc`); `-XX:+LogCompilation` XML (diagnostic), which includes failure reasons ("too big", "hot method too big"…) | `jdk.Deoptimization` (JDK 14+), LogCompilation | `-XX:+PrintAssembly` limited with `-XX:CompileCommand=print,…`; needs the `hsdis` disassembler plugin |
| Graal JIT (`-XX:+UseJVMCICompiler`) | JFR compilation events plus Graal's own options | JFR | PrintAssembly with hsdis (to verify per version); IR graph dumps optional |
| OpenJ9 | `-Xjit:verbose`, `-Xjit:{method}(traceFull,log=…)` | verbose log | the instruction listing in traceFull logs (different format) |
| GraalVM Native Image | none (ahead-of-time) | none | disassemble the binary with debug info (later) |

HotSpot annotates each assembly line with its source line and bytecode index, through every inlining level, e.g. `;*getfield stock ; - Item::getStock@1 (line 24) ; - OrderService::order@31 (line 20)`. That chain is what links machine code to bytecode and source. For the optimized jar, Ristretto translates obfuscated names back with its own mapping.

The same method compiles differently depending on the JVM vendor and version, the compiler tier, the CPU architecture and features (AVX2, AVX-512, SVE), the GC (barrier code), compressed oops and compact headers, flags, and the runtime profile. **Every capture stores an environment fingerprint**, and the report never shows machine code without it.

### B1. Runtime observation with JFR (no hsdis): done

- [x] Module `ristretto-jit`; `JavaRuntime` detects a JDK with `-XshowSettings:properties -version`; `--runtime` is repeatable.
- [x] `JitRunner`: alternating timed runs without recording (median, spread, noise threshold of max(5%, spread)), then one JFR run per version with `ristretto.jfc`. Outputs and exit codes must match.
- [x] `JfrJitParser`: compilations, failures, inlining decisions with reasons, deoptimizations, CPU samples, compiler statistics and the environment fingerprint (JVM, CPU, OS, GC, compressed oops, compact headers, tiered/JVMCI, flags). Optimized names are mapped back to original ids.
- [x] `JitAnalysis`: findings (slower/faster beyond noise, output differs, new compile failures with an explanation, lost C2, new deoptimizations, inlining C2 no longer does, workload too short for C2) and static vs runtime inlining verdicts (already / refused / partly / C1 only / cold).
- [x] Report: Runtime page, an "At runtime" card on the overview and on class pages, findings journaled; `report.json` has the runtime data.
- [x] Charts (inline SVG): timing per run, compilation timeline per method (original vs optimized), savings waterfall, before/after breakdown, critical methods.
- [ ] Skipped: LogCompilation. `jdk.CompilerInlining` already gives the inlining tree with reasons; add LogCompilation only if B2 needs inline scopes it lacks.
- [ ] A `JitProbe` interface, to add when a second engine (Graal, OpenJ9) arrives.
- [x] Warm-up view: when each hot method first reached C2, original against optimized (left out under `-Xcomp`).
- [ ] Startup-only runs (time to first output, classes loaded).

What B1 already found, and what changed in the inliner because of it:
- Inlining a method with a loop into the middle of an expression left values on the operand stack during the loop. HotSpot cannot compile such a loop on the stack (OSR), so it ran interpreted: a 4× slowdown on hot-path. The inliner now moves those values to locals around the inlined body; only calls inside a constructor call (`new X(loop())`) are still refused (`inline.loop-in-expression`).
- Even then, inlining loop methods into `main` made hot-path 8% slower: the loop gets compiled only as part of the caller, with its colder code, and deoptimizes (unloaded classes, unlinked `invokedynamic`). Loop methods are now inlined only at `--level size` (`inline.has-loop` otherwise).

### B2. Machine code

First version done: `--jit-asm N` prints the N busiest methods in each version (`CompileCommand=print`), `AsmParser` reads the output with or without hsdis (abstract disassembly: raw bytes, but the calls, traps, polls, implicit checks and inline scopes are all annotated), and the Runtime page compares them per method, with both listings. Overloads that share a renamed name are matched by descriptor; a normal compilation is compared with a normal one, an OSR with an OSR.


- [ ] hsdis: detect an installed copy, and download a published per-OS/arch build if that decision goes through. Never bundle binutils-based (GPL) builds.
- [x] Two-phase capture: profile first (JFR), then `CompileCommand=print` for the top N methods only.
- [x] PrintAssembly parser: compiled methods, entry points, notes per address, inline-scope chains (bci and line), calls, traps, polls. Tolerant: unknown lines are skipped.
- [ ] Test fixtures with captured output on x86_64, and with hsdis (aarch64 JDK 21 and JDK 27 fixtures without hsdis so far; a report with JDK 21 and 27 side by side was checked by hand).
- [x] Translate names from the optimized jar back through the mapping (ambiguous renamed overloads are named by all their candidates).
- [x] Method page with **bytecode → machine code** side by side (`code/*.html`, linked from each machine-code method): clicking a bytecode instruction highlights the machine code that points back at it and the reverse, through the bytecode indexes in HotSpot's debug information (exact, but only at calls, traps, polls and implicit checks). Bytecode is grouped by source line; lines of code Ristretto inlined show the original frames.
- [ ] The Java column: needs the sources (e.g. a `--sources` option) or a decompiler. Toggles for architecture and compiler once a report has several.
- [ ] Legend and highlighting: calls, implicit null checks, bounds checks, safepoint polls, allocation fast paths, GC barriers, vectorized (SIMD) loops, deoptimization traps.

### B3. More runtimes and architectures

- [x] Several local JDKs in one report (repeat `--runtime`; checked with JDK 21 and 27).
- [ ] Docker runtimes, e.g. `--runtime docker:eclipse-temurin:21@linux/arm64`, with QEMU for other architectures. **Never show timings from emulated runs.**
- [x] CI matrix on GitHub runners (`.github/workflows/runtime-matrix.yml`): Linux x64 (JDK 21 and 25), Linux arm64, macOS arm64, Windows x64. Runs the examples with `--jit`, writes the verdicts to the job summary and keeps each report with its JFR recordings. Manual, weekly, and on optimizer changes.
- [ ] A page that compares the matrix's reports side by side (one runtime section per OS/arch/JDK).
- [ ] `GraalProbe`: Graal JIT, and check that PrintAssembly works with it.
- [ ] Environment comparison page: for a hot method, code size, whether its loop was vectorized, and the instruction mix per runtime and architecture.

### B4. Later

- [ ] `OpenJ9Probe` and a parser for its trace logs.
- [ ] JMH integration for benchmark-driven workloads.
- [ ] Native Image: analysis of the compiled binary.
- [ ] **Close the loop:** feed C2's inlining failures and the deoptimization data back into Ristretto's inliner, e.g. inline or split methods because C2 rejected them as too big at a hot call site.

---

## Optimizer backlog (from the README)

- [x] Inline methods that contain try/catch: their exception table entries go first, and the values of an enclosing expression move to locals (a handler starts with an empty stack). Still refused inside `new X(...)` arguments.
- [x] Reduce stack map growth after inlining. ASM computes frames without liveness, so an inlined body's locals stayed in every later frame: in kitchen-sink, `Main.main` went from 341 B to 1.1 KB of stack maps. `FrameTrimmer` now declares dead locals `TOP` in recomputed frames (517 B; all kept methods 1.2 KB → 558 B). Sharing locals between inlined bodies was tried: fewer locals, but the peephole pass then keeps more stores and the code grows.
- [ ] Peephole: track single-use locals per definition (liveness) rather than per slot, so locals can be shared between inlined bodies.
- [ ] Class merging; removing unused arguments; propagating constants through fields.
- [x] Line-number mapping for inlined code (as R8 does): inlined bodies get new line numbers, the mapping writes their inline frames, and `ristretto retrace` restores the original trace (`RetraceIT`). Costs about 1% at `--level balanced` (kitchen-sink: +160 B).
- [x] Inline frames for `inline-trivial`: not needed. A getter, setter, constant or empty method called on null throws in the caller, at the call's line, and so does its replacement; static calls that could run a class initializer are not inlined. `RetraceIT` checks the frames are the same; only the NullPointerException's message changes (it names the field instead of the method).
- [x] Each class's source file name in the mapping when it is not the default (R8's `sourceFile` metadata), so retrace names Kotlin files and files with several classes right. Classes removed after inlining are not in the mapping: their file is still guessed from the class name.
- [x] Maven plugin (`ristretto-maven-plugin`, goal `optimize`).
- [ ] Gradle plugin on top of `ristretto-core`.
- [ ] Multi-release jars and `module-info` handling beyond copying.
