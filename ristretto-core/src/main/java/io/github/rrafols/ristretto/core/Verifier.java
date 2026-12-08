package io.github.rrafols.ristretto.core;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.SimpleVerifier;

/**
 * Type-checks every method of the output with ASM's verifier, loading (but never initializing)
 * classes from the output and the library jars.
 */
final class Verifier {
  private static final int MAX_ERRORS = 100;

  private Verifier() {}

  static List<String> verify(Map<String, byte[]> classes, Path output, List<Path> libraries) {
    List<String> errors = new ArrayList<>();
    List<URL> urls = new ArrayList<>();
    try {
      urls.add(output.toUri().toURL());
      for (Path lib : libraries) {
        urls.add(lib.toUri().toURL());
      }
    } catch (IOException e) {
      errors.add("Could not set up verification: " + e.getMessage());
      return errors;
    }
    try (URLClassLoader loader =
        new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
      for (Map.Entry<String, byte[]> e : classes.entrySet()) {
        ClassNode cn = new ClassNode();
        new ClassReader(e.getValue()).accept(cn, ClassReader.SKIP_DEBUG);
        List<Type> interfaces = cn.interfaces.stream().map(Type::getObjectType).toList();
        for (MethodNode m : cn.methods) {
          if (m.instructions.size() == 0) {
            continue;
          }
          SimpleVerifier verifier =
              new SimpleVerifier(
                  Type.getObjectType(cn.name),
                  cn.superName == null ? null : Type.getObjectType(cn.superName),
                  interfaces,
                  (cn.access & Opcodes.ACC_INTERFACE) != 0);
          verifier.setClassLoader(loader);
          try {
            new Analyzer<BasicValue>(verifier).analyze(cn.name, m);
          } catch (AnalyzerException ex) {
            errors.add(cn.name.replace('/', '.') + "." + m.name + m.desc + ": " + ex.getMessage());
          } catch (RuntimeException | LinkageError ex) {
            // Missing library classes make some checks impossible; not an error in the output.
          }
          if (errors.size() >= MAX_ERRORS) {
            return errors;
          }
        }
      }
    } catch (IOException e) {
      errors.add("Could not close verification class loader: " + e.getMessage());
    }
    return errors;
  }
}
