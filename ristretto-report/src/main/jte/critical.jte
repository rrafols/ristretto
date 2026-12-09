@import io.github.rrafols.ristretto.report.Views.*
@param CriticalPage page
@template.layout(title = "Critical methods", nav = "critical", root = "", content = @`
<h1>Critical methods</h1>
<p class="lead">${page.basis()}</p>
@if(page.rows().isEmpty())
  <p class="empty">No methods to rank.</p>
@else
@if(!page.chart().isEmpty())<section class="card"><figure class="chart">$unsafe{page.chart()}</figure></section>@endif
<div class="table-tools"><input type="search" class="filter" placeholder="Filter methods…" aria-label="Filter rows"></div>
<table class="data sortable">
  <thead><tr>
    <th class="num">#</th><th>Method</th>
    @if(page.hasProfile())<th>Samples</th>@else<th class="num">Score</th>@endif
    <th class="num">Instructions</th><th class="num">Call sites</th><th class="num">Loops</th><th>Fate</th><th>What was done</th><th>What was blocked</th>
  </tr></thead>
  <tbody>
  @for(var r : page.rows())
    <tr>
      <td class="num">${r.rank()}</td>
      <td class="target">@template.link(link = r.method())</td>
      @if(page.hasProfile())<td class="nowrap">${r.samples()}</td>@else<td class="num">${r.score()}</td>@endif
      <td class="num nowrap">${r.sizeBefore()} → ${r.sizeAfter()}</td>
      <td class="num">${r.fanIn()}</td>
      <td class="num">${r.loops()}</td>
      <td><span class="badge ${r.fateCss()}">${r.fate()}</span></td>
      <td>@for(var c : r.changes())<div>${c}</div>@endfor</td>
      <td>@for(var b : r.blocked())<div class="blocked-text">${b}</div>@endfor</td>
    </tr>
  @endfor
  </tbody>
</table>
@endif
`)
