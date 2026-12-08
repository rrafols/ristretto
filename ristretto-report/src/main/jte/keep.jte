@import io.github.rrafols.ristretto.report.Views.*
@param KeepPage page
@template.layout(title = "Keep rules", nav = "keep", root = "", content = @`
<h1>Keep rules and entry points</h1>
<p class="lead">Everything in the output is there because it is reachable from one of these. Every class page shows the full chain from an entry point to the class.</p>
<h2>Rules</h2>
@if(page.rules().isEmpty())<p class="empty">No keep rules were given; entry points come from the manifest and service files.</p>@else
<table class="data">
  <thead><tr><th>Rule</th><th class="num">Matches</th><th>Examples</th></tr></thead>
  <tbody>
  @for(var r : page.rules())
    <tr>
      <td><code class="rule">${r.text()}</code><div class="hint">${r.origin()}</div>@if(!r.note().isEmpty())<span class="badge warning">${r.note()}</span>@endif</td>
      <td class="num">${r.matches()}</td>
      <td>@for(var l : r.sample())<div>@template.link(link = l)</div>@endfor</td>
    </tr>
  @endfor
  </tbody>
</table>
@endif
<h2>Reflection</h2>
@if(page.reflection().isEmpty())<p class="empty">No reflective calls found.</p>@else
<table class="data sortable">
  <thead><tr><th>In method</th><th>API</th><th>Argument</th><th>Kept automatically</th></tr></thead>
  <tbody>
  @for(var r : page.reflection())
    <tr class="${r.dynamic() ? "row-warning" : null}">
      <td class="target">@template.link(link = r.method())</td><td>${r.api()}</td>
      <td><code>${r.argument()}</code></td>
      <td>@if(r.target() != null)@template.link(link = r.target())@elseif(r.dynamic())<span class="badge warning">needs a -keep rule</span>@else<span class="muted">not in the program</span>@endif</td>
    </tr>
  @endfor
  </tbody>
</table>
@endif
<h2>Roots</h2>
<p class="muted">Items that may never be removed (first 500).</p>
@template.events(events = page.entryPoints(), showPass = false)
`)
