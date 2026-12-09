// Ristretto report: search, table filtering and sorting. No dependencies, works from file://.
(function () {
  "use strict";
  var root = document.body.getAttribute("data-root") || "";

  // ---- Class search
  var input = document.getElementById("search");
  var results = document.getElementById("search-results");
  var index = window.RISTRETTO_INDEX || [];
  var selected = -1;

  function render(query) {
    results.innerHTML = "";
    selected = -1;
    if (!query) { results.classList.remove("open"); return; }
    var q = query.toLowerCase();
    var hits = [];
    for (var i = 0; i < index.length && hits.length < 40; i++) {
      var e = index[i];
      var name = e.n.toLowerCase();
      var mangled = (e.m || "").toLowerCase();
      if (name.indexOf(q) >= 0 || (mangled && mangled.indexOf(q) >= 0)) {
        hits.push(e);
      }
    }
    hits.sort(function (a, b) {
      var as = a.n.toLowerCase().endsWith(q) ? 0 : 1;
      var bs = b.n.toLowerCase().endsWith(q) ? 0 : 1;
      return as - bs || a.n.length - b.n.length;
    });
    hits.forEach(function (e) {
      var a = document.createElement("a");
      a.href = root + e.u;
      var left = document.createElement("span");
      left.textContent = e.n + (e.m ? "  →  " + e.m : "");
      var right = document.createElement("span");
      right.className = "badge " + e.f;
      right.textContent = e.f;
      a.appendChild(left);
      a.appendChild(right);
      results.appendChild(a);
    });
    if (!hits.length) {
      var none = document.createElement("a");
      none.textContent = "No class matches";
      results.appendChild(none);
    }
    results.classList.add("open");
  }

  if (input) {
    input.addEventListener("input", function () { render(input.value.trim()); });
    input.addEventListener("keydown", function (ev) {
      var links = results.querySelectorAll("a[href]");
      if (ev.key === "ArrowDown" || ev.key === "ArrowUp") {
        ev.preventDefault();
        if (!links.length) return;
        if (selected >= 0) links[selected].classList.remove("sel");
        selected = (selected + (ev.key === "ArrowDown" ? 1 : links.length - 1)) % links.length;
        links[selected].classList.add("sel");
      } else if (ev.key === "Enter" && links.length) {
        window.location.href = links[Math.max(0, selected)].href;
      } else if (ev.key === "Escape") {
        input.value = "";
        render("");
      }
    });
    document.addEventListener("click", function (ev) {
      if (!results.contains(ev.target) && ev.target !== input) results.classList.remove("open");
    });
    document.addEventListener("keydown", function (ev) {
      if (ev.key === "/" && document.activeElement !== input && !(ev.target instanceof HTMLInputElement)) {
        ev.preventDefault();
        input.focus();
      }
    });
  }

  // ---- Table filters: an input.filter filters the next table
  document.querySelectorAll("input.filter").forEach(function (f) {
    var tools = f.closest(".table-tools");
    var table = tools ? tools.nextElementSibling : null;
    while (table && table.tagName !== "TABLE") table = table.nextElementSibling;
    if (!table) return;
    f.addEventListener("input", function () {
      var q = f.value.toLowerCase();
      table.querySelectorAll("tbody tr").forEach(function (tr) {
        tr.classList.toggle("hidden", q && tr.textContent.toLowerCase().indexOf(q) < 0);
      });
    });
  });

  // ---- Explorer filter: filters class rows and opens matching packages
  document.querySelectorAll("input.filter-tree").forEach(function (f) {
    f.addEventListener("input", function () {
      var q = f.value.toLowerCase();
      document.querySelectorAll("details.pkg").forEach(function (d) {
        var any = false;
        d.querySelectorAll("tbody tr").forEach(function (tr) {
          var match = !q || (tr.getAttribute("data-name") || "").toLowerCase().indexOf(q) >= 0;
          tr.classList.toggle("hidden", !match);
          any = any || match;
        });
        d.classList.toggle("hidden", !any);
        d.open = !!q && any;
      });
    });
  });
  document.querySelectorAll("button.expand-all").forEach(function (b) {
    b.addEventListener("click", function () {
      var all = document.querySelectorAll("details.pkg");
      var open = b.textContent === "Expand all";
      all.forEach(function (d) { d.open = open; });
      b.textContent = open ? "Collapse all" : "Expand all";
    });
  });

  // ---- Chart tooltips: every mark has data-tip; shown on hover and on keyboard focus
  var tip = document.createElement("div");
  tip.id = "viz-tip";
  tip.setAttribute("role", "tooltip");
  document.body.appendChild(tip);
  function showTip(el, x, y) {
    tip.textContent = el.getAttribute("data-tip"); // text only: names come from the program
    tip.style.display = "block";
    var w = tip.offsetWidth, h = tip.offsetHeight;
    tip.style.left = Math.min(x + 14, window.innerWidth - w - 8) + "px";
    tip.style.top = (y + h + 20 > window.innerHeight ? y - h - 12 : y + 14) + "px";
  }
  function hideTip() { tip.style.display = "none"; }
  document.querySelectorAll(".viz-mark[data-tip]").forEach(function (el) {
    el.addEventListener("pointermove", function (ev) { showTip(el, ev.clientX, ev.clientY); });
    el.addEventListener("pointerleave", hideTip);
    el.addEventListener("focus", function () {
      var r = el.getBoundingClientRect();
      showTip(el, r.left + r.width / 2, r.top + r.height / 2);
    });
    el.addEventListener("blur", hideTip);
  });

  // ---- Sortable tables
  function cellValue(td) {
    var s = td.getAttribute("data-sort");
    if (s !== null) return parseFloat(s);
    var t = td.textContent.trim().replace(/[≈,]/g, "").replace("−", "-");
    var m = t.match(/^(-?\d+(\.\d+)?)\s*(B|KB|MB)?/);
    if (m) {
      var v = parseFloat(m[1]);
      if (m[3] === "KB") v *= 1024;
      if (m[3] === "MB") v *= 1024 * 1024;
      return v;
    }
    return t.toLowerCase();
  }
  document.querySelectorAll("table.sortable").forEach(function (table) {
    table.querySelectorAll("thead th").forEach(function (th, col) {
      th.addEventListener("click", function () {
        var asc = !th.classList.contains("asc");
        table.querySelectorAll("thead th").forEach(function (h) { h.classList.remove("asc", "desc"); });
        th.classList.add(asc ? "asc" : "desc");
        var body = table.tBodies[0];
        var rows = Array.prototype.slice.call(body.rows);
        rows.sort(function (a, b) {
          var x = cellValue(a.cells[col]);
          var y = cellValue(b.cells[col]);
          if (typeof x === "number" && typeof y === "number") return asc ? x - y : y - x;
          return asc ? String(x).localeCompare(String(y)) : String(y).localeCompare(String(x));
        });
        rows.forEach(function (r) { body.appendChild(r); });
      });
    });
  });

  // ---- Open the diff a member link points to
  function openTarget() {
    var id = decodeURIComponent(location.hash.slice(1));
    var el = id && document.getElementById(id);
    if (el && el.tagName === "DETAILS") el.open = true;
  }
  window.addEventListener("hashchange", openTarget);
  openTarget();

  // ---- Bytecode next to machine code: click either side to highlight the other.
  Array.prototype.forEach.call(document.querySelectorAll(".xref"), function (box) {
    box.addEventListener("click", function (e) {
      var bc = e.target.closest("[data-bci]");
      var mc = bc ? null : e.target.closest("[data-bcis]");
      var bcis = bc ? [bc.getAttribute("data-bci")]
          : mc ? mc.getAttribute("data-bcis").split(" ").filter(Boolean) : [];
      if (!bcis.length) { return; }
      Array.prototype.forEach.call(box.querySelectorAll(".hl"), function (x) { x.classList.remove("hl"); });
      Array.prototype.forEach.call(box.querySelectorAll("[data-bci],[data-bcis]"), function (x) {
        var own = x.hasAttribute("data-bci") ? [x.getAttribute("data-bci")]
            : x.getAttribute("data-bcis").split(" ");
        for (var k = 0; k < bcis.length; k++) {
          if (own.indexOf(bcis[k]) >= 0) { x.classList.add("hl"); return; }
        }
      });
      var other = box.querySelector(bc ? ".xref-mc pre" : ".xref-bc pre");
      var first = other && other.querySelector(".hl");
      if (first) { other.scrollTop = Math.max(0, first.offsetTop - 60); }
    });
  });
})();
