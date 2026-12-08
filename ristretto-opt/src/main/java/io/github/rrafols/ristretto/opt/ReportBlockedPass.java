package io.github.rrafols.ristretto.opt;

/**
 * Journals what the optimization rounds could not do (e.g. call sites that were never inlined),
 * once the rounds have converged, so the report only lists findings that still hold.
 */
public final class ReportBlockedPass implements Pass {

  @Override
  public String id() {
    return "missed-optimizations";
  }

  @Override
  public String title() {
    return "Collect optimizations that were blocked";
  }

  @Override
  public boolean run(PassContext ctx) {
    ctx.flushDeferred();
    return false;
  }
}
