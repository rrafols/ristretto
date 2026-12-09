# Ristretto

**A Java bytecode shrinker, optimizer and obfuscator that explains everything it does.**

Ristretto takes your jar and produces a smaller, faster one:

- **Shrinking**: removes classes, methods and fields that nothing can reach.
- **Optimizing**: inlines methods, folds constants, removes dead code and write-only fields, and marks classes final.
- **Obfuscating**: renames classes and members to short names and writes a ProGuard-compatible mapping file.

Each run also produces an **HTML report** that you can browse offline. It shows what changed, why each change was safe, and what it was worth (measured from the class files), what was removed and why the rest was kept, which methods matter most, how each one was optimized (with bytecode diffs), what could *not* be optimized, and what to change in your code so the problem goes away.

It reads **ProGuard-style configuration**, so existing `-keep` rules carry over.

```
$ ristretto --in shop.jar --out shop-min.jar --config shop.pro --report report/
Classes       20 →      17
Methods       77 →      50
Fields        27 →      24
Size     19.8 KB → 13.6 KB (-31.4%)
Output   shop-min.jar
Report   file:///…/report/index.html
Done in 0.27 s
```

> **Status: early development (0.1.0-SNAPSHOT).** The output is verified and the test suite runs real programs before and after optimization, but don't ship production builds with it yet without your own tests. See [Limitations](#limitations).

## Quick start

You need **JDK 21 or newer**.

```bash
git clone https://github.com/rrafols/ristretto.git
cd ristretto
./mvnw -q package -DskipTests        # builds ristretto-cli/target/ristretto-cli-*-all.jar

alias ristretto="java -jar $PWD/ristretto-cli/target/ristretto-cli-0.1.0-SNAPSHOT-all.jar"

# An application: the Main-Class in its manifest is the entry point, no rules needed.
ristretto --in app.jar --out app-min.jar --report report/

# A library: say what its public API is.
ristretto --in lib.jar --out lib-min.jar \
  --keep 'public class com.example.** { public protected *; }'
```

Open `report/index.html` in a browser. The report is static HTML with no server and no network access.

To see a complete run, try one of the [examples](examples/):

```bash
examples/run.sh kitchen-sink     # builds, optimizes, runs both versions and compares their output
```

## The report

| Page | What it shows |
|---|---|
| **Overview** | Size before and after; where the savings come from (a waterfall chart by cause: removed classes, bytecode, stack maps, metadata, constant pools, measured exactly); what it means at runtime (classes to load, calls inlined, bytes per object…); where the bytes go (before/after chart); the runtime verdict when `--jit` was used; top recommendations |
| **Changes** | Every change grouped by type (removed, inlined, simplified, write-only fields, access widened, made final, stripped, renamed). Each group says what it does, why it was safe, its effect at runtime and its trade-off, and lists the items. Also the per-object memory saved by removed fields (64-bit HotSpot, classic and compact headers) |
| **Advice** | Findings with *why it matters* and *how to avoid it*: dead code, write-only fields, reflection the analysis can't see, methods that couldn't be inlined, methods that grew past HotSpot's size limits (35 and 325 bytes for inlining, 8000 for compiling at all), overly broad keep rules |
| **Critical methods** | Methods ranked by a JFR CPU profile (`--profile app.jfr`), or by a static heuristic (loops, call sites, size) without one, with a chart of the top 15, along with what was done and what was blocked |
| **Runtime** | With `--jit`: both versions run on one or more JDKs and compared through the JIT (time, compilations, failed compilations, deoptimizations, code cache, C2 coverage), each runtime's environment, findings, whether HotSpot already inlined what Ristretto inlined, and a compilation timeline per method |
| **Passes** | Every optimization pass and round, with timings, the events each one produced, and its exact effect on size: every class is measured after every pass run (a waterfall by pass, and which parts of the class files changed). Class pages show the same history per class |
| **Explorer** | Package tree, plus one page per class: a one-sentence summary of what happened to it and what it was worth, the changes with their reasons, fate, new name, why it was kept (a chain back to the rule or entry point), each member's fate, and before/after bytecode diffs |
| **Removed** | Everything that was removed, grouped by reason |
| **Keep rules** | Each rule and what it matched; rules that matched nothing are flagged |
| **Mapping** | Searchable old-name → new-name table |
| **Diagnostics** | Warnings: missing classes, dynamic reflection, class names read at runtime |

