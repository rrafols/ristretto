@import io.github.rrafols.ristretto.report.Views.ChangeGroup
@param ChangeGroup g
@param boolean open = true
@param boolean showItems = true
@param String root = ""
<article class="change change-${g.css()}" id="${g.id()}">
  <header>
    <h3><span class="badge ${g.css()}">${g.title()}</span></h3>
    <span class="change-count">${g.count()}</span>
    @if(!g.bytes().isEmpty())<span class="muted change-bytes">${g.bytes()}</span>@endif
  </header>
  <p class="change-what">${g.what()}</p>
  <details class="explain" open="${open}">
    <summary>Why it was safe, what it changes, what it costs</summary>
    <dl>
      <dt>Why it was safe</dt><dd>${g.whySafe()}</dd>
      <dt>Effect</dt><dd>${g.effect()}</dd>
      <dt>Trade-off</dt><dd>${g.tradeOff()}</dd>
    </dl>
  </details>
  @if(showItems && !g.items().isEmpty())
    @if(g.items().size() > 8)<div class="table-tools"><input type="search" class="filter" placeholder="Filter ${g.items().size()} items…" aria-label="Filter items"></div>@endif
    <table class="data compact change-items">
      <tbody>
      @for(var i : g.items())
        <tr>
          <td class="target">@template.link(link = i.target())</td>
          <td>${i.summary()}@if(!i.rewrites().isEmpty())<ul class="rewrites">@for(var r : i.rewrites())<li>@if(r.after().isEmpty())${r.before()}@else<code>${r.before()}</code> <span class="arrow">→</span> <code>${r.after()}</code>@if(!r.count().isEmpty()) <span class="muted">${r.count()}</span>@endif@endif</li>@endfor</ul>@endif@if(!i.impact().isEmpty())<p class="impact">${i.impact()}</p>@endif@if(!i.details().isEmpty())<ul class="item-details">@for(var d : i.details())<li>${d}</li>@endfor</ul>@endif@if(!i.evidence().isEmpty())<details class="evidence"><summary>Why it was allowed</summary><ul>@for(var v : i.evidence())<li>${v}</li>@endfor</ul></details>@endif</td>
          <td class="num nowrap">${i.bytes()}</td>
        </tr>
      @endfor
      </tbody>
    </table>
    @if(g.moreItems() > 0)<p class="muted">And ${g.moreItems()} more: the <a href="${root}passes.html">Passes</a> page lists every event.</p>@endif
  @endif
</article>
