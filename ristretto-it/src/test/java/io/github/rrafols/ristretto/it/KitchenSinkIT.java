package io.github.rrafols.ristretto.it;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.core.Ristretto;
import io.github.rrafols.ristretto.core.RistrettoOptions;
import io.github.rrafols.ristretto.core.RunResult;
import io.github.rrafols.ristretto.journal.Event;
import io.github.rrafols.ristretto.journal.EventKind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarFile;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks that the kitchen-sink example gets the specific optimizations it was written to show. */
class KitchenSinkIT {

  static RunResult result;
  static List<Event> events;

  @BeforeAll
  static void optimize(@TempDir Path dir) throws Exception {
    Path in = ProgramsIT.jar(ProgramsIT.KITCHEN_SINK);
    result = Ristretto.run(RistrettoOptions.create()
        .input(in)
        .config(ProgramsIT.KITCHEN_SINK.config())
        .output(dir.resolve("out.jar"))
        .report(dir.resolve("report"))
        .mapping(dir.resolve("mapping.txt")));
    events = result.reportInput().journal().events();
  }

  private static boolean has(EventKind kind, String targetId) {
    return events.stream().anyMatch(e -> e.kind() == kind && e.target().id().equals(targetId));
  }

  @Test
  void unusedCodeIsRemoved() {
    assertThat(has(EventKind.REMOVED, "com/example/shop/model/LegacyCoupon")).isTrue();
    assertThat(has(EventKind.REMOVED, "com/example/shop/model/Item#audit()Ljava/lang/String;")).isTrue();
    assertThat(has(EventKind.REMOVED, "com/example/shop/service/Inventory#clear()V")).isTrue();
  }

  @Test
  void loggingIsStrippedByAssumeNoSideEffects() {
    assertThat(events).anyMatch(e -> e.pass().equals("assume-no-side-effects"));
    assertThat(has(EventKind.REMOVED, "com/example/shop/util/Log")).as("Log becomes unused").isTrue();
  }

  @Test
  void writeOnlyFieldIsRemoved() {
    assertThat(events).anyMatch(e -> e.reasonCode().equals("field.write-only")
        && e.target().id().startsWith("com/example/shop/model/Item#lastAuditor"));
  }

  @Test
  void accessorsAreInlined() {
    assertThat(has(EventKind.INLINED, "com/example/shop/model/Item#getStock()I")).isTrue();
    assertThat(has(EventKind.INLINED, "com/example/shop/Main#square(I)I")).isTrue();
  }

  @Test
  void entryPointsServicesAndReflectionKeepTheirNames() throws Exception {
    String mapping = Files.readString(result.mappingFile());
    assertThat(mapping).contains("com.example.shop.Main -> com.example.shop.Main:");
    assertThat(mapping).contains("com.example.shop.plugin.Greeter -> com.example.shop.plugin.Greeter:");
    assertThat(mapping).contains("com.example.shop.model.Shape$Rect -> com.example.shop.model.Shape$Rect:");
    try (JarFile jar = new JarFile(result.output().toFile())) {
      assertThat(jar.stream().map(e -> e.getName()))
          .anyMatch(n -> n.startsWith("META-INF/services/"))
          .doesNotContain("com/example/shop/model/LegacyCoupon.class");
    }
  }

  @Test
  void reportExplainsTheResult() throws Exception {
    Path report = result.reportIndex().getParent();
    String advice = Files.readString(report.resolve("advice.html"));
    assertThat(advice).contains("lastAuditor");
    assertThat(Files.readString(report.resolve("removed.html"))).contains("LegacyCoupon");
    assertThat(result.verifyErrors()).isEmpty();
    assertThat(result.bytesAfter()).isLessThan(result.bytesBefore());
  }
}
