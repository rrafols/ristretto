# Contributing to Ristretto

Thanks for your interest! Bug reports with a reproducer are the most valuable contribution. A program whose output changes after optimization is a serious bug for us.

## Reporting a bug

Please include:

- the Ristretto version (`ristretto --version`) and your Java version,
- the command line and configuration you used,
- ideally a minimal program that shows the problem: its output before and after optimization, or the exception.

If the problem is in the output jar, run again with `--no-optimize` and then with `--no-obfuscate`. This tells us which stage causes it.

## Building

You need JDK 21 or newer. The Maven wrapper downloads Maven itself.

```bash
./mvnw verify                         # build and run all tests
./mvnw -pl ristretto-opt -am verify   # one module and what it depends on
./mvnw -q package -DskipTests         # just the CLI jar
examples/run.sh kitchen-sink          # try a change on a real program
```

## Making changes

- Read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) first. In short: every change to bytecode is journaled, every missed optimization a user could fix gets a `BLOCKED` event with a reason code, and behavior must be preserved.
- Add tests next to the code you change. Optimizer tests should check both the transformed bytecode and the behavior: `Fixture.call(...)` runs the optimized code in a fresh class loader.
- If you change what the report shows, run an example and look at the pages. The core tests check that the report has no broken links.
- Keep the code style of the surrounding code: 2-space indentation, 100-column lines, no wildcard imports. `.editorconfig` has the basics.
- One topic per pull request, with a description of what changed and why.

## License

By contributing you agree that your contributions are licensed under the [Apache License 2.0](LICENSE).
