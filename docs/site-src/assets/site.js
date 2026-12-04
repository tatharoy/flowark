/* Flowark documentation: theme, navigation, search, copy buttons, image zoom. No dependencies; works from file://. */
(function () {
  var root = document.documentElement;
  var store = {
    get: function (k) { try { return localStorage.getItem(k); } catch (e) { return null; } },
    set: function (k, v) { try { localStorage.setItem(k, v); } catch (e) { /* storage blocked */ } }
  };

  // ---- theme: system by default, a remembered choice when the reader picks one
  var saved = store.get('flowark-docs-theme');
  if (saved === 'light' || saved === 'dark') root.setAttribute('data-theme', saved);
  function effectiveDark() {
    var t = root.getAttribute('data-theme');
    if (t) return t === 'dark';
    return window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
  }
  function swapImages() {
    var dark = effectiveDark();
    document.querySelectorAll('img[data-light]').forEach(function (img) {
      var want = dark && img.getAttribute('data-dark') ? img.getAttribute('data-dark') : img.getAttribute('data-light');
      if (img.getAttribute('src') !== want) img.setAttribute('src', want);
    });
  }
  document.addEventListener('DOMContentLoaded', function () {
    swapImages();
    if (window.matchMedia) {
      var mq = window.matchMedia('(prefers-color-scheme: dark)');
      if (mq.addEventListener) mq.addEventListener('change', swapImages);
    }
    var themeBtn = document.getElementById('theme');
    if (themeBtn) themeBtn.addEventListener('click', function () {
      var next = effectiveDark() ? 'light' : 'dark';
      root.setAttribute('data-theme', next);
      store.set('flowark-docs-theme', next);
      swapImages();
    });

    // ---- mobile navigation
    var menu = document.getElementById('menu');
    if (menu) menu.addEventListener('click', function () { document.body.classList.toggle('nav-open'); });
    document.querySelectorAll('.sidenav a').forEach(function (a) {
      a.addEventListener('click', function () { document.body.classList.remove('nav-open'); });
    });
    var current = document.querySelector('.sidenav a.current');
    if (current && current.scrollIntoView) current.scrollIntoView({ block: 'center' });

    // ---- copy buttons on code blocks
    document.querySelectorAll('.codeblock').forEach(function (block) {
      var pre = block.querySelector('pre');
      if (!pre) return;
      var btn = document.createElement('button');
      btn.className = 'copy'; btn.type = 'button'; btn.textContent = 'Copy';
      btn.addEventListener('click', function () {
        var text = pre.innerText.replace(/\n$/, '');
        var done = function () { btn.textContent = 'Copied'; setTimeout(function () { btn.textContent = 'Copy'; }, 1400); };
        var fallback = function () {
          var range = document.createRange(); range.selectNodeContents(pre);
          var sel = window.getSelection(); sel.removeAllRanges(); sel.addRange(range);
          btn.textContent = 'Selected: press Ctrl+C';
        };
        if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, fallback);
        else fallback();
      });
      block.appendChild(btn);
    });

    // ---- image zoom
    document.querySelectorAll('figure .frame img').forEach(function (img) {
      img.addEventListener('click', function () {
        var z = document.createElement('div'); z.className = 'zoom';
        var big = document.createElement('img'); big.src = img.currentSrc || img.src; big.alt = img.alt;
        z.appendChild(big);
        z.addEventListener('click', function () { z.remove(); });
        document.addEventListener('keydown', function esc(e) { if (e.key === 'Escape') { z.remove(); document.removeEventListener('keydown', esc); } });
        document.body.appendChild(z);
      });
    });

    // ---- "on this page" highlighting
    var tocLinks = Array.prototype.slice.call(document.querySelectorAll('.toc a'));
    if (tocLinks.length && 'IntersectionObserver' in window) {
      var byId = {};
      tocLinks.forEach(function (a) { byId[a.getAttribute('href').slice(1)] = a; });
      var obs = new IntersectionObserver(function (entries) {
        entries.forEach(function (en) {
          if (en.isIntersecting && byId[en.target.id]) {
            tocLinks.forEach(function (a) { a.classList.remove('active'); });
            byId[en.target.id].classList.add('active');
          }
        });
      }, { rootMargin: '-70px 0px -70% 0px' });
      Object.keys(byId).forEach(function (id) { var el = document.getElementById(id); if (el) obs.observe(el); });
    }

    // ---- search over the prebuilt index (search-index.js defines window.FLOWARK_SEARCH)
    var input = document.getElementById('q');
    var box = document.getElementById('results');
    if (!input || !box) return;
    var index = window.FLOWARK_SEARCH || [];
    var active = -1;
    function esc(s) { return s.replace(/[&<>"]/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]; }); }
    function snippet(text, terms) {
      var lower = text.toLowerCase(), at = -1;
      for (var i = 0; i < terms.length && at < 0; i++) at = lower.indexOf(terms[i]);
      var start = Math.max(0, at - 50);
      var s = (start > 0 ? '…' : '') + text.slice(start, start + 150) + (start + 150 < text.length ? '…' : '');
      return esc(s);
    }
    function run() {
      var q = input.value.trim().toLowerCase();
      if (q.length < 2) { box.hidden = true; return; }
      var terms = q.split(/\s+/).filter(Boolean);
      var hits = [];
      index.forEach(function (e) {
        var title = (e.p + ' ' + e.h).toLowerCase(), body = e.t.toLowerCase(), score = 0;
        for (var i = 0; i < terms.length; i++) {
          var t = terms[i], inTitle = title.indexOf(t) >= 0, inBody = body.indexOf(t) >= 0;
          if (!inTitle && !inBody) return;
          score += (inTitle ? 10 : 0) + (inBody ? 1 : 0);
        }
        hits.push({ e: e, s: score });
      });
      hits.sort(function (a, b) { return b.s - a.s; });
      active = -1;
      box.innerHTML = hits.length ? hits.slice(0, 12).map(function (h) {
        return '<a href="' + h.e.u + '"><b>' + esc(h.e.h ? h.e.p + ' › ' + h.e.h : h.e.p) + '</b><span>' + snippet(h.e.t, terms) + '</span></a>';
      }).join('') : '<div class="empty">No page mentions “' + esc(q) + '”.</div>';
      box.hidden = false;
    }
    input.addEventListener('input', run);
    input.addEventListener('focus', run);
    input.addEventListener('keydown', function (e) {
      var links = box.querySelectorAll('a');
      if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        if (!links.length) return;
        e.preventDefault();
        active = (active + (e.key === 'ArrowDown' ? 1 : -1) + links.length) % links.length;
        links.forEach(function (a, i) { a.classList.toggle('active', i === active); });
      } else if (e.key === 'Enter') {
        var target = links[active >= 0 ? active : 0];
        if (target) window.location.href = target.getAttribute('href');
      } else if (e.key === 'Escape') { box.hidden = true; input.blur(); }
    });
    document.addEventListener('click', function (e) { if (!e.target.closest('.search')) box.hidden = true; });
    document.addEventListener('keydown', function (e) {
      if (e.key === '/' && document.activeElement !== input && !/input|textarea/i.test(document.activeElement.tagName)) { e.preventDefault(); input.focus(); }
    });
  });
})();
