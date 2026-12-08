@import io.github.rrafols.ristretto.report.Views.EventRow
@import java.util.List
@param List<EventRow> events
@param boolean showPass = true
@if(events.isEmpty())
  <p class="empty">Nothing recorded.</p>
@else
<div class="table-tools"><input type="search" class="filter" placeholder="Filter ${events.size()} rows…" aria-label="Filter rows"></div>
<table class="data sortable">
  <thead><tr><th>Kind</th>@if(showPass)<th>Pass</th>@endif<th>Round</th><th>Target</th><th>What happened</th><th class="num">Saved</th></tr></thead>
  <tbody>
  @for(var e : events)
    <tr>
      <td><span class="badge ${e.kindCss()}">${e.kind()}</span></td>
      @if(showPass)<td class="nowrap">${e.pass()}</td>@endif
      <td class="nowrap">${e.round()}</td>
      <td class="target">@template.link(link = e.target())</td>
      <td>${e.summary()}@if(!e.detail().isEmpty())<details><summary>details</summary><div class="detail">${e.detail()}</div></details>@endif</td>
      <td class="num nowrap">${e.bytes()}</td>
    </tr>
  @endfor
  </tbody>
</table>
@endif
