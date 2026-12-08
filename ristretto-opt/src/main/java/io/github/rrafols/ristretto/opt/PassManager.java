package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.journal.PassRun;

/** Runs passes, timing them and recording which events each one produced. */
public final class PassManager {
  private final PassContext ctx;

  public PassManager(PassContext ctx) {
    this.ctx = ctx;
  }

  public boolean run(Pass pass) {
    int first = ctx.journal().size();
    long start = System.nanoTime();
    boolean changed = pass.run(ctx);
    long nanos = System.nanoTime() - start;
    ctx.journal()
        .addPassRun(
            new PassRun(
                pass.id(), pass.title(), ctx.round(), nanos, first, ctx.journal().size(), changed));
    return changed;
  }
}
