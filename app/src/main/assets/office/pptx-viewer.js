/* Minimal 100% offline PPTX (OOXML) slide renderer built on JSZip + DOM/SVG.
 * Zero external deps, zero innerHTML on untrusted XML (XSS-safe).
 * License: GPL-3.0 (DT Studio first-party).
 */
(function () {
  "use strict";

  var EMU_PER_PX = 12700; // 914400 EMU per inch / 72 pt -> ~12700; scaled to slide width

  function parseXml(str) {
    return new DOMParser().parseFromString(str, "application/xml");
  }

  function byTag(node, localName) {
    var out = [];
    if (!node || !node.getElementsByTagName) return out;
    var all = node.getElementsByTagName("*");
    for (var i = 0; i < all.length; i++) {
      if (all[i].localName === localName) out.push(all[i]);
    }
    return out;
  }

  function firstChild(node, localName) {
    if (!node || !node.childNodes) return null;
    for (var i = 0; i < node.childNodes.length; i++) {
      var c = node.childNodes[i];
      if (c.nodeType === 1 && c.localName === localName) return c;
    }
    return null;
  }

  function firstDesc(node, localName) {
    if (!node || !node.getElementsByTagName) return null;
    var all = node.getElementsByTagName("*");
    for (var i = 0; i < all.length; i++) {
      if (all[i].localName === localName) return all[i];
    }
    return null;
  }

  function attr(node, name) {
    return node && node.getAttribute ? node.getAttribute(name) : null;
  }

  function normalizeZipPath(baseDir, target) {
    if (!target) return "";
    if (target.charAt(0) === "/") return target.replace(/^\/+/, "");
    var parts = (baseDir ? baseDir + "/" + target : target).split("/");
    var stack = [];
    for (var i = 0; i < parts.length; i++) {
      var p = parts[i];
      if (!p || p === ".") continue;
      if (p === "..") stack.pop();
      else stack.push(p);
    }
    return stack.join("/");
  }

  function guessImageMime(path) {
    var low = path.toLowerCase();
    if (low.endsWith(".png")) return "image/png";
    if (low.endsWith(".jpg") || low.endsWith(".jpeg")) return "image/jpeg";
    if (low.endsWith(".gif")) return "image/gif";
    if (low.endsWith(".webp")) return "image/webp";
    if (low.endsWith(".svg")) return "image/svg+xml";
    if (low.endsWith(".bmp")) return "image/bmp";
    return "application/octet-stream";
  }

  function readRels(xmlStr) {
    var map = {};
    if (!xmlStr) return map;
    var doc = parseXml(xmlStr);
    var rels = byTag(doc, "Relationship");
    for (var i = 0; i < rels.length; i++) {
      var id = attr(rels[i], "Id");
      var target = attr(rels[i], "Target");
      var type = attr(rels[i], "Type") || "";
      if (id && target) map[id] = { target: target, type: type };
    }
    return map;
  }

  function solidFillColor(node) {
    if (!node) return null;
    var sf = firstChild(node, "solidFill");
    if (!sf) return null;
    var srgb = firstChild(sf, "srgbClr");
    if (srgb) {
      var val = attr(srgb, "val");
      if (val && /^[0-9A-Fa-f]{6}$/.test(val)) return "#" + val;
    }
    return null;
  }

  function readTransform(spNode) {
    var xfrm = firstDesc(spNode, "xfrm");
    if (!xfrm) return null;
    var off = firstChild(xfrm, "off");
    var ext = firstChild(xfrm, "ext");
    if (!off || !ext) return null;
    var x = parseInt(attr(off, "x") || "0", 10);
    var y = parseInt(attr(off, "y") || "0", 10);
    var cx = parseInt(attr(ext, "cx") || "0", 10);
    var cy = parseInt(attr(ext, "cy") || "0", 10);
    if (cx <= 0 || cy <= 0) return null;
    return { x: x, y: y, w: cx, h: cy };
  }

  function appendTextBody(targetEl, txBody, scale) {
    if (!txBody) return;
    var paras = byTag(txBody, "p");
    for (var i = 0; i < paras.length; i++) {
      var pNode = paras[i];
      var pEl = document.createElement("div");
      pEl.className = "ppt-p";
      var pPr = firstChild(pNode, "pPr");
      if (pPr) {
        var algn = attr(pPr, "algn");
        if (algn === "ctr") pEl.style.textAlign = "center";
        else if (algn === "r") pEl.style.textAlign = "right";
        else if (algn === "just") pEl.style.textAlign = "justify";
      }
      var hasText = false;
      for (var j = 0; j < pNode.childNodes.length; j++) {
        var child = pNode.childNodes[j];
        if (child.nodeType !== 1) continue;
        if (child.localName === "r" || child.localName === "fld") {
          var tNode = firstChild(child, "t");
          if (!tNode || !tNode.textContent) continue;
          hasText = true;
          var span = document.createElement("span");
          span.textContent = tNode.textContent;
          var rPr = firstChild(child, "rPr");
          if (rPr) {
            var sz = parseInt(attr(rPr, "sz") || "0", 10);
            if (sz > 0) {
              var px = Math.max(9, (sz / 100) * 1.333 * scale);
              span.style.fontSize = px.toFixed(1) + "px";
            }
            if (attr(rPr, "b") === "1") span.style.fontWeight = "700";
            if (attr(rPr, "i") === "1") span.style.fontStyle = "italic";
            if (attr(rPr, "u") && attr(rPr, "u") !== "none") span.style.textDecoration = "underline";
            var col = solidFillColor(rPr);
            if (col) span.style.color = col;
          }
          pEl.appendChild(span);
        } else if (child.localName === "br") {
          pEl.appendChild(document.createElement("br"));
        }
      }
      if (hasText) targetEl.appendChild(pEl);
    }
  }

  function renderTable(tblNode, scale) {
    var table = document.createElement("table");
    table.className = "ppt-table";
    var rows = [];
    for (var i = 0; i < tblNode.childNodes.length; i++) {
      var c = tblNode.childNodes[i];
      if (c.nodeType === 1 && c.localName === "tr") rows.push(c);
    }
    for (var r = 0; r < rows.length; r++) {
      var trEl = document.createElement("tr");
      var cells = [];
      for (var k = 0; k < rows[r].childNodes.length; k++) {
        var cc = rows[r].childNodes[k];
        if (cc.nodeType === 1 && cc.localName === "tc") cells.push(cc);
      }
      for (var ci = 0; ci < cells.length; ci++) {
        var tdEl = document.createElement(r === 0 ? "th" : "td");
        var txBody = firstChild(cells[ci], "txBody");
        if (txBody) appendTextBody(tdEl, txBody, Math.max(0.55, scale * 0.85));
        var tcPr = firstChild(cells[ci], "tcPr");
        var bg = solidFillColor(tcPr);
        if (bg) tdEl.style.backgroundColor = bg;
        trEl.appendChild(tdEl);
      }
      table.appendChild(trEl);
    }
    return table;
  }

  window.dtRenderPptx = async function (arrayBuffer, container, onMeta) {
    if (!window.JSZip) throw new Error("Thiếu thư viện JSZip.");
    var zip = await window.JSZip.loadAsync(arrayBuffer);

    var presFile = zip.file("ppt/presentation.xml");
    var presRelsFile = zip.file("ppt/_rels/presentation.xml.rels");
    var slideW = 12192000; // default 16:9 widescreen EMU
    var slideH = 6858000;
    var slidePaths = [];

    if (presFile) {
      var presDoc = parseXml(await presFile.async("string"));
      var sldSz = firstDesc(presDoc, "sldSz");
      if (sldSz) {
        var cx = parseInt(attr(sldSz, "cx") || "0", 10);
        var cy = parseInt(attr(sldSz, "cy") || "0", 10);
        if (cx > 0 && cy > 0) { slideW = cx; slideH = cy; }
      }
      var presRels = presRelsFile ? readRels(await presRelsFile.async("string")) : {};
      var sldIds = byTag(presDoc, "sldId");
      for (var i = 0; i < sldIds.length; i++) {
        var rid = attr(sldIds[i], "r:id") || attr(sldIds[i], "id");
        var rel = presRels[rid];
        if (rel && rel.target) {
          slidePaths.push(normalizeZipPath("ppt", rel.target));
        }
      }
    }

    if (slidePaths.length === 0) {
      Object.keys(zip.files)
        .filter(function (k) { return /^ppt\/slides\/slide\d+\.xml$/i.test(k); })
        .sort(function (a, b) {
          var na = parseInt((a.match(/(\d+)\.xml$/) || [0, 0])[1], 10);
          var nb = parseInt((b.match(/(\d+)\.xml$/) || [0, 0])[1], 10);
          return na - nb;
        })
        .forEach(function (k) { slidePaths.push(k); });
    }

    if (slidePaths.length === 0) {
      throw new Error("Không tìm thấy slide trong tệp PPTX.");
    }

    var targetPxW = Math.min(920, Math.max(320, (window.innerWidth || 400) - 24));
    var scale = targetPxW / (slideW / EMU_PER_PX);
    var targetPxH = Math.round((slideH / EMU_PER_PX) * scale);

    container.textContent = "";
    var totalSlides = slidePaths.length;
    if (onMeta) onMeta({ slideCount: totalSlides });

    for (var sIdx = 0; sIdx < totalSlides; sIdx++) {
      var sPath = slidePaths[sIdx];
      var sFile = zip.file(sPath);
      if (!sFile) continue;

      var wrap = document.createElement("div");
      wrap.className = "ppt-slide-wrap";
      wrap.id = "slide-" + (sIdx + 1);

      var badge = document.createElement("div");
      badge.className = "ppt-slide-badge";
      badge.textContent = "Slide " + (sIdx + 1) + " / " + totalSlides;
      wrap.appendChild(badge);

      var stage = document.createElement("div");
      stage.className = "ppt-slide-stage";
      stage.style.width = targetPxW + "px";
      stage.style.height = targetPxH + "px";

      var sDoc = parseXml(await sFile.async("string"));
      var bgNode = firstDesc(sDoc, "bgPr");
      var bgColor = solidFillColor(bgNode);
      if (bgColor) stage.style.backgroundColor = bgColor;

      var sName = sPath.split("/").pop();
      var relsPath = "ppt/slides/_rels/" + sName + ".rels";
      var relsFile = zip.file(relsPath);
      var slideRels = relsFile ? readRels(await relsFile.async("string")) : {};

      var spTree = firstDesc(sDoc, "spTree");
      var elements = spTree ? spTree.childNodes : [];
      for (var e = 0; e < elements.length; e++) {
        var el = elements[e];
        if (el.nodeType !== 1) continue;

        if (el.localName === "sp") {
          var box = readTransform(el);
          var txBody = firstChild(el, "txBody");
          if (!txBody || !box) continue;
          var spPr = firstChild(el, "spPr");
          var spDiv = document.createElement("div");
          spDiv.className = "ppt-shape";
          spDiv.style.left = ((box.x / slideW) * 100).toFixed(2) + "%";
          spDiv.style.top = ((box.y / slideH) * 100).toFixed(2) + "%";
          spDiv.style.width = ((box.w / slideW) * 100).toFixed(2) + "%";
          spDiv.style.height = ((box.h / slideH) * 100).toFixed(2) + "%";
          var shapeBg = solidFillColor(spPr);
          if (shapeBg) spDiv.style.backgroundColor = shapeBg;
          appendTextBody(spDiv, txBody, scale);
          if (spDiv.childNodes.length > 0 || shapeBg) stage.appendChild(spDiv);
        } else if (el.localName === "pic") {
          var pBox = readTransform(el);
          var blip = firstDesc(el, "blip");
          var embedId = blip ? (attr(blip, "r:embed") || attr(blip, "embed")) : null;
          if (!pBox || !embedId || !slideRels[embedId]) continue;
          var mediaPath = normalizeZipPath("ppt/slides", slideRels[embedId].target);
          var mediaFile = zip.file(mediaPath);
          if (!mediaFile) continue;
          var mime = guessImageMime(mediaPath);
          if (mime.indexOf("image/") !== 0) continue;
          var b64 = await mediaFile.async("base64");
          var imgEl = document.createElement("img");
          imgEl.className = "ppt-img";
          imgEl.src = "data:" + mime + ";base64," + b64;
          imgEl.style.left = ((pBox.x / slideW) * 100).toFixed(2) + "%";
          imgEl.style.top = ((pBox.y / slideH) * 100).toFixed(2) + "%";
          imgEl.style.width = ((pBox.w / slideW) * 100).toFixed(2) + "%";
          imgEl.style.height = ((pBox.h / slideH) * 100).toFixed(2) + "%";
          stage.appendChild(imgEl);
        } else if (el.localName === "graphicFrame") {
          var tBox = readTransform(el);
          var tblNode = firstDesc(el, "tbl");
          if (!tblNode || !tBox) continue;
          var tDiv = document.createElement("div");
          tDiv.className = "ppt-shape ppt-tbl-wrap";
          tDiv.style.left = ((tBox.x / slideW) * 100).toFixed(2) + "%";
          tDiv.style.top = ((tBox.y / slideH) * 100).toFixed(2) + "%";
          tDiv.style.width = ((tBox.w / slideW) * 100).toFixed(2) + "%";
          tDiv.appendChild(renderTable(tblNode, scale));
          stage.appendChild(tDiv);
        }
      }

      wrap.appendChild(stage);

      // Optional speaker notes
      var noteRel = Object.keys(slideRels).map(function (k) { return slideRels[k]; })
        .filter(function (r) { return r.type.indexOf("notesSlide") >= 0; })[0];
      if (noteRel) {
        var notePath = normalizeZipPath("ppt/slides", noteRel.target);
        var noteFile = zip.file(notePath);
        if (noteFile) {
          var noteDoc = parseXml(await noteFile.async("string"));
          var noteTexts = byTag(noteDoc, "t").map(function (t) { return t.textContent || ""; }).join(" ").trim();
          if (noteTexts) {
            var nDiv = document.createElement("div");
            nDiv.className = "ppt-notes";
            nDiv.textContent = "Ghi chú: " + noteTexts;
            wrap.appendChild(nDiv);
          }
        }
      }

      container.appendChild(wrap);
    }
  };
})();
