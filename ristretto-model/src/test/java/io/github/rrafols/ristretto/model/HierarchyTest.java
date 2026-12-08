package io.github.rrafols.ristretto.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.journal.Journal;
import io.github.rrafols.ristretto.testkit.TestCompiler;
import io.github.rrafols.ristretto.testkit.TestJar;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HierarchyTest {

  static ClassPool pool;

  @BeforeAll
  static void load(@TempDir Path dir) throws Exception {
    Path jar = TestJar.create()
        .classes(TestCompiler.compile(Map.of(
            "h/Named.java", "package h; public interface Named { default String name() { return \"named\"; } }",
            "h/Base.java", "package h; public class Base implements Named { protected int size; public void run() {} }",
            "h/Mid.java", "package h; public class Mid extends Base { @Override public void run() {} }",
            "h/Leaf.java", "package h; public class Leaf extends Mid { }",
            "h/Other.java", "package h; public class Other extends Base { public String name() { return \"other\"; } }")))
        .resource("META-INF/notes.txt", "hello")
        .write(dir.resolve("h.jar"));
    pool = new ClassPool(new JrtLibrary(null));
    InputSummary summary = new InputLoader(pool, new Journal()).load(jar);
    assertThat(summary).isNotNull();
  }

  @Test
  void subtypesAndSupertypes() {
    Hierarchy h = pool.hierarchy();
    assertThat(h.subtypes("h/Base")).containsExactlyInAnyOrder("h/Mid", "h/Leaf", "h/Other");
    assertThat(h.supertypes("h/Leaf")).contains("h/Mid", "h/Base", "h/Named", "java/lang/Object");
    assertThat(h.isSubtype("h/Leaf", "h/Named")).isTrue();
    assertThat(h.isSubtype("h/Base", "h/Leaf")).isFalse();
  }

  @Test
  void methodResolutionFollowsTheJvmRules() {
    Hierarchy h = pool.hierarchy();
    assertThat(h.resolveMethod("h/Leaf", "run", "()V").owner().name()).isEqualTo("h/Mid");
    assertThat(h.resolveMethod("h/Leaf", "name", "()Ljava/lang/String;").owner().name())
        .as("default method found through the superinterface")
        .isEqualTo("h/Named");
    assertThat(h.resolveVirtual("h/Other", "name", "()Ljava/lang/String;").owner().name()).isEqualTo("h/Other");
    assertThat(h.resolveMethod("h/Leaf", "hashCode", "()I").owner().name()).isEqualTo("java/lang/Object");
    assertThat(h.resolveMethod("h/Leaf", "missing", "()V")).isNull();
  }

  @Test
  void fieldResolutionFindsInheritedFields() {
    FieldRef f = pool.hierarchy().resolveField("h/Leaf", "size", "I");
    assertThat(f.owner().name()).isEqualTo("h/Base");
  }

  @Test
  void commonSuperClassForFrames() {
    Hierarchy h = pool.hierarchy();
    assertThat(h.commonSuperClass("h/Leaf", "h/Other")).isEqualTo("h/Base");
    assertThat(h.commonSuperClass("h/Leaf", "java/lang/String")).isEqualTo("java/lang/Object");
  }

  @Test
  void resourcesAreLoadedAlongsideClasses() {
    assertThat(pool.resources()).anyMatch(r -> r.path().equals("META-INF/notes.txt"));
    assertThat(pool.programClass("h/Leaf").isProgram()).isTrue();
    assertThat(pool.get("java/lang/String").isLibrary()).isTrue();
  }
}
