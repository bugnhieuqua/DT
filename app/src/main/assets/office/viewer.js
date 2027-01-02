(function () {
  "use strict";

  var params = new URLSearchParams(window.location.search);
  var mode = params.get("mode") || "";
  var ext = (params.get("ext") || "").toLowerCase();
  var theme = params.get("theme") || "light";
  var stage = document.getElementById("stage");
  var statusEl = document.getElementById("status");
  var sheetTabsEl = document.getElementById("sheet-tabs");

  var MAX_SHEET_ROWS = 1500;
  var hits = [];
  var activeHitIdx = -1;
  var currentWorkbook = null;

  function setStatus(msg, isError) {
    statusEl.textContent = msg;
    statusEl.className = "status" + (isError ? " error" : "");
    statusEl.classList.toggle("hidden", !msg);
  }

  window.dtSetTheme = function (isDark) {
    document.documentElement.dataset.theme = isDark ? "dark" : "light";
  };
  window.dtSetTheme(theme === "dark");

  window.dtSetZoom = function (scale) {
    var clamped = Math.max(0.5, Math.min(3.0, Number(scale) || 1.0));
    stage.style.zoom = Math.abs(clamped - 1.0) < 0.01 ? "" : String(clamped);
    return clamped;
  };

  function clearMarks() {
    var marks = stage.querySelectorAll("mark.dt-hit");
    for (var i = 0; i < marks.length; i++) {
      var m = marks[i];
      var parent = m.parentNode;
      if (!parent) continue;
      parent.replaceChild(document.createTextNode(m.textContent), m);
      parent.normalize();
    }
    hits = [];
    activeHitIdx = -1;
  }

  function highlightQuery(raw) {
    clearMarks();
    var q = (raw || "").trim().toLowerCase();
    if (!q) return { total: 0, current: 0 };

    var walker = document.createTreeWalker(stage, NodeFilter.SHOW_TEXT, null);
    var nodes = [];
    var node;
    while ((node = walker.nextNode())) {
      if (!node.nodeValue || node.nodeValue.toLowerCase().indexOf(q) === -1) continue;
      var pTag = node.parentNode && node.parentNode.nodeName;
      if (pTag === "SCRIPT" || pTag === "STYLE") continue;
      nodes.push(node);
    }

    for (var i = 0; i < nodes.length; i++) {
      var txtNode = nodes[i];
      var text = txtNode.nodeValue;
      var lower = text.toLowerCase();
      var frag = document.createDocumentFragment();
      var pos = 0;
      var idx;
      while ((idx = lower.indexOf(q, pos)) !== -1) {
        if (idx > pos) frag.appendChild(document.createTextNode(text.slice(pos, idx)));
        var mark = document.createElement("mark");
        mark.className = "dt-hit";
        mark.textContent = text.slice(idx, idx + q.length);
        frag.appendChild(mark);
        hits.push(mark);
        pos = idx + q.length;
      }
      if (pos < text.length) frag.appendChild(document.createTextNode(text.slice(pos)));
      txtNode.parentNode.replaceChild(frag, txtNode);
    }

    if (hits.length > 0) {
      activeHitIdx = 0;
      focusActiveHit();
      return { total: hits.length, current: 1 };
    }
    return { total: 0, current: 0 };
  }

  function focusActiveHit() {
    for (var i = 0; i < hits.length; i++) {
      hits[i].classList.toggle("active", i === activeHitIdx);
    }
    if (activeHitIdx >= 0 && hits[activeHitIdx]) {
      hits[activeHitIdx].scrollIntoView({ behavior: "smooth", block: "center" });
    }
  }

  window.dtFind = function (query) {
    return JSON.stringify(highlightQuery(query));
  };

  window.dtFindNext = function (dir) {
    if (hits.length === 0) return JSON.stringify({ total: 0, current: 0 });
    var step = dir < 0 ? -1 : 1;
    activeHitIdx = (activeHitIdx + step + hits.length) % hits.length;
    focusActiveHit();
    return JSON.stringify({ total: hits.length, current: activeHitIdx + 1 });
  };

  function renderSheet(name) {
    if (!currentWorkbook) return;
    var sheet = currentWorkbook.Sheets[name];
    var rows = window.XLSX.utils.sheet_to_json(sheet, { header: 1, defval: "" });
    stage.textContent = "";
    clearMarks();

    var totalRows = rows.length;
    var limited = rows.slice(0, MAX_SHEET_ROWS);
    if (totalRows > MAX_SHEET_ROWS) {
      var note = document.createElement("div");
      note.className = "sheet-note";
      note.textContent = "Đang hiển thị " + MAX_SHEET_ROWS + "/" + totalRows + " dòng (tránh đầy bộ nhớ).";
      stage.appendChild(note);
    }
    if (limited.length === 0) {
      var empty = document.createElement("div");
      empty.className = "status";
      empty.textContent = "Sheet trống.";
      stage.appendChild(empty);
      return;
    }

    var colCount = 0;
    for (var i = 0; i < limited.length; i++) {
      if (limited[i].length > colCount) colCount = limited[i].length;
    }
    colCount = Math.min(colCount, 120);

    var wrap = document.createElement("div");
    wrap.className = "sheet-wrap";
    var table = document.createElement("table");
    table.className = "dt-sheet";

    var thead = document.createElement("thead");
    var headRow = document.createElement("tr");
    for (var c = 0; c < colCount; c++) {
      var th = document.createElement("th");
      var hv = limited[0][c];
      th.textContent = hv === null || hv === undefined ? "" : String(hv);
      headRow.appendChild(th);
    }
    thead.appendChild(headRow);
    table.appendChild(thead);

    var tbody = document.createElement("tbody");
    for (var r = 1; r < limited.length; r++) {
      var tr = document.createElement("tr");
      var row = limited[r];
      for (var cc = 0; cc < colCount; cc++) {
        var td = document.createElement("td");
        var v = row[cc];
        td.textContent = v === null || v === undefined ? "" : String(v);
        tr.appendChild(td);
      }
      tbody.appendChild(tr);
    }
    table.appendChild(tbody);
    wrap.appendChild(table);
    stage.appendChild(wrap);

    var btns = sheetTabsEl.querySelectorAll(".sheet-tab");
    for (var b = 0; b < btns.length; b++) {
      btns[b].classList.toggle("active", btns[b].getAttribute("data-sheet") === name);
    }
  }

  async function boot() {
    try {
      setStatus("Đang đọc tệp...", false);
      var resp = await fetch("https://office.dt.local/doc", { cache: "no-store" });
      if (!resp.ok) throw new Error("Không đọc được tệp (HTTP " + resp.status + ").");
      var buf = await resp.arrayBuffer();

      if (mode === "DOCX") {
        if (!window.docx) throw new Error("Thiếu thư viện docx-preview.");
        stage.textContent = "";
        var shell = document.createElement("div");
        shell.className = "docx-shell";
        stage.appendChild(shell);
        await window.docx.renderAsync(buf, shell, null, {
          className: "dt-docx",
          inWrapper: true,
          ignoreWidth: true,
          ignoreHeight: true,
          breakPages: true,
          useBase64URL: true,
        });
        setStatus("", false);
      } else if (mode === "SPREADSHEET") {
        if (!window.XLSX) throw new Error("Thiếu thư viện SheetJS.");
        if (ext === "csv") {
          var text = new TextDecoder("utf-8").decode(buf);
          currentWorkbook = window.XLSX.read(text, { type: "string" });
        } else {
          currentWorkbook = window.XLSX.read(buf, { type: "array" });
        }
        var names = currentWorkbook.SheetNames || [];
        if (names.length === 0) throw new Error("Không có sheet nào trong tệp.");
        sheetTabsEl.textContent = "";
        if (names.length > 1) {
          sheetTabsEl.classList.remove("hidden");
          names.forEach(function (nm) {
            var btn = document.createElement("button");
            btn.type = "button";
            btn.className = "sheet-tab";
            btn.setAttribute("data-sheet", nm);
            btn.textContent = nm;
            btn.addEventListener("click", function () { renderSheet(nm); });
            sheetTabsEl.appendChild(btn);
          });
        }
        renderSheet(names[0]);
        setStatus("", false);
      } else if (mode === "PPTX") {
        if (!window.dtRenderPptx) throw new Error("Thiếu bộ hiển thị PPTX.");
        await window.dtRenderPptx(buf, stage);
        setStatus("", false);
      } else {
        throw new Error("Định dạng không được hỗ trợ trong WebView.");
      }
    } catch (err) {
      var msg = err && err.message ? err.message : String(err);
      setStatus("Lỗi hiển thị: " + msg, true);
    }
  }

  boot();
})();
