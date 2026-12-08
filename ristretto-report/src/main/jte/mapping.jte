@import io.github.rrafols.ristretto.report.Views.*
@param MappingPage page
@template.layout(title = "Mapping", nav = "mapping", root = "", content = @`
<h1>Name mapping</h1>
@if(!page.enabled())
  <p class="empty">Renaming was disabled for this run.</p>
@else
<p class="lead">${page.renamedClasses()} classes and ${page.renamedMembers()} members renamed. Use <code>--mapping file.txt</code> to write the full mapping in ProGuard format (compatible with retrace tools).</p>
@if(!page.keptPackages().isEmpty())
<h2>Packages that kept their names</h2>
<dl class="kv">@for(var kv : page.keptPackages())<dt><code>${kv.key()}</code></dt><dd>${kv.value()}</dd>@endfor</dl>
@endif
<h2>Classes</h2>
<div class="table-tools"><input type="search" class="filter" placeholder="Filter by original or new name…" aria-label="Filter rows"></div>
<table class="data sortable">
  <thead><tr><th>Original</th><th>Renamed to</th><th>Input</th></tr></thead>
  <tbody>
  @for(var r : page.rows())
    <tr><td>@template.link(link = r.original())</td><td>@if(r.changed())<code>${r.renamed()}</code>@else<span class="muted">unchanged</span>@endif</td><td>${r.origin()}</td></tr>
  @endfor
  </tbody>
</table>
@endif
`)
