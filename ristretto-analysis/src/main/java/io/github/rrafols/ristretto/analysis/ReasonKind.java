package io.github.rrafols.ristretto.analysis;

/** Why something is live. Each kind has a short phrase used to render "why kept" chains. */
public enum ReasonKind {
  KEEP_RULE("kept by rule"),
  ENTRY_POINT("entry point"),
  SERVICE("service provider"),
  REFLECTION("used via reflection"),
  CALLED("called from"),
  VIRTUAL_DISPATCH("may be called through a virtual call from"),
  LIBRARY_OVERRIDE("overrides a library method, may be called by the library"),
  REFERENCED("referenced from"),
  INSTANTIATED("instantiated in"),
  SUPERTYPE("supertype of"),
  MEMBER_OWNER("declares the live member"),
  CLASS_INIT("static initializer of"),
  DESCRIPTOR("appears in the signature of"),
  ANNOTATION("annotation used by"),
  SERIALIZATION("serialization hook of"),
  ENUM("enum support method of"),
  LAMBDA("implemented by a lambda in"),
  NEST("nest host of"),
  IMPLICIT("required by the JVM");

  private final String phrase;

  ReasonKind(String phrase) {
    this.phrase = phrase;
  }

  public String phrase() {
    return phrase;
  }

  /** True for reasons that start a chain (nothing caused them). */
  public boolean isRoot() {
    return this == KEEP_RULE || this == ENTRY_POINT || this == SERVICE || this == REFLECTION;
  }
}
