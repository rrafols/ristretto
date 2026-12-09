package io.github.rrafols.ristretto.jit;

import io.github.rrafols.ristretto.jit.JitRecording.Compilation;
import io.github.rrafols.ristretto.jit.JitRecording.CompilerTotals;
import io.github.rrafols.ristretto.jit.JitRecording.Deopt;
import io.github.rrafols.ristretto.jit.JitRecording.Environment;
import io.github.rrafols.ristretto.jit.JitRecording.Inlining;
import io.github.rrafols.ristretto.journal.Ids;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedMethod;
import jdk.jfr.consumer.RecordedObject;
import jdk.jfr.consumer.RecordingFile;

/** Reads a JFR recording made with Ristretto's settings ({@code ristretto.jfc}). */
public final class JfrJitParser {
  private final MethodNames names;
  private final Map<String, String> info = new HashMap<>();
  private final Map<String, Boolean> booleanFlags = new HashMap<>();
  private final Map<String, Long> intFlags = new HashMap<>();
  private final List<RecordedEvent> compilationEvents = new ArrayList<>();
  private final Map<Integer, String> failures = new HashMap<>();
  private final List<Inlining> inlinings = new ArrayList<>();
  private final List<Deopt> deopts = new ArrayList<>();
  private final Map<String, long[]> samples = new HashMap<>();
  private long totalSamples;
  private CompilerTotals totals;
  private Instant jvmStart;
  private Instant firstEvent;

  private JfrJitParser(MethodNames names) {
    this.names = names;
  }

  public static JitRecording parse(Path jfr, MethodNames names) throws IOException {
    JfrJitParser p = new JfrJitParser(names);
    try (RecordingFile file = new RecordingFile(jfr)) {
      while (file.hasMoreEvents()) {
        p.accept(file.readEvent());
      }
    }
    return p.result();
  }

  private void accept(RecordedEvent e) {
    if (firstEvent == null || e.getStartTime().isBefore(firstEvent)) {
      firstEvent = e.getStartTime();
    }
    switch (e.getEventType().getName()) {
      case "jdk.Compilation" -> compilationEvents.add(e);
      case "jdk.CompilationFailure" -> failures.put(i(e, "compileId"), str(e, "failureMessage"));
      case "jdk.CompilerInlining" -> inlining(e);
      case "jdk.Deoptimization" -> deopt(e);
      case "jdk.ExecutionSample" -> sample(e);
      case "jdk.CompilerStatistics" -> totals = new CompilerTotals(
          l(e, "compileCount"), l(e, "osrCompileCount"), l(e, "bailoutCount"),
          l(e, "invalidatedCount"), millis(e.hasField("totalTimeSpent") ? e.getDuration("totalTimeSpent") : null),
          l(e, "nmethodCodeSize"), l(e, "nmethodsSize"));
      case "jdk.JVMInformation" -> {
        info.put("jvm", str(e, "jvmName"));
        info.put("jvmVersion", str(e, "jvmVersion"));
        info.put("jvmArguments", str(e, "jvmArguments"));
        jvmStart = e.hasField("jvmStartTime") ? e.getInstant("jvmStartTime") : null;
      }
      case "jdk.CPUInformation" -> {
        info.put("cpu", str(e, "cpu"));
        info.put("hwThreads", String.valueOf(i(e, "hwThreads")));
      }
      case "jdk.OSInformation" -> info.put("os", str(e, "osVersion").lines().findFirst().orElse(""));
      case "jdk.GCConfiguration" -> info.put("gc", str(e, "youngCollector") + " / " + str(e, "oldCollector"));
      case "jdk.GCHeapConfiguration" -> {
        info.put("compressedOops", String.valueOf(b(e, "usesCompressedOops")));
        info.put("compressedOopsMode", str(e, "compressedOopsMode"));
      }
      case "jdk.CompilerConfiguration" -> info.put("compilerThreads", String.valueOf(i(e, "threadCount")));
      case "jdk.BooleanFlag" -> booleanFlags.put(str(e, "name"), b(e, "value"));
      case "jdk.IntFlag" -> intFlags.put(str(e, "name"), l(e, "value"));
      default -> {}
    }
  }

  private String methodId(RecordedMethod m) {
    if (m == null || m.getType() == null) {
      return null;
    }
    String owner = m.getType().getName().replace('.', '/');
    return Ids.method(owner, m.getName(), m.getDescriptor());
  }

  private boolean isProgram(RecordedMethod m) {
    return m != null && m.getType() != null && names.isProgramClass(m.getType().getName().replace('.', '/'));
  }

