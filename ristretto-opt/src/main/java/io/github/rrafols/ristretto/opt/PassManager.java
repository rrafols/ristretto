package io.github.rrafols.ristretto.opt;

import io.github.rrafols.ristretto.journal.PassRun;
import java.util.function.IntConsumer;

/** Runs passes, timing them and recording which events each one produced. */
public final class PassManager {
  private final PassContext ctx;
  private final IntConsumer afterRun;

  public PassManager(PassContext ctx) {
    this(ctx, run -> {});
  }

  /** {@code afterRun} receives the index of each pass run in the journal, once it has finished. */
  public PassManager(PassContext ctx, IntConsumer afterRun) {
    this.ctx = ctx;
    this.afterRun = afterRun;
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
    afterRun.accept(ctx.journal().passRuns().size() - 1);
    return changed;
  }
}
