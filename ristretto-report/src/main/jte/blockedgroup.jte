@import io.github.rrafols.ristretto.report.Views.BlockedGroup
@param BlockedGroup g
@param String root = ""
<article class="change change-blocked" id="${g.id()}">
  <header>
    <h3><span class="badge blocked">Not done</span> ${g.label()}</h3>
    <span class="change-count">${g.count()}</span>
  </header>
  <dl class="blocked-explain">
    <dt>What it costs</dt><dd>${g.effect()}</dd>
    <dt>What would unblock it</dt><dd>${g.unblock()}</dd>
  </dl>
  @if(g.items().size() > 8)<div class="table-tools"><input type="search" class="filter" placeholder="Filter ${g.items().size()} items…" aria-label="Filter items"></div>@endif
  <table class="data compact change-items">
    <tbody>
    @for(var i : g.items())
      <tr>
        <td class="target">@template.link(link = i.target())</td>
        <td>${i.summary()}@if(!i.why().isEmpty())<ul class="item-details">@for(var w : i.why())<li>${w}</li>@endfor</ul>@endif</td>
      </tr>
    @endfor
    </tbody>
  </table>
  @if(g.moreItems() > 0)<p class="muted">And ${g.moreItems()} more: the <a href="${root}passes.html">Passes</a> page lists every event.</p>@endif
  <p class="muted reason-code">Reason code <code>${g.code()}</code> (in report.json and the Passes page).</p>
</article>
