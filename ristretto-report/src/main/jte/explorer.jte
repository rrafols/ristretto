@import io.github.rrafols.ristretto.report.Views.*
@param ExplorerPage page
@template.layout(title = "Explorer", nav = "explorer", root = "", content = @`
<h1>Explorer</h1>
<p class="lead">${page.total()} classes in ${page.packages().size()} packages: <span class="badge kept">${page.kept()} in output</span> <span class="badge removed">${page.removed()} removed</span></p>
<div class="table-tools"><input type="search" class="filter-tree" placeholder="Filter classes…" aria-label="Filter classes"><button type="button" class="expand-all">Expand all</button></div>
<div class="tree">
@for(var p : page.packages())
  <details class="pkg">
    <summary>
      <span class="pkg-name">${p.name()}</span>
      @if(!p.newName().isEmpty())<span class="arrow">→</span> <code>${p.newName()}</code>@endif
      <span class="pkg-counts"><span class="badge kept">${p.kept()}</span> <span class="badge removed">${p.removed()}</span></span>
      <span class="stack"><span class="kept" style="flex-grow: ${p.kept()}"></span><span class="removed" style="flex-grow: ${p.removed()}"></span></span>
    </summary>
    @if(p.keptReason() != null)<p class="note">Package name kept because ${p.keptReason()}.</p>@endif
    <table class="data compact">
      <thead><tr><th>Class</th><th>Fate</th><th>New name</th><th class="num">Size</th><th class="num">Change</th><th class="num">Events</th></tr></thead>
      <tbody>
      @for(var c : p.classes())
        <tr data-name="${c.link().text()}">
          <td>@template.link(link = c.link())</td>
          <td><span class="badge ${c.fateCss()}">${c.fate()}</span></td>
          <td><code>${c.newName()}</code></td>
          <td class="num nowrap">${c.sizeBefore()} → ${c.sizeAfter()}</td>
          <td class="num">${c.change()}</td>
          <td class="num">${c.changes()}</td>
        </tr>
      @endfor
      </tbody>
    </table>
  </details>
@endfor
</div>
`)
