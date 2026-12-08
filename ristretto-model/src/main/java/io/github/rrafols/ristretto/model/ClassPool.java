package io.github.rrafols.ristretto.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;

/**
 * All classes known to a run. Program classes are fully loaded and mutable; library classes are
 * loaded lazily, without code, and never change. Iteration order is always sorted by name so that
 * every run is deterministic.
 */
public final class ClassPool {
  private final Map<String, ClassInfo> program = new TreeMap<>();
  private final Map<String, Optional<ClassInfo>> libraryCache = new HashMap<>();
  private final LibraryProvider libraries;
  private final List<Resource> resources = new ArrayList<>();
  private final Map<String, Set<String>> missing = new TreeMap<>();
  private Hierarchy hierarchy;

  public ClassPool(LibraryProvider libraries) {
    this.libraries = libraries;
  }

  /** Adds a program class; returns false if a class with that name already exists. */
  public boolean addProgramClass(ClassInfo info) {
    if (program.containsKey(info.name())) {
      return false;
    }
    program.put(info.name(), info);
    invalidateHierarchy();
    return true;
  }

  /** Finds a program or library class; {@code null} if unknown or an array type. */
  public ClassInfo get(String internalName) {
    if (internalName == null || internalName.startsWith("[")) {
      return null;
    }
    ClassInfo c = program.get(internalName);
    return c != null ? c : library(internalName);
  }

  public ClassInfo programClass(String internalName) {
    return program.get(internalName);
  }

  public boolean isProgram(String internalName) {
    return program.containsKey(internalName);
  }

  private ClassInfo library(String internalName) {
    return libraryCache
        .computeIfAbsent(
            internalName,
            name -> {
              LibraryProvider.Found found = libraries.find(name);
              if (found == null) {
                return Optional.empty();
              }
              RClassNode node = new RClassNode();
              new ClassReader(found.bytes())
                  .accept(
                      node,
                      ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
              return Optional.of(new ClassInfo(node, true, name, found.origin(), null));
            })
        .orElse(null);
  }

  public Collection<ClassInfo> programClasses() {
    return Collections.unmodifiableCollection(program.values());
  }

  /** A snapshot that can be iterated while classes are removed. */
  public List<ClassInfo> programClassList() {
    return new ArrayList<>(program.values());
  }

  public int programClassCount() {
    return program.size();
  }

  public void removeProgramClass(String internalName) {
    program.remove(internalName);
    invalidateHierarchy();
  }

  /** Replaces every program class, used after renaming. */
  public void replaceProgramClasses(Collection<ClassInfo> classes) {
    program.clear();
    for (ClassInfo c : classes) {
      program.put(c.name(), c);
    }
    invalidateHierarchy();
  }

  public List<Resource> resources() {
    return resources;
  }

  public void setResources(List<Resource> newResources) {
    resources.clear();
    resources.addAll(newResources);
  }

  /** Records that {@code className} was referenced (from {@code fromId}) but could not be found. */
  public void reportMissing(String className, String fromId) {
    missing.computeIfAbsent(className, k -> new TreeSet<>()).add(fromId == null ? "?" : fromId);
  }

  public Map<String, Set<String>> missing() {
    return Collections.unmodifiableMap(missing);
  }

  public Hierarchy hierarchy() {
    if (hierarchy == null) {
      hierarchy = new Hierarchy(this);
    }
    return hierarchy;
  }

  public void invalidateHierarchy() {
    hierarchy = null;
  }
}
