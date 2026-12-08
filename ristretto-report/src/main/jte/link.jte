@import io.github.rrafols.ristretto.report.Views.Link
@param Link link
@if(link != null)@if(link.href() == null)<span class="nolink">${link.text()}</span>@else<a href="${link.href()}">${link.text()}</a>@endif@endif
