@import io.github.rrafols.ristretto.report.Views.AdviceView
@param AdviceView a
<article class="advice sev-${a.severity()}">
  <header>
    <span class="sev">${a.severity()}</span>
    <span class="cat">${a.category()}</span>
    <h3>${a.title()}</h3>
  </header>
  @if(!a.what().isEmpty())<p class="what">${a.what()}</p>@endif
  @if(!a.why().isEmpty())<p><strong>Why it matters.</strong> ${a.why()}</p>@endif
  @if(!a.how().isEmpty())<p class="how"><strong>How to avoid it.</strong> ${a.how()}</p>@endif
  @if(!a.targets().isEmpty())
    <ul class="targets">
      @for(var t : a.targets())<li>@template.link(link = t)</li>@endfor
      @if(a.moreTargets() > 0)<li class="muted">and ${a.moreTargets()} more</li>@endif
    </ul>
  @endif
</article>
