package io.github.rrafols.ristretto.config;

import io.github.rrafols.ristretto.config.Tokenizer.Token;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Opcodes;

/**
 * Parses the commonly used subset of ProGuard/R8 configuration syntax, so existing rule files
 * (including consumer rules shipped by libraries) work unchanged. Unsupported directives are
 * reported in {@link Configuration#notes()} and otherwise ignored.
 */
public final class ProGuardConfigParser {

  private static final Map<String, Integer> CLASS_ACCESS =
      Map.of(
          "public", Opcodes.ACC_PUBLIC,
          "final", Opcodes.ACC_FINAL,
          "abstract", Opcodes.ACC_ABSTRACT,
          "synthetic", Opcodes.ACC_SYNTHETIC);

  private static final Map<String, Integer> MEMBER_ACCESS =
      Map.ofEntries(
          Map.entry("public", Opcodes.ACC_PUBLIC),
          Map.entry("private", Opcodes.ACC_PRIVATE),
          Map.entry("protected", Opcodes.ACC_PROTECTED),
          Map.entry("static", Opcodes.ACC_STATIC),
          Map.entry("final", Opcodes.ACC_FINAL),
          Map.entry("synchronized", Opcodes.ACC_SYNCHRONIZED),
          Map.entry("volatile", Opcodes.ACC_VOLATILE),
          Map.entry("transient", Opcodes.ACC_TRANSIENT),
          Map.entry("bridge", Opcodes.ACC_BRIDGE),
          Map.entry("varargs", Opcodes.ACC_VARARGS),
          Map.entry("native", Opcodes.ACC_NATIVE),
          Map.entry("abstract", Opcodes.ACC_ABSTRACT),
          Map.entry("strictfp", Opcodes.ACC_STRICT),
          Map.entry("synthetic", Opcodes.ACC_SYNTHETIC));

  /** Directives that are accepted and have no effect on Ristretto. */
  private static final Set<String> HARMLESS =
      Set.of(
          "-verbose",
          "-dontnote",
          "-ignorewarnings",
          "-dontpreverify",
          "-dontusemixedcaseclassnames",
          "-dontskipnonpubliclibraryclasses",
          "-dontskipnonpubliclibraryclassmembers",
          "-skipnonpubliclibraryclasses",
          "-forceprocessing",
          "-keepparameternames",
          "-flattenpackagehierarchy",
          "-mergeinterfacesaggressively",
          "-overloadaggressively",
          "-useuniqueclassmembernames",
          "-keepkotlinmetadata",
          "-android",
          "-microedition",
          "-printseeds",
          "-printusage",
          "-printmapping",
          "-printconfiguration",
          "-dump",
          "-target",
          "-optimizations",
          "-whyareyoukeeping");

  private final Configuration config;
  private final String originName;
  private Path baseDir;
  private List<Token> tokens;
  private int pos;

  private ProGuardConfigParser(Configuration config, String originName, Path baseDir) {
    this.config = config;
    this.originName = originName;
    this.baseDir = baseDir;
  }

