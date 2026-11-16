/* Shared by the post-MVP design pages: sidebar, panel switcher. Page sets <body data-active="ask">. */
(function () {
  const P = 'fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"';
  const ICO = {
    ask: `<path d="M8 1.5l1.4 3.6 3.6 1.4-3.6 1.4L8 11.5 6.6 7.9 3 6.5l3.6-1.4z" ${P}/><path d="M12.5 10.5l.7 1.8 1.8.7-1.8.7-.7 1.8-.7-1.8-1.8-.7 1.8-.7z" ${P}/>`,
    investigate: `<circle cx="7" cy="7" r="4.5" ${P}/><path d="M10.5 10.5L14 14" ${P}/>`,
    sessions: `<path d="M3 2h10v12l-5-3-5 3z" ${P}/>`,
    dashboard: `<rect x="1" y="1" width="6" height="6" rx="1" ${P}/><rect x="9" y="1" width="6" height="6" rx="1" ${P}/><rect x="1" y="9" width="6" height="6" rx="1" ${P}/><rect x="9" y="9" width="6" height="6" rx="1" ${P}/>`,
    pulse: `<path d="M1 8h3l2-5 3 10 2-5h4" ${P}/>`,
    setup: `<path d="M8 1v2M8 13v2M1 8h2M13 8h2M3.05 3.05l1.41 1.41M11.54 11.54l1.41 1.41M3.05 12.95l1.41-1.41M11.54 4.46l1.41-1.41" ${P}/><circle cx="8" cy="8" r="2.5" ${P}/>`,
    platforms: `<path d="M8 2l6 3-6 3-6-3z" ${P}/><path d="M2 8l6 3 6-3" ${P}/><path d="M2 11l6 3 6-3" ${P}/>`,
    systems: `<rect x="2" y="2" width="12" height="5" rx="1.5" ${P}/><rect x="2" y="9" width="12" height="5" rx="1.5" ${P}/><circle cx="5" cy="4.5" r=".8" fill="currentColor"/><circle cx="5" cy="11.5" r=".8" fill="currentColor"/>`,
    workflows: `<circle cx="3" cy="8" r="2" ${P}/><circle cx="13" cy="4" r="2" ${P}/><circle cx="13" cy="12" r="2" ${P}/><path d="M5 7.5l6-3M5 8.5l6 3" ${P}/>`,
    attributes: `<path d="M2 3h6l6 6-5 5-6-6V3z" ${P}/><circle cx="5.2" cy="6.2" r="1" fill="currentColor"/>`,
    agents: `<rect x="3" y="5" width="10" height="8" rx="2" ${P}/><path d="M8 5V2.5M6 9h.01M10 9h.01" ${P}/><circle cx="8" cy="2" r="1" ${P}/>`,
    settings: `<path d="M2 4h12M2 8h12M2 12h12" ${P}/><circle cx="5" cy="4" r="1.5" ${P} fill="#111827"/><circle cx="10" cy="8" r="1.5" ${P} fill="#111827"/><circle cx="7" cy="12" r="1.5" ${P} fill="#111827"/>`,
    organizations: `<rect x="1" y="1" width="6" height="6" rx="1" ${P}/><circle cx="12" cy="4" r="3" ${P}/><path d="M4 13c0-2 1.5-3 4-3s4 1 4 3" ${P}/>`,
    members: `<circle cx="6" cy="5" r="2.5" ${P}/><path d="M1.5 14c0-2.5 2-4 4.5-4s4.5 1.5 4.5 4" ${P}/><path d="M11 3.5a2.2 2.2 0 010 4M12.5 10c1.4.5 2 1.6 2 3.5" ${P}/>`,
    audit: `<path d="M3 1.5h7l3 3v10H3z" ${P}/><path d="M5.5 8h5M5.5 11h5M5.5 5h2" ${P}/>`,
  };
  const SECTIONS = [
    ['Investigate', [['investigate', 'Investigate', 'flowark-post-investigate.html']]],
    ['Monitor', [['pulse', 'Flow Pulse', 'flowark-post-pulse.html', 'new']]],
    ['Configure', [['setup', 'Setup', null], ['platforms', 'Platforms', null], ['systems', 'Systems', null], ['workflows', 'Workflows', null], ['attributes', 'Attributes & Tools', null], ['agents', 'Agents & Connectors', 'flowark-post-settings.html#agents', 'new'], ['settings', 'Settings', 'flowark-post-settings.html']]],
    ['Account', [['organizations', 'Organizations', null], ['members', 'Members & roles', 'flowark-post-enterprise.html#roles', 'new'], ['audit', 'Audit log', 'flowark-post-enterprise.html#audit', 'new']]],
  ];
  // shared status helpers (topology captured from the app mock is in APP when the page includes it)
  const LABEL = { ok: 'OK', warn: 'Degraded', err: 'Failed', unk: 'No data', run: 'Checking…', wait: 'Waiting' };
  const STROKE = { ok: 'var(--success)', warn: 'var(--warning)', err: 'var(--error)', unk: 'var(--fg-tertiary)', run: 'var(--accent)', wait: 'var(--border)' };
  const FW = window.FW = {
    LABEL, STROKE,
    st: (s, label) => `<span class="st ${s === 'wait' ? 'unk' : s}"><i></i>${label || LABEL[s]}</span>`,
    rows: () => (typeof APP === 'undefined' ? {} : Object.fromEntries(APP.rows.map(r => [r.id, r]))),
    // map: { nodeId: { st, label?, txt } }, badEdges: data-edge ids drawn red
    paintTopo(el, map, badEdges) {
      const R = FW.rows();
      el.innerHTML = APP.topo;
      el.querySelectorAll('g[data-node]').forEach(g => {
        const x = map[g.dataset.node]; if (!x) return;
        const rect = g.querySelector('rect');
        rect.setAttribute('stroke', STROKE[x.st]); rect.setAttribute('stroke-width', x.st === 'err' ? 3 : 2);
        if (x.st === 'unk' || x.st === 'wait') rect.setAttribute('stroke-dasharray', '5 4');
        if (x.st === 'err') rect.setAttribute('fill', 'var(--error-light)');
        const w = +rect.getAttribute('width');
        g.insertAdjacentHTML('beforeend', `<circle cx="${w - 4}" cy="4" r="6" fill="${STROKE[x.st]}" stroke="var(--surface)" stroke-width="2"/>`);
        g.insertAdjacentHTML('afterbegin', `<title>${R[g.dataset.node].name}: ${x.label || LABEL[x.st]}. ${(x.txt || '').replace(/<[^>]+>/g, '')}</title>`);
      });
      (badEdges || []).forEach(id => { const e = el.querySelector(`g[data-edge="${id}"] line:nth-of-type(2)`); if (e) { e.setAttribute('stroke', 'var(--error)'); e.setAttribute('stroke-width', '3'); } });
    },
    sysName(r, n) { return `<div class="dr-sysname">${n ? `<span class="dr-num">${n}</span>` : ''}${r.icon}<span>${r.name}<div class="dr-sysmeta">${r.meta}</div></span></div>`; },
    // 24 cells, one per hour: string of o/w/e/u
    heat: s => `<span class="heat">${[...s].map(c => `<i class="${c}"></i>`).join('')}</span>`,
    spark(vals, cls) {
      const w = 96, h = 24, max = Math.max(...vals, 1);
      const pts = vals.map((v, i) => `${(i * w / (vals.length - 1)).toFixed(1)},${(h - 2 - v * (h - 4) / max).toFixed(1)}`).join(' ');
      return `<svg class="spark ${cls || ''}" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}"><polyline points="${pts}" fill="none" stroke="currentColor" stroke-width="1.5"/></svg>`;
    },
  };
  // links captured from the app point at example tools: show a toast instead of leaving the page
  document.addEventListener('click', e => { const a = e.target.closest('a.dr-lk[href]'); if (a) { e.preventDefault(); a.dataset.toast = 'Would open: ' + a.href; } }, true);
  const active = document.body.dataset.active;
  const nav = document.getElementById('nav');
  if (nav) {
    let h = '<div class="brand">Flowark <small>Next</small></div><div class="product-picker"><select aria-label="Product"><option>Flowark Demo</option></select></div>';
    for (const [title, items] of SECTIONS) {
      h += `<div class="nav-section">${title}</div>`;
      for (const [k, label, href, flag] of items) {
        const cls = 'nav-link' + (k === active ? ' active' : '') + (flag === 'new' && k !== active ? ' new' : '');
        const svg = `<svg class="nav-ico" width="16" height="16" viewBox="0 0 16 16">${ICO[k]}</svg>`;
        h += href ? `<a class="${cls}" href="${href}">${svg}${label.replace('&', '&amp;')}</a>` : `<a class="${cls}" style="cursor:default" title="Unchanged from the app mock">${svg}${label.replace('&', '&amp;')}</a>`;
      }
    }
    nav.innerHTML = h;
  }
  // panel switcher
  const panels = [...document.querySelectorAll('.panel')];
  const banner = document.getElementById('review');
  if (banner && panels.length) {
    banner.innerHTML = '<strong>Design review, pick a state:</strong>' + panels.map((p, i) => `<button data-p="${p.id}">${i + 1} · ${p.dataset.title}</button>`).join('');
    const show = id => {
      const target = panels.find(p => p.id === id) || panels[0];
      panels.forEach(p => p.classList.toggle('on', p === target));
      banner.querySelectorAll('button').forEach(b => b.classList.toggle('on', b.dataset.p === target.id));
      history.replaceState(null, '', '#' + target.id);
      window.scrollTo(0, 0);
    };
    banner.addEventListener('click', e => { const b = e.target.closest('button[data-p]'); if (b) show(b.dataset.p); });
    document.addEventListener('click', e => { const g = e.target.closest('[data-go]'); if (g) show(g.dataset.go); });
    window.addEventListener('hashchange', () => show(location.hash.slice(1)));
    show(location.hash.slice(1));
  }
  // toast for buttons that would act
  document.addEventListener('click', e => {
    const t = e.target.closest('[data-toast]');
    if (!t) return;
    let el = document.getElementById('toast');
    if (!el) { el = document.createElement('div'); el.id = 'toast'; el.className = 'toast'; document.body.appendChild(el); }
    el.textContent = t.dataset.toast; el.style.display = 'block';
    clearTimeout(window.__t); window.__t = setTimeout(() => el.style.display = 'none', 3200);
  });
})();