Charts are inline SVG generated with the report (no script library, works offline and in dark mode), with hover/focus tooltips, and always sit next to a table with the same numbers. `report.json` holds the same data in machine-readable form.

## What it does

### Shrinking

Rapid-type-analysis reachability starts from the entry points: keep rules, the manifest `Main-Class`, `META-INF/services` providers, and Java agents. Virtual calls only reach classes that are actually instantiated. Every kept item records the *first reason* it became live, so the report can explain any item as a chain, e.g. "`Deep.deep()` ← called from `Helper.help()` ← called from `Main.main()` ← kept by rule at `app.pro:4`".

Some things are kept without any rule:

| Situation | What is kept |
|---|---|
| `Class.forName("x.Y")`, `X.class.getDeclaredField("f")`, method-handle lookups and field updaters with constant arguments | the target class or member, with its name |
| `META-INF/services/…` | the providers, and the service file is rewritten after renaming |
| Enums | `values()` and `valueOf()` |
| `Serializable` classes | `serialVersionUID`, serialization hooks, the names of serialized fields, and a record's canonical constructor |
| Records whose `toString()` is generated | the class name, since `toString()` prints it |
| Annotations, native methods | element names; JNI method and class names |

Reflection with computed names is reported as a **warning**, so you can add the right rule.

### Optimizing

The passes run in rounds until nothing changes. Shrinking runs again after every round, so code that optimization made unreachable is removed too.

| Pass | Effect |
|---|---|
| `assume-no-side-effects` | removes calls listed in `-assumenosideeffects` (e.g. debug logging) |
| `inline-trivial` | inlines getters, setters, constant-returning and empty methods |
| `inline-methods` | inlines small methods, and methods with a single call site that can then be removed. Only calls with one possible target are inlined; the pass checks access rules, class-initialization order and size limits |
| `peephole` | folds constant arithmetic and branches, removes `x*1`, `x+0`, push/pop pairs, redundant jumps, single-use locals and unreachable code |
| `write-only-fields` | removes fields that are assigned but never read, keeping any side effects of the assigned value |
| `make-final` | marks classes without subclasses final |
| `strip-attributes` | removes debug info and metadata according to `-keepattributes` or the level |

With `-allowaccessmodification` (or `--allow-access-modification`), private fields may be widened so that their accessors can be inlined across classes. Each widening is journaled.

**Levels** (`--level`): `balanced` (default), `size` (strips line numbers too and runs more rounds), `speed` (inlines more aggressively and keeps callers small for the JIT). Methods that contain a loop are inlined only at `size`: their call costs little next to the loop, and once inlined the JIT can only compile the loop as part of the caller, which on the hot-path example made the program 8% slower.

### Obfuscating

Classes, fields and methods are renamed to short names. Packages are renamed as units, so package-private access keeps working. Methods that override each other share a name, including interface methods implemented through a superclass. Overrides of library methods (`toString`, `run`, `compareTo`…) keep their names. Lambdas, serializable lambdas and service files are handled. The mapping file uses the ProGuard format, so existing retrace tools work with it.

## Configuration

Ristretto reads the familiar subset of ProGuard's syntax:

```proguard
-keep public class com.example.Main {
    public static void main(java.lang.String[]);
}
-keepclassmembers enum * { public static **[] values(); }
-keepnames class com.example.model.**          # keep names, still shrink and optimize
-keep,allowobfuscation interface com.example.Api
-assumenosideeffects class android.util.Log { public static int d(...); }
-keepattributes Signature,*Annotation*,SourceFile,LineNumberTable
-allowaccessmodification
-repackageclasses 'x'
-renamesourcefileattribute SourceFile
-dontwarn org.slf4j.**
-include common.pro
```

Supported: `-keep`, `-keepclassmembers`, `-keepclasseswithmembers` and their `*names` variants, the `allowshrinking`, `allowoptimization` and `allowobfuscation` modifiers, wildcards (`*`, `**`, `?`, `***`, `...`, `<init>`, `<fields>`, `<methods>`), `extends`/`implements` and annotation conditions, `-dontshrink`, `-dontoptimize`, `-dontobfuscate`, `-keepattributes`, `-assumenosideeffects`, `-allowaccessmodification`, `-repackageclasses`, `-renamesourcefileattribute`, `-adaptclassstrings`, `-optimizationpasses`, `-dontwarn`, `-injars`, `-outjars`, `-libraryjars`, `-include` and `-basedirectory`. Directives with no meaning for Ristretto (`-verbose`, `-dontpreverify`…) are accepted and ignored; unknown ones are reported, not fatal.

