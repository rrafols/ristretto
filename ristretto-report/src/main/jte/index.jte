@import io.github.rrafols.ristretto.report.Views.*
@param OverviewPage page
@template.layout(title = "Overview", nav = "overview", root = "", content = @`
<section class="hero">
  <div>
    <h1>Optimization report</h1>
    <p class="muted">
      @for(var i : page.inputs())<code>${i}</code> @endfor
      → <code>${page.output()}</code> · ristretto ${page.version()} · ${page.generated()} · ${page.totalTime()}
    </p>
  </div>
  <div class="hero-pills">
    @if(page.adviceCount() > 0)<a class="pill advice" href="advice.html">${page.adviceCount()} recommendations</a>@endif
    @if(page.warnings() > 0)<a class="pill warning" href="diagnostics.html">${page.warnings()} ${page.warnings() == 1 ? "warning" : "warnings"}</a>@endif
  </div>
</section>

<section class="tiles">
  @for(var m : page.headline())
    <div class="tile">
      <div class="tile-label">${m.label()}</div>
      <div class="tile-value">${m.after()}</div>
      <div class="tile-sub"><span class="muted">from ${m.before()}</span> <span class="delta ${m.changeCss()}">${m.change()}</span></div>
      <div class="meter" title="${m.barPct()}% of the original"><span style="width: ${m.barPct()}%"></span></div>
    </div>
  @endfor
</section>

<div class="grid two">
<section class="card">
  <h2>Where the savings come from</h2>
  <p class="muted">${page.savedTotal()}, measured by comparing every class file before and after.</p>
  @if(page.savings().isEmpty())
    <p class="empty">The class files did not get smaller.</p>
  @else
  <figure class="chart">$unsafe{page.savingsChart()}</figure>
  <table class="data savings">
    <tbody>
    @for(var s : page.savings())
      <tr>
        <td><strong>${s.cause()}</strong><div class="hint">${s.hint()}</div></td>
        <td class="num nowrap ${s.bytes().startsWith("+") ? "grew" : null}"><strong>${s.bytes()}</strong><div class="hint">${s.share()}</div></td>
      </tr>
    @endfor
    </tbody>
  </table>
  @endif
</section>

<section class="card">
  <h2>What it means</h2>
  @if(page.impact().isEmpty())
    <p class="empty">Nothing changed.</p>
  @else
  <ul class="impact">
    @for(var p : page.impact())
      <li><a href="${p.href()}"><strong>${p.value()}</strong></a> ${p.text()}</li>
    @endfor
  </ul>
  @endif
</section>
</div>

@if(!page.runtime().isEmpty())
<section class="card">
  <h2>At runtime</h2>
  <table class="data compact">
    <tbody>
    @for(var r : page.runtime())
      <tr>
        <td><span class="verdict-label ${r.css()}">${r.verdict()}</span></td>
        <td>${r.detail()}<div class="hint">${r.label()}</div></td>
        <td class="num nowrap">@if(r.findings() > 0)<a href="runtime.html" class="delta bad">${r.findings()} ${r.findings() == 1 ? "finding" : "findings"}</a>@else<span class="muted">no findings</span>@endif</td>
      </tr>
    @endfor
    </tbody>
  </table>
  <p><a href="runtime.html">Compilations, inlining and deoptimizations, original against optimized →</a></p>
</section>
@endif

@if(!page.changeGroups().isEmpty())
<section class="card">
  <h2>Changes by type</h2>
  <div class="change-grid">
  @for(var g : page.changeGroups())
    <a class="change-tile" href="changes.html#${g.id()}">
      <span class="badge ${g.css()}">${g.title()}</span>
      <span class="change-count">${g.count()}</span>
      <span class="hint">${g.what()}</span>
    </a>
  @endfor
  </div>
  <p><a href="changes.html">Why each change was safe, and what it costs →</a></p>
</section>
@endif

<div class="grid two">
<section class="card">
  <h2>Where the bytes go</h2>
  <p class="muted">Class file contents before and after (${page.breakdownTotalBefore()} → ${page.breakdownTotalAfter()}), parsed from the class files.</p>
  <figure class="chart">$unsafe{page.breakdownChart()}</figure>
  <table class="data breakdown">
    <thead><tr><th>Part</th><th class="num">Before</th><th class="num">After</th><th class="num">Change</th></tr></thead>
    <tbody>
    @for(var b : page.breakdown())
      <tr>
        <td><strong>${b.part()}</strong><div class="hint">${b.hint()}</div></td>
        <td class="num">${b.before()}</td>
        <td class="num">${b.after()}</td>
        <td class="num">${b.change()}</td>
      </tr>
    @endfor
    </tbody>
  </table>
</section>

<section class="card">
  <h2>Top recommendations</h2>
  @if(page.topAdvice().isEmpty())
    <p class="empty">Nothing to recommend. Nice.</p>
  @else
    @for(var a : page.topAdvice())
      @template.advicecard(a = a)
    @endfor
    @if(page.adviceCount() > page.topAdvice().size())<p><a href="advice.html">All ${page.adviceCount()} recommendations →</a></p>@endif
  @endif
</section>
</div>

<section class="card">
  <h2>What each pass did</h2>
  <table class="data">
    <thead><tr><th>Pass</th><th>Runs</th><th class="num">Events</th><th>Breakdown</th><th class="num">Saved</th><th class="num">Time</th></tr></thead>
    <tbody>
    @for(var p : page.passes())
      <tr>
        <td><a href="passes.html#${p.id()}"><strong>${p.id()}</strong></a><div class="hint">${p.title()}</div></td>
        <td>${p.runs()}</td>
        <td class="num">${p.events()}</td>
        <td>${p.counts()}</td>
        <td class="num">${p.bytes()}</td>
        <td class="num">${p.time()}</td>
      </tr>
    @endfor
    </tbody>
  </table>
</section>

<div class="grid two">
<section class="card">
  <h2>Inputs</h2>
  <table class="data">
    <thead><tr><th>Input</th><th class="num">Classes</th><th class="num">Size</th><th class="bars">Removed</th></tr></thead>
    <tbody>
    @for(var o : page.origins())
      <tr>
        <td><code>${o.origin()}</code></td>
        <td class="num">${o.classesBefore()} → ${o.classesAfter()}</td>
        <td class="num">${o.bytesBefore()} → ${o.bytesAfter()}</td>
        <td class="bars"><div class="bar removed" style="width: ${o.removedPct()}%"></div><span class="bar-label">${o.removedPct()}%</span></td>
      </tr>
    @endfor
    </tbody>
  </table>
</section>

<section class="card">
  <h2>Run</h2>
  <dl class="kv">
    @for(var kv : page.settings())<dt>${kv.key()}</dt><dd>${kv.value()}</dd>@endfor
  </dl>
  <h3>Time per phase</h3>
  <table class="data compact">
    <tbody>
    @for(var ph : page.phases())
      <tr><td>${ph.phase()}</td><td class="bars"><div class="bar phase" style="width: ${ph.pct()}%"></div></td><td class="num">${ph.time()}</td></tr>
    @endfor
    </tbody>
  </table>
  <h3>Events</h3>
  <p>@for(var k : page.kinds())<span class="badge ${k.css()}">${k.count()} ${k.kind()}</span> @endfor</p>
</section>
</div>
`)
