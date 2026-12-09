@import io.github.rrafols.ristretto.report.Views.*
@param CodePage page
@template.layout(title = page.title(), nav = "runtime", root = "../", content = @`
<section class="hero">
  <div>
    <p class="crumbs"><a href="../runtime.html">Runtime</a> / <a href="${page.runtimeHref()}">Machine code</a></p>
    <h1>Bytecode and machine code</h1>
    <p>@template.link(link = page.method()) <span class="muted">· ${page.runtime()}</span></p>
    <p class="summary">Click a bytecode instruction to highlight the machine code that comes from it, or a line of machine code to find its bytecode. The links come from the debug information HotSpot keeps in the machine code, so they are exact. Disassembler: ${page.disassembler()}.</p>
  </div>
</section>

@for(var side : page.sides())
<section class="card xref" id="${side.id()}">
  <h2>${side.label()} <span class="muted">· ${side.compiled()}</span></h2>
  <p class="hint">${side.coverage()}</p>
  <div class="xref-cols">
    <div class="xref-col xref-bc">
      <h3>Bytecode</h3>
      <pre class="code bc">@for(var i : side.bytecode())@if(!i.source().isEmpty())<span class="bc-src">${i.source()}</span>@endif<span class="${i.points() > 0 ? "line bc-line linked" : "line bc-line"}" data-bci="${i.bci()}"><span class="bc-bci">${i.bci()}</span> ${i.text()}@for(var k : i.marks()) <span class="asm-key asm-${k}">${k}</span>@endfor</span>@endfor</pre>
    </div>
    <div class="xref-col xref-mc">
      <h3>Machine code</h3>
      <pre class="code asm">@for(var l : side.machine())<span class="line ${l.css()}" data-bcis="${l.bcis()}">@for(var n : l.notes())<span class="asm-note">; ${n}</span>@endfor<span class="asm-addr">${l.address()}</span> ${l.code()}</span>@endfor</pre>
    </div>
  </div>
</section>
@endfor
<p class="hint">Marked: <span class="asm-key asm-call">Java and runtime calls</span> <span class="asm-key asm-trap">uncommon traps</span> <span class="asm-key asm-poll">safepoint polls</span> <span class="asm-key asm-check">implicit checks</span></p>
`)
