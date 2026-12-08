@import io.github.rrafols.ristretto.report.Views.*
@param ClassPage page
@template.layout(title = page.simpleName(), nav = "explorer", root = "../", content = @`
<section class="hero">
  <div>
    <p class="crumbs"><a href="../explorer.html">Explorer</a> / ${page.packageName()}</p>
    <h1><span class="kind">${page.kind()}</span> ${page.name()}</h1>
    <p>
      <span class="badge ${page.fateCss()}">${page.fate()}</span>
      @if(!page.newName().isEmpty())<span class="arrow">→</span> <code>${page.newName()}</code>@endif
      <span class="muted">· from ${page.origin()} · ${page.sizeBefore()} → ${page.sizeAfter()}</span> <span class="delta">${page.sizeChange()}</span>
    </p>
    <p class="summary">${page.summary()}</p>
  </div>
</section>

@if(!page.changeGroups().isEmpty() || page.instanceSize() != null || !page.blocked().isEmpty())
<section class="card">
  <h2>What changed and why</h2>
  @for(var g : page.changeGroups())
    @template.changegroup(g = g, open = false, root = "../")
  @endfor
  @if(page.instanceSize() != null)
    <article class="change change-removed">
      <header><h3><span class="badge removed">Smaller objects</span></h3></header>
      <p class="change-what">Instance fields were removed, so every object of this class takes less memory. Estimated for 64-bit HotSpot with compressed references; objects are padded to a multiple of 8 bytes.</p>
      @template.instances(rows = java.util.List.of(page.instanceSize()))
    </article>
  @endif
  @if(!page.blocked().isEmpty())
    <article class="change change-blocked">
      <header><h3><span class="badge blocked">Not done</span></h3><span class="change-count">${page.blocked().size()}</span></header>
      <p class="change-what">Optimizations that were possible in principle but were blocked. See <a href="../advice.html">Advice</a> for how to unblock them.</p>
      <table class="data compact change-items">
        <tbody>
        @for(var b : page.blocked())
          <tr><td class="target">@template.link(link = b.target())</td><td>${b.summary()}@if(!b.detail().isEmpty())<div class="detail">${b.detail()}</div>@endif</td></tr>
        @endfor
        </tbody>
      </table>
    </article>
  @endif
</section>
@endif

@if(!page.sizeSteps().isEmpty())
<section class="card">
  <h2>Size, step by step</h2>
  <p class="muted">The class file measured after every pass that changed it (exact, uncompressed). See <a href="../passes.html">Passes</a> for what each pass does.</p>
  <table class="data compact">
    <thead><tr><th>Step</th><th>Run</th><th class="num">Size</th><th class="num">Change</th><th>Where</th></tr></thead>
    <tbody>
    @for(var s : page.sizeSteps())
      <tr><td>${s.step()}</td><td>${s.round()}</td><td class="num">${s.size()}</td><td class="num"><span class="delta ${s.changeCss()}">${s.change()}</span></td><td class="why">${s.parts()}</td></tr>
    @endfor
    </tbody>
  </table>
</section>
@endif

@if(!page.runtimeMethods().isEmpty())
<section class="card">
  <h2>At runtime</h2>
  <p class="muted">What the JIT did with this class's methods, original → optimized (first runtime on the <a href="../runtime.html">Runtime</a> page).</p>
  <table class="data compact">
    <thead><tr><th>Method</th><th class="num">Samples</th><th>Tier</th><th class="num">C2 code</th><th>Notes</th></tr></thead>
    <tbody>
    @for(var m : page.runtimeMethods())
      <tr>
        <td class="target">@template.link(link = m.method())</td>
        <td class="num nowrap">${m.samples()}</td>
        <td class="nowrap">${m.tierBefore()} → <span class="delta ${m.tierCss()}">${m.tierAfter()}</span></td>
        <td class="num nowrap">${m.codeBefore()}@if(!m.codeAfter().isEmpty()) → ${m.codeAfter()}@endif</td>
        <td class="why">${m.note()}</td>
      </tr>
    @endfor
    </tbody>
  </table>
</section>
@endif

<div class="grid two">
<section class="card">
  <h2>Hierarchy</h2>
  <dl class="kv">
    @if(page.superClass() != null)<dt>extends</dt><dd>@template.link(link = page.superClass())</dd>@endif
    @if(!page.interfaces().isEmpty())<dt>implements</dt><dd>@for(var i : page.interfaces())<div>@template.link(link = i)</div>@endfor</dd>@endif
    @if(!page.subclasses().isEmpty())<dt>subtypes</dt><dd>@for(var s : page.subclasses())<div>@template.link(link = s)</div>@endfor</dd>@endif
  </dl>
</section>
<section class="card">
  <h2>Why it is in the output</h2>
  @if(page.whyKept().isEmpty())
    @if(page.fate().equals("removed"))<p>It was removed: nothing reachable uses it. See the events below.</p>@else<p class="muted">No chain recorded.</p>@endif
  @else
    <ol class="chain">
    @for(var step : page.whyKept())
      <li>@template.link(link = step.item())@if(!step.phrase().isEmpty()) <span class="phrase">${step.phrase()}</span>@endif@if(!step.detail().isEmpty()) <code class="rule">${step.detail()}</code>@endif</li>
    @endfor
    </ol>
  @endif
  @if(page.nameReason() != null)<p class="note">Name kept: ${page.nameReason()}</p>@endif
</section>
</div>

<section class="card">
  <h2>Members</h2>
  <table class="data">
    <thead><tr><th>Member</th><th>Fate</th><th>New name</th><th>Why</th></tr></thead>
    <tbody>
    @for(var m : page.members())
      <tr id="${m.anchor()}">
        <td><span class="kind">${m.kind()}</span> <code>${m.signature()}</code></td>
        <td><span class="badge ${m.fateCss()}">${m.fate()}</span>@if(m.hasDiff()) <a href="#diff-${m.anchor()}">diff</a>@endif</td>
        <td><code>${m.newName()}</code></td>
        <td class="why">${m.note()}</td>
      </tr>
    @endfor
    </tbody>
  </table>
</section>

@if(!page.diffs().isEmpty())
<section class="card">
  <h2>Code changes</h2>
  <p class="muted">Bytecode before and after optimization, shown with the original names. Lines starting with − were removed, + were added.</p>
  @for(var d : page.diffs())
    <details class="diff" id="${d.anchor()}" open>
      <summary><code>${d.signature()}</code> <span class="add">+${d.added()}</span> <span class="del">−${d.removed()}</span></summary>
      @if(!d.changes().isEmpty())<ul class="changes">@for(var c : d.changes())<li>${c}</li>@endfor</ul>@endif
      <pre class="code">@for(var l : d.lines())<span class="line ${l.css()}"><span class="mark">${l.marker()}</span>${l.text()}</span>@endfor</pre>
    </details>
  @endfor
</section>
@endif

<section class="card">
  <h2>Events</h2>
  @template.events(events = page.events())
</section>
`)
