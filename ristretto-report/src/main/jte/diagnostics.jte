@import io.github.rrafols.ristretto.report.Views.*
@param DiagnosticsPage page
@template.layout(title = "Diagnostics", nav = "diagnostics", root = "", content = @`
<h1>Diagnostics</h1>
@if(!page.verifyErrors().isEmpty())
<section class="card danger">
  <h2>Verification errors</h2>
  <ul>@for(var v : page.verifyErrors())<li><code>${v}</code></li>@endfor</ul>
</section>
@endif
<h2>Warnings</h2>
@template.events(events = page.warnings())
<h2>Notes</h2>
@template.events(events = page.notes())
`)