  /** Parses a configuration file into {@code config}. */
  public static void parse(Path file, Configuration config) {
    try {
      String text = Files.readString(file);
      Path base = file.toAbsolutePath().getParent();
      parse(text, file.getFileName().toString(), base, config);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Parses configuration text into {@code config}. */
  public static void parse(String text, String originName, Path baseDir, Configuration config) {
    ProGuardConfigParser p = new ProGuardConfigParser(config, originName, baseDir);
    p.tokens = Tokenizer.tokenize(text);
    p.run();
  }

  /** Convenience for tests and inline rules. */
  public static Configuration parse(String text) {
    Configuration c = new Configuration();
    parse(text, "<inline>", Path.of("."), c);
    return c;
  }

  private void run() {
    while (pos < tokens.size()) {
      Token t = next();
      if (t.is("@")) {
        include(nextWord().text());
      } else if (t.isDirective()) {
        directive(t);
      } else {
        config.notes().add(where(t) + ": unexpected '" + t.text() + "', skipped");
      }
    }
  }

  private void directive(Token t) {
    String d = t.text();
    switch (d) {
      case "-keep" -> keep(t, KeepRule.Kind.KEEP, false);
      case "-keepclassmembers" -> keep(t, KeepRule.Kind.KEEP_CLASS_MEMBERS, false);
      case "-keepclasseswithmembers" -> keep(t, KeepRule.Kind.KEEP_CLASSES_WITH_MEMBERS, false);
      case "-keepnames" -> keep(t, KeepRule.Kind.KEEP, true);
      case "-keepclassmembernames" -> keep(t, KeepRule.Kind.KEEP_CLASS_MEMBERS, true);
      case "-keepclasseswithmembernames" ->
          keep(t, KeepRule.Kind.KEEP_CLASSES_WITH_MEMBERS, true);
      case "-assumenosideeffects" -> config.assumeNoSideEffects().add(classSpec());
      case "-dontshrink" -> config.setShrink(false);
      case "-dontoptimize" -> config.setOptimize(false);
      case "-dontobfuscate" -> config.setObfuscate(false);
      case "-allowaccessmodification" -> config.setAllowAccessModification(true);
      case "-keepattributes" -> config.addKeepAttributes(optionalList());
      case "-dontwarn" -> {
        List<String> filter = optionalList();
        config.addDontWarn(filter.isEmpty() ? "**" : String.join(",", filter));
      }
      case "-repackageclasses" -> config.setRepackageClasses(optionalArgument(""));
      case "-renamesourcefileattribute" ->
          config.setRenameSourceFileAttribute(optionalArgument(""));
      case "-adaptclassstrings" -> {
        optionalList();
        config.setAdaptClassStrings(true);
      }
      case "-optimizationpasses" -> {
        Token n = nextWord();
        try {
          config.setOptimizationPasses(Integer.parseInt(n.text()));
        } catch (NumberFormatException e) {
          throw new ConfigException(where(n) + ": -optimizationpasses expects a number");
        }
      }
      case "-injars" -> config.injars().addAll(paths(t));
      case "-outjars" -> config.outjars().addAll(paths(t));
      case "-libraryjars" -> config.libraryjars().addAll(paths(t));
      case "-include" -> include(nextWord().text());
      case "-basedirectory" -> baseDir = baseDir.resolve(nextWord().text());
      default -> {
        skipArguments();
        if (!HARMLESS.contains(d)) {
          config.notes().add(where(t) + ": " + d + " is not supported yet and was ignored");
        }
      }
    }
  }

  private void keep(Token start, KeepRule.Kind kind, boolean names) {
    boolean allowShrinking = names;
    boolean allowOptimization = false;
    boolean allowObfuscation = false;
    StringBuilder text = new StringBuilder(start.text());
    while (peekIs(",")) {
      next();
      Token mod = nextWord();
      text.append(',').append(mod.text());
      switch (mod.text()) {
        case "allowshrinking" -> allowShrinking = true;
        case "allowoptimization" -> allowOptimization = true;
        case "allowobfuscation" -> allowObfuscation = true;
        case "includedescriptorclasses", "includecode", "allowaccessmodification" -> {}
        default ->
            config.notes().add(where(mod) + ": unknown keep modifier '" + mod.text() + "'");
      }
    }
    ClassSpec spec = classSpec();
    text.append(' ').append(spec.text());
    config
        .keepRules()
        .add(
            new KeepRule(
                kind,
                allowShrinking,
                allowOptimization,
                allowObfuscation,
                spec,
                where(start),
                text.toString()));
  }

  private ClassSpec classSpec() {
    StringBuilder text = new StringBuilder();
    NameMatcher annotation = null;
    if (peekIs("@") && !peekIs(1, "interface")) {
      next();
      String ann = nextWord().text();
      annotation = NameMatcher.classNames(ann);
      text.append('@').append(ann).append(' ');
    }
    int required = 0;
    int forbidden = 0;
    ClassSpec.ClassType type = null;
    boolean negatedType = false;
    while (type == null) {
      Token t = next();
      if (t.is("@") && peekIs("interface")) {
        next();
        type = ClassSpec.ClassType.ANNOTATION;
        text.append("@interface ");
        break;
      }
      if (t.is("!@") || (t.is("!") && peekIs("@"))) {
        if (t.is("!")) {
          next();
        }
        nextWord();
        type = ClassSpec.ClassType.ANNOTATION;
        negatedType = true;
        text.append("!@interface ");
        break;
      }
      String word = t.text();
      boolean negated = word.startsWith("!");
      String bare = negated ? word.substring(1) : word;
      text.append(word).append(' ');
      switch (bare) {
        case "class" -> type = ClassSpec.ClassType.CLASS;
        case "interface" -> type = ClassSpec.ClassType.INTERFACE;
        case "enum" -> type = ClassSpec.ClassType.ENUM;
        default -> {
          Integer flag = CLASS_ACCESS.get(bare);
          if (flag == null) {
            throw new ConfigException(
                where(t) + ": expected class, interface, enum or @interface but got '" + word + "'");
          }
          if (negated) {
            forbidden |= flag;
          } else {
            required |= flag;
          }
          continue;
        }
      }
      negatedType = negated;
    }
    String names = nameList();
    text.append(names);
    NameMatcher extendsAnnotation = null;
    NameMatcher extendsName = null;
    if (peekIs("extends") || peekIs("implements")) {
      text.append(' ').append(next().text());
      if (peekIs("@")) {
        next();
        String ann = nextWord().text();
        extendsAnnotation = NameMatcher.classNames(ann);
        text.append(" @").append(ann);
      }
      String sup = nextWord().text();
      extendsName = NameMatcher.classNames(sup);
      text.append(' ').append(sup);
    }
    List<MemberSpec> members = new ArrayList<>();
    if (peekIs("{")) {
      next();
      text.append(" {");
      while (!peekIs("}")) {
        if (pos >= tokens.size()) {
          throw new ConfigException(originName + ": missing '}'");
        }
        MemberSpec m = memberSpec();
        members.add(m);
        text.append(' ').append(m.text()).append(';');
      }
      next();
      text.append(" }");
    }
    return new ClassSpec(
        annotation,
        required,
        forbidden,
        type,
        negatedType,
        NameMatcher.classNames(names),
        extendsAnnotation,
        extendsName,
        members,
        text.toString());
  }

  private String nameList() {
    StringBuilder sb = new StringBuilder(nextWord().text());
    while (peekIs(",")) {
      next();
      sb.append(',').append(nextWord().text());
    }
    return sb.toString();
  }

  private MemberSpec memberSpec() {
    StringBuilder text = new StringBuilder();
    NameMatcher annotation = null;
    if (peekIs("@")) {
      next();
      String ann = nextWord().text();
      annotation = NameMatcher.classNames(ann);
      text.append('@').append(ann).append(' ');
    }
    int required = 0;
    int forbidden = 0;
    Token t = nextWord();
    while (true) {
      String word = t.text();
      boolean negated = word.startsWith("!");
      Integer flag = MEMBER_ACCESS.get(negated ? word.substring(1) : word);
      if (flag == null) {
        break;
      }
      if (negated) {
        forbidden |= flag;
      } else {
        required |= flag;
      }
      text.append(word).append(' ');
      t = nextWord();
    }
    MemberSpec spec;
    String first = t.text();
    if (first.equals("<methods>")) {
      text.append(first);
      spec = member(MemberSpec.Kind.ALL_METHODS, annotation, required, forbidden, null, null, null, text);
    } else if (first.equals("<fields>")) {
      text.append(first);
      spec = member(MemberSpec.Kind.ALL_FIELDS, annotation, required, forbidden, null, null, null, text);
    } else if (first.equals("*") && peekIs(";")) {
      text.append(first);
      spec = member(MemberSpec.Kind.ALL_MEMBERS, annotation, required, forbidden, null, null, null, text);
    } else if (first.equals("<init>") || peekIs("(")) {
      List<String> args = args();
      text.append("<init>(").append(String.join(",", args)).append(')');
      spec =
          member(
              MemberSpec.Kind.CONSTRUCTOR,
              annotation,
              required,
              forbidden,
              null,
              null,
              new ArgsMatcher(args),
              text);
    } else {
      String name = nextWord().text();
      if (peekIs("(")) {
        List<String> args = args();
        text.append(first).append(' ').append(name).append('(').append(String.join(",", args));
        text.append(')');
        spec =
            member(
                MemberSpec.Kind.METHOD,
                annotation,
                required,
                forbidden,
                NameMatcher.simpleNames(name),
                new TypeMatcher(first),
                new ArgsMatcher(args),
                text);
      } else {
        text.append(first).append(' ').append(name);
        spec =
            member(
                MemberSpec.Kind.FIELD,
                annotation,
                required,
                forbidden,
                NameMatcher.simpleNames(name),
                new TypeMatcher(first),
                null,
                text);
      }
    }
    // Skip "return ..." clauses (used by -assumevalues) up to the terminating ';'.
    while (pos < tokens.size() && !peekIs(";") && !peekIs("}")) {
      next();
    }
    if (peekIs(";")) {
      next();
    }
    return spec;
  }

  private static MemberSpec member(
      MemberSpec.Kind kind,
      NameMatcher annotation,
      int required,
      int forbidden,
      NameMatcher name,
      TypeMatcher type,
      ArgsMatcher args,
      StringBuilder text) {
    return new MemberSpec(kind, annotation, required, forbidden, name, type, args, text.toString());
  }

  private List<String> args() {
    expect("(");
    List<String> args = new ArrayList<>();
    while (!peekIs(")")) {
      args.add(nextWord().text());
      if (peekIs(",")) {
        next();
      }
    }
    next();
    return args;
  }

  /** A comma separated list that may be absent (next token is a directive or end of input). */
  private List<String> optionalList() {
    List<String> items = new ArrayList<>();
    if (pos >= tokens.size() || peekToken().isDirective() || peekIs("@")) {
      return items;
    }
    items.add(next().text());
    while (peekIs(",")) {
      next();
      items.add(next().text());
    }
    return items;
  }

  private String optionalArgument(String fallback) {
    if (pos >= tokens.size() || peekToken().isDirective()) {
      return fallback;
    }
    return next().text();
  }

  private List<Path> paths(Token directive) {
    List<Path> result = new ArrayList<>();
    Token t = nextWord();
    if (peekIs("(")) {
      while (!peekIs(")")) {
        next();
      }
      next();
      config.notes().add(where(t) + ": file filters on " + directive.text() + " are ignored");
    }
    for (String part : t.text().split(File.pathSeparator)) {
      if (part.isBlank()) {
        continue;
      }
      if (part.contains("<java.home>")) {
        config.notes().add(where(t) + ": JDK library jars are read from the JDK automatically");
        continue;
      }
      result.add(baseDir.resolve(part).normalize());
    }
    return result;
  }

  private void include(String file) {
    Path path = baseDir.resolve(file);
    if (!Files.exists(path)) {
      throw new ConfigException(originName + ": included file not found: " + path);
    }
    parse(path, config);
  }

  private void skipArguments() {
    int depth = 0;
    while (pos < tokens.size()) {
      Token t = peekToken();
      if (depth == 0 && (t.isDirective() || t.is("@"))) {
        return;
      }
      if (t.is("{")) {
        depth++;
      } else if (t.is("}")) {
        depth--;
      }
      pos++;
    }
  }

  private Token next() {
    if (pos >= tokens.size()) {
      throw new ConfigException(originName + ": unexpected end of configuration");
    }
    return tokens.get(pos++);
  }

  private Token nextWord() {
    Token t = next();
    if (!t.quoted() && t.text().length() == 1 && "{};(),@".contains(t.text())) {
      throw new ConfigException(where(t) + ": unexpected '" + t.text() + "'");
    }
    return t;
  }

  private void expect(String s) {
    Token t = next();
    if (!t.is(s)) {
      throw new ConfigException(where(t) + ": expected '" + s + "' but got '" + t.text() + "'");
    }
  }

  private Token peekToken() {
    return tokens.get(pos);
  }

  private boolean peekIs(String s) {
    return peekIs(0, s);
  }

  private boolean peekIs(int ahead, String s) {
    return pos + ahead < tokens.size() && tokens.get(pos + ahead).is(s);
  }

  private String where(Token t) {
    return originName + ":" + t.line();
  }
}
