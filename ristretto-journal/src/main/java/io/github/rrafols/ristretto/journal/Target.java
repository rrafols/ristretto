package io.github.rrafols.ristretto.journal;

import java.util.Comparator;

/**
 * Identifies the subject of an event using <em>original</em> (pre-mangling) names, so that the
 * report can always relate events back to the code the user wrote.
 *
 * <p>Id formats:
 *
 * <ul>
 *   <li>class: internal name, {@code com/example/Foo}
 *   <li>method: {@code com/example/Foo#bar(I)V}
 *   <li>field: {@code com/example/Foo#count:I}
 *   <li>resource: the path inside the jar
 * </ul>
 */
public record Target(TargetKind kind, String id) implements Comparable<Target> {

  public static final Target PROGRAM = new Target(TargetKind.PROGRAM, "");

  private static final Comparator<Target> ORDER =
      Comparator.comparing(Target::kind).thenComparing(Target::id);

  public static Target ofClass(String internalName) {
    return new Target(TargetKind.CLASS, internalName);
  }

  public static Target ofMethod(String owner, String name, String desc) {
    return new Target(TargetKind.METHOD, Ids.method(owner, name, desc));
  }

  public static Target ofField(String owner, String name, String desc) {
    return new Target(TargetKind.FIELD, Ids.field(owner, name, desc));
  }

  public static Target ofResource(String path) {
    return new Target(TargetKind.RESOURCE, path);
  }

  /** Builds a target from any id: class, method or field. */
  public static Target ofId(String id) {
    if (Ids.isMethod(id)) {
      return new Target(TargetKind.METHOD, id);
    }
    if (Ids.isField(id)) {
      return new Target(TargetKind.FIELD, id);
    }
    return ofClass(id);
  }

  /** The class this target belongs to, or {@code null} for program/resource targets. */
  public String ownerClass() {
    return switch (kind) {
      case CLASS -> id;
      case METHOD, FIELD -> Ids.owner(id);
      default -> null;
    };
  }

  /** Human readable form, e.g. {@code com.example.Foo.bar(int)}. */
  public String display() {
    return switch (kind) {
      case PROGRAM -> "program";
      case RESOURCE -> id;
      default -> JavaNames.pretty(id);
    };
  }

  @Override
  public int compareTo(Target o) {
    return ORDER.compare(this, o);
  }
}
