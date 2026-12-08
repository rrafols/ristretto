@import io.github.rrafols.ristretto.report.Views.*
@param RuntimePage page
@template.layout(title = "Runtime", nav = "runtime", root = "", content = @`
<section class="hero">
  <div>
    <h1>At runtime</h1>
    <p class="lead">The original and the optimized program, run on the same machine and compared through what the JIT compiler did with them: compilations, inlining decisions, deoptimizations and time. The timed runs alternate the two versions and run without recording; a separate run of each records the JIT with JFR.</p>
  </div>
</section>

@if(!page.enabled())
<section class="card">
  <h2>Not measured in this run</h2>
  <p>Run Ristretto with <code>--jit</code> to run both versions of the program and compare them. It needs a main class (the manifest's <code>Main-Class</code>, or <code>--main</code>) and a workload that exercises the code you care about:</p>
  <pre class="code"><span class="line">ristretto --in app.jar --out app-min.jar --report report/ \</span><span class="line">  --jit --jit-args "input.txt 1000" --jit-runs 5 \</span><span class="line">  --runtime /path/to/another/jdk</span></pre>
  <p>You get: whether the optimized program is faster or slower beyond noise; compilations, failed compilations and deoptimizations, original against optimized; for every method Ristretto inlined, whether HotSpot inlined it anyway; and the environment the numbers come from. The JFR recordings are kept with the report.</p>
</section>
@else
<p class="muted">Workload: <code>${page.workload()}</code></p>
@if(page.runtimes().size() > 1)
  <nav class="toc">@for(var r : page.runtimes())<a href="#${r.id()}">${r.label()}</a>@endfor</nav>
@endif
@for(var r : page.runtimes())
<section class="card" id="${r.id()}">
  <h2>${r.label()}</h2>
  @if(r.problem() != null)
    <p class="note">${r.problem()}</p>
  @else
    <p class="verdict"><span class="verdict-label ${r.verdictCss()}">${r.verdict()}</span> ${r.verdictDetail()}</p>
    <figure class="chart">$unsafe{r.timingChart()}</figure>

    <div class="grid two">
      <div>
        <h3>Original against optimized</h3>
        <table class="data compact">
          <thead><tr><th></th><th class="num">Original</th><th class="num">Optimized</th><th class="num">Change</th></tr></thead>
          <tbody>
          @for(var c : r.comparison())
            <tr>
              <td><strong>${c.metric()}</strong><div class="hint">${c.hint()}</div></td>
              <td class="num">${c.original()}</td>
              <td class="num">${c.optimized()}</td>
              <td class="num"><span class="delta ${c.changeCss()}">${c.change()}</span></td>
            </tr>
          @endfor
          </tbody>
        </table>
      </div>
      <div>
        <h3>Environment</h3>
        <p class="hint">The same program compiles differently on another JVM version, CPU, GC or set of flags. These numbers hold for this environment only.</p>
        <dl class="kv">@for(var kv : r.environment())<dt>${kv.key()}</dt><dd>${kv.value()}</dd>@endfor</dl>
        <p class="hint">JFR recordings, for JDK Mission Control or <code>jfr print</code>:
          @for(var l : r.recordings())@template.link(link = l) @endfor</p>
      </div>
    </div>

    <h3>Findings</h3>
    @if(r.findings().isEmpty())
      <p class="empty">Nothing stands out: no new compilation failures, deoptimizations or lost inlining.</p>
    @else
      @for(var f : r.findings())
        <article class="advice sev-${f.severity()}">
          <header><span class="sev">${f.severity()}</span><span class="cat">${f.code()}</span><h3>${f.title()}</h3></header>
          <p class="what">${f.detail()}</p>
          @if(f.method() != null)<p>@template.link(link = f.method())</p>@endif
        </article>
      @endfor
    @endif

    @if(!r.inlining().isEmpty())
    <h3>Ristretto's inlining against HotSpot's</h3>
    <p class="muted">For each method Ristretto inlined, what HotSpot did with it in the <em>original</em> program. Where C2 already inlined it, the gain is warm-up and size; where C2 refused, Ristretto removed a call that compiled code still made.</p>
    <p>@for(var k : r.inliningCounts())<span class="badge verdict-${k.css()}">${k.count()} × ${k.kind()}</span> @endfor</p>
    <table class="data">
      <thead><tr><th>Method</th><th>HotSpot</th><th>What it means</th></tr></thead>
      <tbody>
      @for(var v : r.inlining())
        <tr>
          <td class="target">@template.link(link = v.callee())</td>
          <td class="nowrap"><span class="badge verdict-${v.css()}">${v.verdict()}</span></td>
          <td>${v.text()}@if(!v.evidence().isEmpty())<ul class="item-details">@for(var e : v.evidence())<li>${e}</li>@endfor</ul>@endif</td>
        </tr>
      @endfor
      </tbody>
    </table>
    @endif

    @if(!r.timelineChart().isEmpty())
    <h3>Compilations over time</h3>
    <p class="muted">When the JIT compiled each of the busiest program methods, in the original and the optimized program, on the same time axis (time since JVM start). Methods Ristretto inlined appear only in the original. Hover a mark for details; the table below has the same methods.</p>
    <figure class="chart">$unsafe{r.timelineChart()}</figure>
    @endif

    <h3>Program methods</h3>
    <p class="muted">Highest tier reached, when C2 first compiled the method (time since JVM start) and the size of its C2 machine code. Samples are CPU samples where the method was on the stack.</p>
    @if(r.methods().isEmpty())
      <p class="empty">The JIT did not compile any program method.</p>
    @else
    <div class="table-tools"><input type="search" class="filter" placeholder="Filter ${r.methods().size()} methods…" aria-label="Filter methods"></div>
    <table class="data sortable">
      <thead><tr><th>Method</th><th class="num">Samples</th><th>Tier</th><th class="num">C2 at</th><th class="num">C2 code</th><th>Notes</th></tr></thead>
      <tbody>
      @for(var m : r.methods())
        <tr>
          <td class="target">@template.link(link = m.method())</td>
          <td class="num nowrap">${m.samples()}</td>
          <td class="nowrap">${m.tierBefore()} → <span class="delta ${m.tierCss()}">${m.tierAfter()}</span></td>
          <td class="num nowrap">${m.c2Before()}@if(!m.c2After().isEmpty()) → ${m.c2After()}@endif</td>
          <td class="num nowrap">${m.codeBefore()}@if(!m.codeAfter().isEmpty()) → ${m.codeAfter()}@endif</td>
          <td class="why">${m.note()}</td>
        </tr>
      @endfor
      </tbody>
    </table>
    @endif
  @endif
</section>
@endfor
@endif
`)