### Command line

```
ristretto --in <jar|dir>... --out <jar|dir> [options]

  -i, --in                     program input (repeatable)
  -o, --out                    output jar or directory
  -l, --lib                    library jars used for analysis only (repeatable); the JDK is always available
  -c, --config                 ProGuard-style configuration file (repeatable)
  -k, --keep                   inline rule, e.g. 'class com.example.Main { *; }'
  -r, --report                 write the HTML report to this directory
  -m, --mapping                write the name mapping
      --profile                JFR recording (.jfr) or collapsed stacks, to rank critical methods
      --level                  size | balanced | speed
      --passes                 maximum optimization rounds
      --no-shrink / --no-optimize / --no-obfuscate
      --allow-access-modification
      --no-verify              skip verification of the output
      --jdk-home               JDK to resolve platform classes against
      --jit                    also run original and optimized and compare what the JIT does
      --main                   main class for --jit (default: the manifest's Main-Class)
      --jit-args               program arguments for --jit, as one string
      --jit-jvm-arg            JVM option for both versions under --jit (repeatable)
      --jit-runs               timed runs of each version (default 5)
      --jit-asm                print and compare the machine code of the N busiest methods (default 3, 0: off)
      --runtime                JDK home or java launcher to run --jit on (repeatable)
  -q, --quiet
```

Exit codes: `0` success, `2` usage or configuration error, `3` the output failed verification.

To translate a stack trace of the optimized program back to the original names and lines:

```bash
ristretto retrace map.txt crash.txt
java -jar app-min.jar 2>&1 | ristretto retrace map.txt
```

Inlined code keeps line numbers of its own (except with `--level size`, which drops all line numbers), and the mapping records which inlined methods each of them stands for, as ProGuard and R8 do. A frame in inlined code becomes one frame per inlined method again, with the original lines. Other ProGuard/R8 retrace tools read the same mapping. Getters, setters, constant and empty methods are replaced in place without new lines: a call on null fails at the caller's line before and after, though the NullPointerException's message names the field rather than the method.

### From Java

```java
RunResult r = Ristretto.run(RistrettoOptions.create()
    .input(Path.of("app.jar"))
    .config(Path.of("app.pro"))
    .output(Path.of("app-min.jar"))
    .report(Path.of("report"))
    .level(OptimizationLevel.SIZE));
```

Use the `io.github.rrafols.ristretto:ristretto-core` artifact.

### Maven

```xml
<plugin>
  <groupId>io.github.rrafols.ristretto</groupId>
  <artifactId>ristretto-maven-plugin</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <executions>
    <execution>
      <goals><goal>optimize</goal></goals>
      <configuration>
        <level>balanced</level>
        <attach>true</attach>  <!-- install and deploy app-min.jar too -->
      </configuration>
    </execution>
  </executions>
</plugin>
```

The `optimize` goal runs in the `package` phase on `target/<finalName>.jar` and writes `target/<finalName>-min.jar`, the report in `target/ristretto-report/` and the mapping in `target/ristretto-mapping.txt`. It reads `ristretto.pro` from the project folder if there is one (`<configFiles>` and `<rules>` add more), and passes the project's dependencies as library jars. Every CLI option has a parameter, most also a property: e.g. `mvn package -Dristretto.jit -Dristretto.jitRuns=3` adds the runtime comparison, `-Dristretto.skip` skips the goal.

## Profile-guided reports

Record a CPU profile of a representative run and pass it in:

```bash
java -XX:StartFlightRecording=filename=app.jfr,settings=profile -jar app.jar
ristretto --in app.jar --out app-min.jar --profile app.jfr --report report/
```

The *Critical methods* page then ranks methods by measured self and total CPU time. Next to each method it shows what Ristretto did and what blocked further optimization, which is the shortest path to the changes that matter. Collapsed-stack files (async-profiler `collapsed` output) work too.

## Runtime comparison

```bash
ristretto --in app.jar --out app-min.jar --report report/ \
  --jit --jit-args "input.txt 1000" --runtime /path/to/another/jdk
```