  private String translate(String observedId, boolean program) {
    return observedId == null ? null : program ? names.originalMethod(observedId) : observedId;
  }

  private void inlining(RecordedEvent e) {
    RecordedMethod callerMethod = e.hasField("caller") ? e.getValue("caller") : null;
    RecordedObject callee = e.hasField("callee") ? e.getValue("callee") : null;
    if (callee == null) {
      return;
    }
    String calleeOwner = str(callee, "type").replace('.', '/');
    boolean callerProgram = isProgram(callerMethod);
    boolean calleeProgram = names.isProgramClass(calleeOwner);
    if (!callerProgram && !calleeProgram) {
      return;
    }
    String calleeId = Ids.method(calleeOwner, str(callee, "name"), str(callee, "descriptor"));
    inlinings.add(new Inlining(i(e, "compileId"), translate(methodId(callerMethod), callerProgram),
        translate(calleeId, calleeProgram), i(e, "bci"), b(e, "succeeded"),
        str(e, "message")));
  }

  private void deopt(RecordedEvent e) {
    RecordedMethod m = e.hasField("method") ? e.getValue("method") : null;
    boolean program = isProgram(m);
    deopts.add(new Deopt(i(e, "compileId"), str(e, "compiler"),
        translate(methodId(m), program), program, i(e, "bci"), i(e, "lineNumber"),
        str(e, "instruction"), str(e, "reason"), str(e, "action")));
  }

  private void sample(RecordedEvent e) {
    if (e.getStackTrace() == null || e.getStackTrace().getFrames().isEmpty()) {
      return;
    }
    totalSamples++;
    Set<String> seen = new HashSet<>();
    boolean top = true;
    for (RecordedFrame f : e.getStackTrace().getFrames()) {
      RecordedMethod m = f.getMethod();
      boolean program = isProgram(m);
      if (program) {
        String id = translate(methodId(m), true);
        if (seen.add(id)) {
          long[] s = samples.computeIfAbsent(id, k -> new long[2]);
          s[1]++;
          if (top) {
            s[0]++;
          }
        }
      }
      top = false;
    }
  }

  private JitRecording result() {
    Instant zero = jvmStart != null ? jvmStart : firstEvent;
    List<Compilation> compilations = new ArrayList<>();
    for (RecordedEvent e : compilationEvents) {
      RecordedMethod m = e.hasField("method") ? e.getValue("method") : null;
      boolean program = isProgram(m);
      int id = i(e, "compileId");
      boolean ok = e.hasField("succeded") ? b(e, "succeded") : b(e, "succeeded");
      compilations.add(new Compilation(id, translate(methodId(m), program), program,
          i(e, "compileLevel"), b(e, "isOsr"), ok, l(e, "codeSize"),
          l(e, "inlinedBytes"), millis(e.getDuration()),
          zero == null ? 0 : Duration.between(zero, e.getStartTime()).toMillis(),
          ok ? null : failures.getOrDefault(id, "unknown reason")));
    }
    compilations.sort((a, b) -> Long.compare(a.startMillis(), b.startMillis()));
    Environment env = new Environment(
        info.getOrDefault("jvm", ""),
        info.getOrDefault("jvmVersion", ""),
        info.getOrDefault("cpu", ""),
        Integer.parseInt(info.getOrDefault("hwThreads", "0")),
        info.getOrDefault("os", ""),
        info.getOrDefault("gc", ""),
        Boolean.parseBoolean(info.getOrDefault("compressedOops", "false")),
        info.getOrDefault("compressedOopsMode", ""),
        booleanFlags.get("UseCompactObjectHeaders"),
        booleanFlags.getOrDefault("TieredCompilation", true),
        booleanFlags.getOrDefault("UseJVMCICompiler", false),
        Integer.parseInt(info.getOrDefault("compilerThreads", "0")),
        info.getOrDefault("jvmArguments", ""));
    return new JitRecording(env, compilations, inlinings, deopts, samples, totalSamples, totals);
  }

  // Tolerant accessors: field names differ between JDK versions.

  private static int i(RecordedObject o, String field) {
    return o.hasField(field) ? o.getInt(field) : -1;
  }

  private static long l(RecordedObject o, String field) {
    return o.hasField(field) ? o.getLong(field) : 0;
  }

  private static String str(RecordedObject o, String field) {
    if (!o.hasField(field)) {
      return "";
    }
    String v = o.getString(field);
    return v == null ? "" : v;
  }

  private static boolean b(RecordedObject o, String field) {
    return o.hasField(field) && o.getBoolean(field);
  }

  private static double millis(Duration d) {
    return d == null ? 0 : d.toNanos() / 1_000_000.0;
  }
}
