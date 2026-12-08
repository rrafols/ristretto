@import io.github.rrafols.ristretto.report.Views.*
@param ChangesPage page
@template.layout(title = "Changes", nav = "changes", root = "", content = @`
<section class="hero">
  <div>
    <h1>What changed, and why</h1>
    <p class="lead">Every change Ristretto made, grouped by type. Each group explains what the change does, why it was safe to make, what it changes when the program runs and what it costs. Byte counts per item are the passes' estimates; the <a href="index.html">Overview</a> has the exact totals measured from the class files.</p>
  </div>
</section>

@if(page.groups().isEmpty())
  <section class="card"><p class="empty">Nothing was changed.</p></section>
@else
  <nav class="toc">
    @for(var g : page.groups())<a href="#${g.id()}">${g.title()} <span class="muted">${g.count()}</span></a>@endfor
    @if(!page.instances().isEmpty())<a href="#instances">Smaller objects</a>@endif
    @if(page.blocked() > 0)<a href="#blocked">Not done <span class="muted">${page.blocked()}</span></a>@endif
  </nav>
  @for(var g : page.groups())
    <section class="card">@template.changegroup(g = g)</section>
  @endfor
@endif

@if(!page.instances().isEmpty())
<section class="card" id="instances">
  <h2>Smaller objects</h2>
  <p class="muted">Removing an instance field makes every object of the class smaller, but objects are padded to a multiple of 8 bytes, so a field only saves memory when it crosses that boundary. Estimates for a 64-bit HotSpot JVM with compressed references (heaps under 32 GB), with the classic 12-byte object header and with JDK 25's compact 8-byte header (<code>-XX:+UseCompactObjectHeaders</code>).</p>
  @template.instances(rows = page.instances())
</section>
@endif

@if(page.blocked() > 0)
<section class="card" id="blocked">
  <h2>Not done</h2>
  <p>${page.blocked()} optimizations were possible in principle but something prevented them. Grouped by reason, each with what it costs and what would unblock it; the <a href="advice.html">Advice</a> page ranks them.</p>
  @for(var g : page.blockedGroups())
    @template.blockedgroup(g = g)
  @endfor
</section>
@endif
`)
