package io.github.rrafols.ristretto.config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Everything a user can configure, merged from configuration files and command line flags. */
public final class Configuration {
  private final List<KeepRule> keepRules = new ArrayList<>();
  private final List<ClassSpec> assumeNoSideEffects = new ArrayList<>();
  private final List<Path> injars = new ArrayList<>();
  private final List<Path> outjars = new ArrayList<>();
  private final List<Path> libraryjars = new ArrayList<>();
  private final List<String> notes = new ArrayList<>();
  private final List<String> dontWarn = new ArrayList<>();
  private boolean shrink = true;
  private boolean optimize = true;
  private boolean obfuscate = true;
  private List<String> keepAttributes;
  private String repackageClasses;
  private String renameSourceFileAttribute;
  private Integer optimizationPasses;
  private boolean adaptClassStrings;
  private boolean allowAccessModification;

  public List<KeepRule> keepRules() {
    return keepRules;
  }

  public List<ClassSpec> assumeNoSideEffects() {
    return assumeNoSideEffects;
  }

  public List<Path> injars() {
    return injars;
  }

  public List<Path> outjars() {
    return outjars;
  }

  public List<Path> libraryjars() {
    return libraryjars;
  }

  /** Messages about directives that were ignored or partially supported. */
  public List<String> notes() {
    return notes;
  }

  public boolean shrink() {
    return shrink;
  }

  public void setShrink(boolean shrink) {
    this.shrink = shrink;
  }

  public boolean optimize() {
    return optimize;
  }

  public void setOptimize(boolean optimize) {
    this.optimize = optimize;
  }

  public boolean obfuscate() {
    return obfuscate;
  }

  public void setObfuscate(boolean obfuscate) {
    this.obfuscate = obfuscate;
  }

  /** Attribute name patterns from {@code -keepattributes}, or {@code null} if never given. */
  public List<String> keepAttributes() {
    return keepAttributes;
  }

  public void addKeepAttributes(List<String> patterns) {
    if (keepAttributes == null) {
      keepAttributes = new ArrayList<>();
    }
    keepAttributes.addAll(patterns);
  }

  public void addDontWarn(String filter) {
    dontWarn.add(filter);
  }

  /** True if warnings about this (dotted) class name are suppressed. */
  public boolean isDontWarn(String className) {
    for (String filter : dontWarn) {
      if (NameMatcher.classNames(filter).matches(className)) {
        return true;
      }
    }
    return false;
  }

  public String repackageClasses() {
    return repackageClasses;
  }

  public void setRepackageClasses(String repackageClasses) {
    this.repackageClasses = repackageClasses;
  }

  public String renameSourceFileAttribute() {
    return renameSourceFileAttribute;
  }

  public void setRenameSourceFileAttribute(String value) {
    this.renameSourceFileAttribute = value;
  }

  public Integer optimizationPasses() {
    return optimizationPasses;
  }

  public void setOptimizationPasses(Integer passes) {
    this.optimizationPasses = passes;
  }

  public boolean adaptClassStrings() {
    return adaptClassStrings;
  }

  public void setAdaptClassStrings(boolean adaptClassStrings) {
    this.adaptClassStrings = adaptClassStrings;
  }

  /** {@code -allowaccessmodification}: optimizations may widen the access of members. */
  public boolean allowAccessModification() {
    return allowAccessModification;
  }

  public void setAllowAccessModification(boolean allow) {
    this.allowAccessModification = allow;
  }
}
