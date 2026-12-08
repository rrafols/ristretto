package io.github.rrafols.ristretto.analysis;

import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;

/** Annotation helpers. */
public final class Annotations {
  private Annotations() {}

  /** Dotted type names of all (visible and invisible) annotations. */
  @SafeVarargs
  public static List<String> typeNames(List<AnnotationNode>... lists) {
    List<String> names = new ArrayList<>();
    for (List<AnnotationNode> list : lists) {
      if (list != null) {
        for (AnnotationNode a : list) {
          names.add(Type.getType(a.desc).getClassName());
        }
      }
    }
    return names;
  }
}
