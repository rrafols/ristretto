package io.github.rrafols.ristretto.mangle;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rrafols.ristretto.opt.Fixture;
import io.github.rrafols.ristretto.opt.ShrinkPass;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

class ManglePassTest {

  private static final String KEEP = "-keep class p.Main { public static java.lang.String run(); }";

  /** A program whose result depends on dispatch, overriding and package-private access. */
  private static final String[] PROGRAM = {
    "p/Main.java", """
        package p;
        import p.impl.*;
        import java.util.*;
        public class Main {
          public static String run() {
            StringBuilder sb = new StringBuilder();
            List<Greeter> gs = List.of(new English(), new Spanish(), new Loud());
            for (Greeter g : gs) sb.append(g.greet("ana")).append('|');
            Walker w = new Dog();                       // interface implemented by an inherited method
            sb.append(w.walk()).append('|');
            Transform t = s -> s + "!";                 // lambda implementing a program interface
            sb.append(t.apply("hey")).append('|');
            sb.append(new English()).append('|');       // library override: toString
            List<Score> scores = new ArrayList<>(List.of(new Score(3), new Score(1), new Score(2)));
            Collections.sort(scores);                   // library override: compareTo
            sb.append(scores).append('|');
            sb.append(Helper.secret()).append('|');     // package-private across classes
            sb.append(Level.HIGH.weight());
            return sb.toString();
          }
        }""",
    "p/Greeter.java", "package p; public interface Greeter { String greet(String name); }",
    "p/Transform.java", "package p; public interface Transform { String apply(String s); }",
    "p/Walker.java", "package p; public interface Walker { String walk(); }",
    "p/Animal.java", "package p; public class Animal { public String walk() { return \"walks\"; } }",
    "p/Dog.java", "package p; public class Dog extends Animal implements Walker { }",
    "p/Score.java", """
        package p;
        public class Score implements Comparable<Score> {
          final int v;
          public Score(int v) { this.v = v; }
          public int compareTo(Score o) { return Integer.compare(v, o.v); }
          public String toString() { return "S" + v; }
        }""",
    "p/Helper.java", "package p; class Helper { static int secret() { return Inner.VALUE; } static class Inner { static final int VALUE = 7; } }",
    "p/Level.java", "package p; public enum Level { LOW(1), HIGH(5); private final int w; Level(int w) { this.w = w; } public int weight() { return w; } }",
    "p/impl/English.java", """
        package p.impl;
        public class English implements p.Greeter {
          public String greet(String name) { return "hello " + name; }
          public String toString() { return "english"; }
        }""",
    "p/impl/Spanish.java", "package p.impl; public class Spanish extends English { public String greet(String n) { return \"hola \" + n; } }",
    "p/impl/Loud.java", "package p.impl; public class Loud extends Spanish { public String greet(String n) { return super.greet(n).toUpperCase(); } }",
  };

  @Test
  void renamingPreservesBehavior() throws Throwable {
    Fixture f = Fixture.of(KEEP, PROGRAM);
    Object before = f.call("p.Main", "run");
    ManglePass mangle = new ManglePass();
    f.run(new ShrinkPass(), mangle);
    Object after = f.call("p.Main", "run");
    assertThat(after).isEqualTo(before);
    assertThat(before).isEqualTo(
        "hello ana|hola ana|HOLA ANA|walks|hey!|english|[S1, S2, S3]|7|5");
    Mapping mapping = mangle.mapping();
    assertThat(mapping.renamedClassCount()).isGreaterThan(5);
    assertThat(mapping.newClassName("p/Main")).isEqualTo("p/Main");
    assertThat(mapping.newMemberName("p/impl/English#toString()Ljava/lang/String;")).isEqualTo("toString");
    assertThat(mapping.newMemberName("p/Score#compareTo(Lp/Score;)I"))
        .as("not a library override (the bridge is)")
        .isNotEqualTo("compareTo");
    String walk = mapping.newMemberName("p/Animal#walk()Ljava/lang/String;");
    assertThat(mapping.newMemberName("p/Walker#walk()Ljava/lang/String;"))
        .as("interface method implemented through the superclass shares its name")
        .isEqualTo(walk);
  }

  @Test
  void keepNamesRulesAreRespected() throws Throwable {
    Fixture f = Fixture.of(KEEP + "\n-keepnames class p.impl.**", PROGRAM);
    ManglePass mangle = new ManglePass();
    f.run(new ShrinkPass(), mangle);
    assertThat(mangle.mapping().newClassName("p/impl/English")).isEqualTo("p/impl/English");
    assertThat(mangle.mapping().newClassName("p/Score")).isNotEqualTo("p/Score");
    assertThat(f.call("p.Main", "run")).asString().startsWith("hello ana|");
  }

  @Test
  void mappingIsWrittenInProGuardFormat() throws Exception {
    Fixture f = Fixture.of(KEEP, PROGRAM);
    ManglePass mangle = new ManglePass();
    f.run(new ShrinkPass(), mangle);
    StringWriter out = new StringWriter();
    MappingWriter.write(mangle.mapping(), out);
    String text = out.toString();
    assertThat(text).contains("p.Main -> p.Main:");
    assertThat(text.lines().filter(l -> !l.startsWith("#") && !l.isBlank()))
        .allMatch(l -> l.matches("\\S+ -> \\S+:") || l.matches("    \\S+ [^ ]+(\\(.*\\))? -> \\S+"),
            "class lines 'a.B -> c.d:' and indented member lines 'type name -> new'");
  }
}
