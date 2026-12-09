#!/usr/bin/env bash
# Builds an example, optimizes it with Ristretto, runs the original and the optimized version and
# compares their output.
#
#   examples/run.sh kitchen-sink|hot-path|library [extra ristretto options...]
#   FORCE_JIT=1 examples/run.sh kitchen-sink   # machine code of every method, even in short runs
#
# Needs a JDK 21+ on the PATH (or JAVA_HOME) and the Ristretto CLI built once with:
#   ./mvnw -q package -DskipTests
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(dirname "$here")"
name="${1:?usage: examples/run.sh <example> [ristretto options...]}"
shift
example="$here/$name"
[[ -d "$example" ]] || { echo "No such example: $name" >&2; exit 1; }

java="${JAVA_HOME:+$JAVA_HOME/bin/}java"
javac="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
jar="${JAVA_HOME:+$JAVA_HOME/bin/}jar"
cli="$(ls "$root"/ristretto-cli/target/ristretto-cli-*-all.jar 2>/dev/null | head -1 || true)"
[[ -n "$cli" ]] || { echo "Build Ristretto first: ./mvnw -q package -DskipTests" >&2; exit 1; }

out="$root/target/examples/$name"
rm -rf "$out"
mkdir -p "$out/classes"

echo "==> Compiling $name"
"$javac" --release 21 -g -d "$out/classes" $(find "$example/src/main/java" -name '*.java')
if [[ -d "$example/src/main/resources" ]]; then
  cp -R "$example/src/main/resources/." "$out/classes/"
fi

main=""
case "$name" in
  kitchen-sink) main="com.example.shop.Main" ;;
  hot-path) main="com.example.hot.Main" ;;
esac
if [[ -n "$main" ]]; then
  "$jar" --create --file "$out/app.jar" --main-class "$main" -C "$out/classes" .
else
  "$jar" --create --file "$out/app.jar" -C "$out/classes" .
fi

extra=()
if [[ -n "$main" ]]; then
  # Also run both versions and compare what the JIT does with them (Runtime page).
  extra+=(--jit --jit-runs "${JIT_RUNS:-3}")
  if [[ -n "${FORCE_JIT:-}" ]]; then
    # Compile every method on its first call with C2, to see machine code of short programs.
    extra+=(--jit-asm "${JIT_ASM:-20}" --jit-jvm-arg=-Xcomp --jit-jvm-arg=-XX:-TieredCompilation)
  fi
fi
if [[ "$name" == "hot-path" ]]; then
  echo "==> Recording a CPU profile (JFR)"
  "$java" -XX:StartFlightRecording=filename="$out/profile.jfr",settings=profile -jar "$out/app.jar" >/dev/null 2>&1
  extra+=(--profile "$out/profile.jfr")
fi

echo "==> Optimizing"
"$java" -jar "$cli" --in "$out/app.jar" --out "$out/app-min.jar" \
  --config "$example/ristretto.pro" \
  --report "$out/report" --mapping "$out/mapping.txt" \
  ${extra[@]+"${extra[@]}"} "$@"

echo "==> Comparing behavior"
if [[ "$name" == "library" ]]; then
  # A library is checked through a small program that uses its public API.
  mkdir -p "$out/demo"
  "$javac" --release 21 -cp "$out/app.jar" -d "$out/demo" "$example/src/demo/java/LibraryDemo.java"
  "$java" -cp "$out/demo:$out/app.jar" LibraryDemo > "$out/expected.txt"
  "$java" -cp "$out/demo:$out/app-min.jar" LibraryDemo > "$out/actual.txt"
else
  "$java" -jar "$out/app.jar" > "$out/expected.txt"
  "$java" -jar "$out/app-min.jar" > "$out/actual.txt"
fi

if diff -u "$out/expected.txt" "$out/actual.txt"; then
  echo "Same output ($(wc -l < "$out/expected.txt" | tr -d ' ') lines)."
else
  echo "Output differs!" >&2
  exit 1
fi
echo
echo "Report:  file://$out/report/index.html"
echo "Mapping: $out/mapping.txt"
