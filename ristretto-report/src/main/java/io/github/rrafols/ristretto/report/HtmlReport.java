package io.github.rrafols.ristretto.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import gg.jte.ContentType;
import gg.jte.TemplateEngine;
import gg.jte.output.WriterOutput;
import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.report.Views.AdviceView;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the static HTML report: open {@code index.html} in any browser, no server needed. Also
 * writes {@code report.json} for tooling and CI.
 */
public final class HtmlReport {
  private static final List<String> ASSETS = List.of("style.css", "app.js");

  private HtmlReport() {}

  /** Writes the report into {@code dir} and returns the path of {@code index.html}. */
  public static Path write(ReportInput in, Path dir) throws IOException {
    Files.createDirectories(dir.resolve("classes"));
    Files.createDirectories(dir.resolve("assets"));
    Files.createDirectories(dir.resolve("data"));
    ReportContext ctx = new ReportContext(in);
    ReportBuilder builder = new ReportBuilder(ctx);
    List<AdviceView> advice = AdviceEngine.advise(ctx);
    TemplateEngine engine =
        TemplateEngine.createPrecompiled(null, ContentType.Html, HtmlReport.class.getClassLoader());

    render(engine, "index.jte", builder.overview(advice), dir.resolve("index.html"));
    render(engine, "changes.jte", builder.changes(), dir.resolve("changes.html"));
    render(engine, "advice.jte", builder.advice(advice), dir.resolve("advice.html"));
    render(engine, "critical.jte", builder.critical(), dir.resolve("critical.html"));
    Views.RuntimePage runtime = builder.runtime();
    render(engine, "runtime.jte", runtime, dir.resolve("runtime.html"));
    if (!runtime.codePages().isEmpty()) {
      Files.createDirectories(dir.resolve("code"));
      for (Views.CodePage page : runtime.codePages()) {
        render(engine, "code.jte", page, dir.resolve(page.file()));
      }
    }
    render(engine, "passes.jte", builder.passes(), dir.resolve("passes.html"));
    render(engine, "explorer.jte", builder.explorer(), dir.resolve("explorer.html"));
    render(engine, "removed.jte", builder.removed(), dir.resolve("removed.html"));
    render(engine, "keep.jte", builder.keep(), dir.resolve("keep.html"));
    render(engine, "mapping.jte", builder.mapping(), dir.resolve("mapping.html"));
    render(engine, "diagnostics.jte", builder.diagnostics(), dir.resolve("diagnostics.html"));
    for (String cls : in.originals().keySet()) {
      render(engine, "class.jte", builder.classPage(cls), dir.resolve(ctx.pageFile(cls)));
    }
    for (String asset : ASSETS) {
      try (InputStream s = HtmlReport.class.getResourceAsStream("assets/" + asset)) {
        if (s == null) {
          throw new IllegalStateException("Missing report asset " + asset);
        }
        Files.write(dir.resolve("assets").resolve(asset), s.readAllBytes());
      }
    }
    writeSearchIndex(ctx, dir.resolve("data/search.js"));
    writeJson(ctx, advice, dir.resolve("report.json"));
    return dir.resolve("index.html");
  }

  private static void render(TemplateEngine engine, String template, Object page, Path file) {
    try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
      engine.render(template, page, new WriterOutput(w));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void writeSearchIndex(ReportContext ctx, Path file) throws IOException {
    List<Map<String, String>> entries = new ArrayList<>();
    for (String cls : ctx.in.originals().keySet()) {
      Map<String, String> e = new LinkedHashMap<>();
      e.put("n", JavaNames.className(cls));
      e.put("u", ctx.pageFile(cls));
      e.put("f", ctx.classFate(cls));
      String renamed = ctx.newClassName(cls);
      if (!renamed.equals(cls) && ctx.in.finalClasses().containsKey(cls)) {
        e.put("m", JavaNames.className(renamed));
      }
      entries.add(e);
    }
    String json = new ObjectMapper().writeValueAsString(entries);
    Files.writeString(file, "window.RISTRETTO_INDEX = " + json + ";\n", StandardCharsets.UTF_8);
  }

  private static void writeJson(ReportContext ctx, List<AdviceView> advice, Path file) throws IOException {
    Map<String, Object> json = new LinkedHashMap<>();
    ReportInput in = ctx.in;
    json.put("version", in.toolVersion());
    json.put("generated", in.generatedAt());
    json.put("inputs", in.inputs());
    json.put("output", in.output());
    json.put("settings", in.settings());
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("inputBytes", in.inputBytes());
    summary.put("outputBytes", in.outputBytes());
    summary.put("classesBefore", in.originals().size());
    summary.put("classesAfter", in.finalClasses().size());
    json.put("summary", summary);
    json.put("passRuns", in.journal().passRuns());
    if (in.sizeSteps() != null && !in.sizeSteps().isEmpty()) {
      // Exact class file bytes after each pass run (-1: before the first), per class and in total.
      List<Map<String, Object>> sizes = new java.util.ArrayList<>();
      for (ReportInput.SizeStep step : in.sizeSteps()) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("passRun", step.passRun());
        m.put("total", step.total());
        Map<String, Integer> classes = new java.util.TreeMap<>();
        step.classes().forEach((c, st) -> classes.put(c, st.size()));
        m.put("classes", classes);
        sizes.add(m);
      }
      json.put("sizeSteps", sizes);
    }
    json.put("phases", in.journal().phases());
    json.put("advice", advice);
    json.put("events", ctx.events);
    json.put("verifyErrors", in.verifyErrors());
    if (in.runtime() != null) {
      Map<String, Object> runtime = new LinkedHashMap<>();
      runtime.put("mainClass", in.runtime().mainClass());
      runtime.put("args", in.runtime().workload().args());
      runtime.put("jvmArgs", in.runtime().workload().jvmArgs());
      runtime.put("runs", in.runtime().workload().runs());
      runtime.put("timeoutSeconds", in.runtime().workload().timeout().toSeconds());
      runtime.put("runtimes", in.runtime().runtimes());
      json.put("runtime", runtime);
    }
    if (in.mapping() != null) {
      json.put("classMapping", in.mapping().classes());
    }
    new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValue(file.toFile(), json);
  }
}
