@import io.github.rrafols.ristretto.report.Views.*
@param PassesPage page
@template.layout(title = "Passes", nav = "passes", root = "", content = @`
<h1>Passes</h1>
<p class="lead">The pipeline, in order. Optimization passes run in rounds, because each change can enable others (an inlined constant folds a branch, which makes code unreachable, which the next shrink removes).</p>
<nav class="toc">@for(var s : page.sections())<a href="#${s.id()}">${s.id()}</a>@endfor</nav>
@for(var s : page.sections())
<section class="card" id="${s.id()}">
  <h2>${s.id()} <span class="muted">· ${s.title()}</span></h2>
  <p>${s.description()}</p>
  <div class="row">
    <div>
      <table class="data compact">
        <thead><tr><th>Run</th><th class="num">Events</th><th>Changed</th><th class="num">Time</th></tr></thead>
        <tbody>
        @for(var r : s.runs())<tr><td>${r.round()}</td><td class="num">${r.events()}</td><td>${r.changed() ? "yes" : "no"}</td><td class="num">${r.time()}</td></tr>@endfor
        </tbody>
      </table>
    </div>
    <div>
      <p>@for(var k : s.kinds())<span class="badge ${k.css()}">${k.count()} ${k.kind()}</span> @endfor</p>
      @if(!s.bytes().isEmpty())<p class="muted">Estimated savings: ${s.bytes()}</p>@endif
    </div>
  </div>
  @if(s.totalEvents() > s.events().size())<p class="muted">Showing the first ${s.events().size()} of ${s.totalEvents()} events; every event also appears on its class page.</p>@endif
  @template.events(events = s.events(), showPass = false)
</section>
@endfor
`)
