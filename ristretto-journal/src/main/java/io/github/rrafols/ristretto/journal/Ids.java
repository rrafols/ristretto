package io.github.rrafols.ristretto.journal;

/** Helpers for the string ids used to identify classes and members across the whole pipeline. */
public final class Ids {
  private Ids() {}

  public static String method(String owner, String name, String desc) {
    return owner + '#' + name + desc;
  }

  public static String field(String owner, String name, String desc) {
    return owner + '#' + name + ':' + desc;
  }

  public static boolean isMember(String id) {
    return id.indexOf('#') >= 0;
  }

  public static boolean isMethod(String id) {
    int hash = id.indexOf('#');
    return hash >= 0 && id.indexOf('(', hash) >= 0;
  }

  public static boolean isField(String id) {
    return isMember(id) && !isMethod(id);
  }

  /** The class part of an id (the id itself for classes). */
  public static String owner(String id) {
    int hash = id.indexOf('#');
    return hash < 0 ? id : id.substring(0, hash);
  }

  /** The member name of a method or field id. */
  public static String memberName(String id) {
    int hash = id.indexOf('#');
    String rest = id.substring(hash + 1);
    int end = rest.indexOf('(');
    if (end < 0) {
      end = rest.lastIndexOf(':');
    }
    return rest.substring(0, end);
  }

  /** The descriptor of a method or field id. */
  public static String memberDesc(String id) {
    int hash = id.indexOf('#');
    String rest = id.substring(hash + 1);
    int paren = rest.indexOf('(');
    if (paren >= 0) {
      return rest.substring(paren);
    }
    return rest.substring(rest.lastIndexOf(':') + 1);
  }

  /** {@code name + desc}, the part of a method id that identifies it inside a class. */
  public static String memberSignature(String id) {
    return id.substring(id.indexOf('#') + 1);
  }
}
