package io.github.rrafols.ristretto.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReachabilityTest {

  private static final String KEEP_MAIN = "-keep class p.Main { public static void main(java.lang.String[]); }";

  @Test
  void onlyCodeReachableFromRootsIsLive() {
    Program p =
        Program.sources()
            .add("p/Main.java", "package p; public class Main { public static void main(String[] a) { new A().used(); } }")
            .add("p/A.java", "package p; public class A { public void used() {} public void unused() {} }")
            .add("p/B.java", "package p; public class B { public void never() {} }")
            .rules(KEEP_MAIN)
            .load();
    ReachabilityResult r = p.reachability();
    assertThat(r.liveClasses()).contains("p/Main", "p/A").doesNotContain("p/B");
    assertThat(r.isLive("p/A#used()V")).isTrue();
    assertThat(r.isLive("p/A#unused()V")).isFalse();
  }

  @Test
  void whyChainLeadsBackToTheKeepRule() {
    Program p =
        Program.sources()
            .add("p/Main.java", "package p; public class Main { public static void main(String[] a) { Helper.help(); } }")
            .add("p/Helper.java", "package p; class Helper { static void help() { Deep.deep(); } }")
            .add("p/Deep.java", "package p; class Deep { static void deep() {} }")
            .rules(KEEP_MAIN)
            .load();
    ReachabilityResult r = p.reachability();
    var chain = r.whyChain("p/Deep#deep()V");
    assertThat(chain).extracting(ReachabilityResult.ChainLink::id)
        .containsSubsequence("p/Deep#deep()V", "p/Helper#help()V", "p/Main#main([Ljava/lang/String;)V");
    assertThat(chain.get(chain.size() - 1).reason().kind()).isEqualTo(ReasonKind.KEEP_RULE);
  }

  @Test
  void virtualCallsOnlyReachInstantiatedImplementations() {
    Program p =
        Program.sources()
            .add("p/Main.java",
                "package p; public class Main { public static void main(String[] a) { Task t = new Fast(); t.run(); } }")
            .add("p/Task.java", "package p; interface Task { void run(); }")
            .add("p/Fast.java", "package p; class Fast implements Task { public void run() {} }")
            .add("p/Slow.java", "package p; class Slow implements Task { public void run() {} }")
            .rules(KEEP_MAIN)
            .load();
    ReachabilityResult r = p.reachability();
    assertThat(r.isLive("p/Fast#run()V")).isTrue();
    assertThat(r.liveClasses()).doesNotContain("p/Slow");
  }

  @Test
  void manifestMainClassIsAnEntryPoint() {
    Program p =
        Program.sources()
            .add("p/App.java", "package p; public class App { public static void main(String[] a) {} }")
            .mainClass("p.App")
            .load();
    assertThat(p.reachability().isLive("p/App#main([Ljava/lang/String;)V")).isTrue();
    assertThat(p.keep.has("p/App", KeepInfo.Flag.NO_OBFUSCATE)).isTrue();
  }

  @Test
  void constantClassForNameKeepsTheClassAndItsName() {
    Program p =
        Program.sources()
            .add("p/Main.java", """
                package p;
                public class Main {
                  public static void main(String[] a) throws Exception {
                    Class.forName("p.Plugin").getDeclaredConstructor().newInstance();
                  }
                }""")
            .add("p/Plugin.java", "package p; public class Plugin { public Plugin() {} }")
            .rules(KEEP_MAIN)
            .load();
    ReachabilityResult r = p.reachability();
    assertThat(r.liveClasses()).contains("p/Plugin");
    assertThat(r.isLive("p/Plugin#<init>()V")).as("constructor resolved through forName").isTrue();
    assertThat(p.keep.has("p/Plugin", KeepInfo.Flag.NO_OBFUSCATE)).isTrue();
    assertThat(p.events("reflection.dynamic")).isEmpty();
  }

  @Test
  void computedReflectionIsReported() {
    Program p =
        Program.sources()
            .add("p/Main.java", """
                package p;
                public class Main {
                  public static void main(String[] a) throws Exception { Class.forName(a[0]); }
                }""")
            .rules(KEEP_MAIN)
            .load();
    p.reachability();
    assertThat(p.events("reflection.dynamic")).hasSize(1);
  }

  @Test
  void serviceProvidersAreKept() {
    Program p =
        Program.sources()
            .add("p/Main.java", """
                package p;
                public class Main {
                  public static void main(String[] a) { java.util.ServiceLoader.load(Spi.class).forEach(Spi::go); }
                }""")
            .add("p/Spi.java", "package p; public interface Spi { void go(); }")
            .add("p/Impl.java", "package p; public class Impl implements Spi { public void go() {} }")
            .resource("META-INF/services/p.Spi", "p.Impl\n")
            .rules(KEEP_MAIN)
            .load();
    ReachabilityResult r = p.reachability();
    assertThat(r.isLive("p/Impl#<init>()V")).isTrue();
    assertThat(r.isLive("p/Impl#go()V")).isTrue();
  }

  @Test
  void serializableFieldsKeepTheirNames() {
    Program p =
        Program.sources()
            .add("p/Main.java", "package p; public class Main { public static void main(String[] a) { new Data(); } }")
            .add("p/Data.java", """
                package p;
                class Data implements java.io.Serializable {
                  private static final long serialVersionUID = 1L;
                  int count;
                  transient int cache;
                  static int shared;
                }""")
            .rules(KEEP_MAIN)
            .load();
    ReachabilityResult r = p.reachability();
    assertThat(r.isLive("p/Data#count:I")).isTrue();
    assertThat(p.keep.has("p/Data#count:I", KeepInfo.Flag.NO_OBFUSCATE)).isTrue();
    assertThat(p.keep.has("p/Data#serialVersionUID:J", KeepInfo.Flag.NO_OBFUSCATE)).isTrue();
    assertThat(p.keep.has("p/Data#cache:I", KeepInfo.Flag.NO_OBFUSCATE)).as("transient").isFalse();
    assertThat(p.keep.has("p/Data#shared:I", KeepInfo.Flag.NO_OBFUSCATE)).as("static").isFalse();
  }

  @Test
  void enumSupportMethodsAreKept() {
    Program p =
        Program.sources()
            .add("p/Main.java", "package p; public class Main { public static void main(String[] a) { System.out.println(Color.RED); } }")
            .add("p/Color.java", "package p; enum Color { RED, GREEN }")
            .rules(KEEP_MAIN)
            .load();
    ReachabilityResult r = p.reachability();
    assertThat(r.isLive("p/Color#values()[Lp/Color;")).isTrue();
    assertThat(r.isLive("p/Color#valueOf(Ljava/lang/String;)Lp/Color;")).isTrue();
  }

  @Test
  void recordsWithGeneratedToStringKeepTheirNamesAndTheirEnclosingClass() {
    Program p =
        Program.sources()
            .add("p/Main.java", "package p; public class Main { public static void main(String[] a) { System.out.println(new Outer.Point(1, 2)); } }")
            .add("p/Outer.java", "package p; class Outer { record Point(int x, int y) {} }")
            .rules(KEEP_MAIN)
            .load();
    p.reachability();
    assertThat(p.keep.has("p/Outer$Point", KeepInfo.Flag.NO_OBFUSCATE)).isTrue();
    assertThat(p.keep.has("p/Outer", KeepInfo.Flag.NO_OBFUSCATE)).isTrue();
  }

  @Test
  void readingClassNamesIsReported() {
    Program p =
        Program.sources()
            .add("p/Main.java", "package p; public class Main { public static void main(String[] a) { System.out.println(new Main().getClass().getSimpleName()); } }")
            .rules(KEEP_MAIN)
            .load();
    p.reachability();
    assertThat(p.events("reflection.class-name")).hasSize(1);
  }

  @Test
  void keepRuleMatchesOnlyTheRequestedMembers() {
    Program p =
        Program.sources()
            .add("p/api/Client.java", """
                package p.api;
                public class Client {
                  public void call() {}
                  void internal() {}
                }""")
            .rules("-keep public class p.api.** { public *; }")
            .load();
    ReachabilityResult r = p.reachability();
    assertThat(r.isLive("p/api/Client#call()V")).isTrue();
    assertThat(r.isLive("p/api/Client#internal()V")).isFalse();
    assertThat(p.keep.ruleMatches().values().iterator().next()).contains("p/api/Client");
  }
}
