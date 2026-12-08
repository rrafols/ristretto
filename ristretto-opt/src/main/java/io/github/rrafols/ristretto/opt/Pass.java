package io.github.rrafols.ristretto.opt;

/** One step of the pipeline. Passes record what they do in the journal of the context. */
public interface Pass {

  /** Short stable id, used in reports and to enable/disable the pass. */
  String id();

  /** One line describing what the pass does. */
  String title();

  /** Runs the pass; returns true if the program changed. */
  boolean run(PassContext ctx);
}
