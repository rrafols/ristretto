# Examples

Each example is a small program with a Ristretto configuration. `run.sh` builds it with plain `javac`, optimizes it, runs the original and the optimized version, and checks that their output is identical:

```bash
./mvnw -q package -DskipTests          # once: builds the Ristretto CLI
examples/run.sh kitchen-sink           # or hot-path, library
examples/run.sh kitchen-sink --level size --no-obfuscate   # extra options go to ristretto
FORCE_JIT=1 examples/run.sh kitchen-sink   # compile every method with C2 (-Xcomp), to see machine code of short programs
```

Results go to `target/examples/<name>/`: `app.jar`, `app-min.jar`, `mapping.txt` and `report/index.html`.

| Example | Shows |
|---|---|
| [`kitchen-sink`](kitchen-sink) | An application touching many Java features: records, sealed interfaces, enums with switches, lambdas, inner and anonymous classes, `ServiceLoader`, `Class.forName`, serialization. The config strips logging with `-assumenosideeffects` and allows access modification. The report shows removed classes and members, inlined accessors and helpers, a write-only field, and names kept for reflection, services and records. |
| [`hot-path`](hot-path) | A CPU-bound program. `run.sh` records a JFR profile first and passes it with `--profile`, so the *Critical methods* page ranks methods by measured CPU time, next to what was inlined and what was blocked. |
| [`library`](library) | A library without a `main`: the keep rule names its public API, internals are shrunk, inlined and repackaged with `-repackageclasses`. A small demo program checks the shrunk jar through the API. |

Things to try in the kitchen-sink report:

- **Removed**: `LegacyCoupon`, `Item.audit()`, the `Log` class once its calls are gone.
- **Explorer → `com.example.shop.Main`**: the bytecode diff of `main` with inlined calls, and the *Why it is in the output* chain.
- **Advice**: the write-only field `Item.lastAuditor`, and methods that could not be inlined, with the reason.
- **Mapping**: `Shape$Rect` keeps its name because its generated `toString()` prints it.