Ristretto runs the original and the optimized program with the same arguments: timed runs that alternate the two versions without recording, then one run of each with a JFR recording of the JIT (compilations, inlining decisions, deoptimizations, CPU samples). Names in the optimized program are translated back through the mapping, so both sides are compared method by method. The *Runtime* page says whether the optimized version is faster or slower beyond the run-to-run variation, flags compilations that fail only in the optimized program, methods that no longer reach C2, new deoptimizations and inlining C2 no longer does, and says when the workload is too short to reach C2. The recordings are kept in `report/data/jit/` for JDK Mission Control.

With `--jit-asm N` (3 by default) Ristretto also runs each version once more with `-XX:CompileCommand=print` for the N busiest methods. The page then compares their machine code: size, Java calls left, methods the JIT inlined, uncommon traps, safepoint polls, implicit checks and runtime calls, with both listings. These come from HotSpot's own annotations, so they are exact without a disassembler; with [hsdis](https://github.com/openjdk/jdk/tree/master/src/utils/hsdis) installed in the JDK the listings show instructions instead of raw bytes. The numbers hold for the environment shown next to them (JVM, CPU, GC, flags).

A warm-up chart shows when each hot method first reached C2, original against optimized: inlining and smaller bytecode can get methods there sooner.

Each of those methods also gets a page with its bytecode next to its machine code, original and optimized. Clicking a bytecode instruction highlights the machine code that comes from it, and the reverse. The links are the bytecode indexes HotSpot keeps in the machine code's debug information, so they are exact, but HotSpot records them only where it needs them: calls, uncommon traps, safepoint polls and implicit checks. Code the JIT inlined points at its call site, and lines of code Ristretto inlined are shown as the original methods and lines.

A short program never gets hot enough for the JIT to compile its own methods; the page then says so. To see the machine code anyway, force compilation of every method on its first call, straight with C2, and print more methods:

```
ristretto --in app.jar --out app-min.jar --report report/ --jit --jit-asm 20 \
  --jit-jvm-arg=-Xcomp --jit-jvm-arg=-XX:-TieredCompilation
```

This shows how the bytecode is translated, not how fast it runs: the timings then mostly measure compiling the program and the JDK, and C2 compiles without a profile, so the page leaves out the speed, deoptimization and inlining findings. With `examples/run.sh`, `FORCE_JIT=1` does the same.

## Building and testing

```bash
./mvnw verify          # compiles, runs unit and integration tests
```

The integration tests (`ristretto-it`) compile the example programs and a "stress" program. That program exercises dispatch, bridges, enums with bodies, static initialization order, exceptions, string switches, nestmates, lambdas and more. Each is optimized with every important combination of settings, then both versions run in separate JVMs and their output must be identical.

### Project layout

| Module | Responsibility |
|---|---|
| `ristretto-journal` | the event journal every pass writes to; ids and naming helpers |
| `ristretto-model` | class pool (program and library classes), hierarchy and resolution, input loading, jar output |
| `ristretto-config` | ProGuard-style configuration parser, name matchers, attribute policy |
| `ristretto-analysis` | keep-rule matching, reachability with why-chains, reflection detection, metrics, profiles |
| `ristretto-opt` | optimization passes and the pass manager |
| `ristretto-mangle` | renaming and the mapping file |
| `ristretto-jit` | runs both versions on one or more JDKs, reads the JIT's work from JFR, compares it |
| `ristretto-report` | the HTML report (jte templates, SVG charts), advice engine, change catalog, class file statistics, object size estimates |
| `ristretto-core` | the pipeline that ties it all together |
| `ristretto-cli` | the command line (picocli), including a self-contained `-all` jar |
| `ristretto-maven-plugin` | the `optimize` goal for Maven builds |
| `ristretto-testkit` | in-memory compiler and process helpers for tests |
| `ristretto-it` | end-to-end tests |

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) explains the design. To contribute, see [CONTRIBUTING.md](CONTRIBUTING.md).

## Limitations

- **JVM bytecode only.** It doesn't produce Android dex, and there is no Gradle plugin yet (use the CLI, the Maven plugin or the Java API).
- There is no class merging or argument removal yet.
- Reflection with computed names, and frameworks that rely on it (DI containers, JSON mappers, ORMs), need keep rules, as with ProGuard. The report lists the places it found.
- Obfuscation changes what `Class.getName()` and `getSimpleName()` return. Ristretto warns where your code reads class names; use `-keepnames` where the names matter.

## License

[Apache License 2.0](LICENSE)
