@import io.github.rrafols.ristretto.report.Views.InstanceSizeView
@import java.util.List
@param List<InstanceSizeView> rows
<table class="data">
  <thead><tr><th>Class</th><th>Instance fields</th><th class="num">Classic header (12 B)</th><th class="num">Compact header (8 B)</th></tr></thead>
  <tbody>
  @for(var r : rows)
    <tr>
      <td class="target">@template.link(link = r.cls())</td>
      <td>${r.fields()}@if(!r.note().isEmpty())<div class="hint">${r.note()}</div>@endif</td>
      <td class="num">${r.classic()}<div class="hint">${r.classicChange()}</div></td>
      <td class="num">${r.compact()}<div class="hint">${r.compactChange()}</div></td>
    </tr>
  @endfor
  </tbody>
</table>
