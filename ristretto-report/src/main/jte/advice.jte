@import io.github.rrafols.ristretto.report.Views.*
@param AdvicePage page
@template.layout(title = "Advice", nav = "advice", root = "", content = @`
<h1>Recommendations</h1>
<p class="lead">What Ristretto noticed while optimizing, why it matters, and what you can change in your code or configuration so the problem goes away at the source.</p>
<p>@for(var k : page.bySeverity())<span class="badge sev-${k.css()}">${k.count()} ${k.kind()}</span> @endfor</p>
@if(page.items().isEmpty())
  <p class="empty">Nothing to recommend.</p>
@else
  <div class="advice-list">
  @for(var a : page.items())
    @template.advicecard(a = a)
  @endfor
  </div>
@endif
`)
