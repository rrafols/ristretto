@import io.github.rrafols.ristretto.report.Views.*
@param RemovedPage page
@template.layout(title = "Removed", nav = "removed", root = "", content = @`
<h1>Removed</h1>
<p class="lead">${page.classCount()} classes and ${page.memberCount()} members removed (≈${page.bytes()}). "Initial" means never used; later rounds mean the item became unused after optimizations.</p>
<h2>Classes</h2>
@if(page.classes().isEmpty())<p class="empty">No classes removed.</p>@else
<div class="table-tools"><input type="search" class="filter" placeholder="Filter classes…" aria-label="Filter rows"></div>
<table class="data sortable">
  <thead><tr><th>Class</th><th>Input</th><th>Round</th><th>Why</th><th class="num">Size</th></tr></thead>
  <tbody>
  @for(var r : page.classes())
    <tr><td class="target">@template.link(link = r.item())</td><td>${r.origin()}</td><td>${r.round()}</td><td>${r.why()}</td><td class="num" data-sort="${r.rawBytes()}">${r.bytes()}</td></tr>
  @endfor
  </tbody>
</table>
@endif
<h2>Members</h2>
@if(page.members().isEmpty())<p class="empty">No members removed.</p>@else
<div class="table-tools"><input type="search" class="filter" placeholder="Filter members…" aria-label="Filter rows"></div>
<table class="data sortable">
  <thead><tr><th>Member</th><th>Kind</th><th>Round</th><th>Why</th><th class="num">Size</th></tr></thead>
  <tbody>
  @for(var r : page.members())
    <tr><td class="target">@template.link(link = r.item())</td><td>${r.kind()}</td><td>${r.round()}</td><td>${r.why()}</td><td class="num" data-sort="${r.rawBytes()}">≈${r.bytes()}</td></tr>
  @endfor
  </tbody>
</table>
@endif
`)
