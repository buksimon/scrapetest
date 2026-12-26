// ===== BABAYAGA engine for the hidden SportyBet page =====
// Everything between the markers "scraper v5.12.0" is taken from the scraper unchanged, except where a
// comment says "BABAYAGA:". The glue at the end drives it from the app.
(function () {
  'use strict';
  if (window.BY && window.BY.v === '1.0.0') return;   // already installed on this page

  // BABAYAGA: storage. Only R's state must survive a page reload (the Load Code page); the rest stays in memory.
  const MEM = {};
  const PERSIST = { 'babayaga_r_state_v2': 1, 'babayaga_r_run_v1': 1 };
  function GM_getValue(key, def) {
    try {
      if (PERSIST[key]) { const v = localStorage.getItem('by:' + key); return v === null ? def : v; }
    } catch (e) { /* storage blocked: fall through to memory */ }
    return Object.prototype.hasOwnProperty.call(MEM, key) ? MEM[key] : def;
  }
  function GM_setValue(key, val) {
    try { if (PERSIST[key]) { if (val === null || val === undefined) localStorage.removeItem('by:' + key); else localStorage.setItem('by:' + key, String(val)); return; } } catch (e) { /* memory */ }
    MEM[key] = val;
  }
  const unsafeWindow = window;
  const BYJ = window.BYJ || { log() {}, event() {}, match() {} };

  // ---------- scraper v5.12.0 (unchanged unless marked BABAYAGA) ----------
  const PW = (typeof unsafeWindow !== 'undefined') ? unsafeWindow : window;
  const BB_VERSION = '5.12.0';   // shown on the R toast after a page load; also lets this copy take over from an older copy

  const STORE_KEY       = 'babayaga_sportybet_real_odds';
  const STATS_STORE_KEY = 'babayaga_sportybet_real_stats';
  const BB_STATE_KEY    = 'bb_combined_state_v1';
  const DOWNLOADED_KEY  = 'babayaga_downloaded_v5';
  const STACK_POS_KEY   = 'babayaga_stack_pos_v5';
  const R_STATE_KEY     = 'babayaga_r_state_v2';  // fields: pool, total, done, names + step (0 / 1 full bet placed / 2 Flexi placed), rebet, code, stake
  const R_RUN_KEY       = 'babayaga_r_run_v1';    // { on, ts } — R is in the middle of a session; ts = heartbeat of the tab that runs it
  const VF_STATE_KEY    = 'babayaga_vf_state_v1'; // vFootball walk + tickets
  const STATS_SUBTAB_LABELS = ['H2H(New)', 'H2H', 'Comparison', 'Lineups', 'Table', 'Standings', 'Commentary', 'Probability'];

  const NBA_CODES = new Set([
    'SAS','LAC','BKN','SAC','HOU','DEN','MIA','MIN','CHA','NOP',
    'PHX','WAS','NYK','LAL','MEM','IND','ORL','OKC','POR','DET',
    'ATL','CLE','BOS','UTA','CHI','DAL','MIL','TOR','PHI','GSW'
  ]);

  // Reference fixture from the programmer specification (Real Zaragoza vs SD Huesca, match 73068192).
  // Used only to run the regression check in the export when that exact match is scraped.
  const FIXTURE_ID = '73068192';
  const FIXTURE_CHECKS = {
    'Half-time Double Chance & Total Goals': {
      period: 'First Half',
      odds: {
        'Home/Draw & Over 1.5': 3.20, 'Home/Away & Over 1.5': 3.75, 'Draw/Away & Over 1.5': 4.50,
        'Home/Draw & Under 1.5': 1.81, 'Home/Away & Under 1.5': 2.55, 'Draw/Away & Under 1.5': 2.10
      }
    },
    '2nd Half Double Chance & Total Goals': {
      period: 'Second Half',
      odds: {
        'Home/Draw & Over 1.5': 2.60, 'Home/Away & Over 1.5': 3.00, 'Draw/Away & Over 1.5': 3.70,
        'Home/Draw & Under 1.5': 2.15, 'Home/Away & Under 1.5': 2.65, 'Draw/Away & Under 1.5': 2.50
      }
    }
  };

  // ==========================================================================
  // SHARED HELPERS / STATE
  // ==========================================================================
  const sleep = (ms) => new Promise(r => setTimeout(r, ms));
  const squash = (t) => String(t == null ? '' : t).replace(/\s+/g, ' ').trim();

  let running = false;         // a scrape is in progress
  let stopRequested = false;   // S pressed again during a run
  let recording = false;       // network hooks only record while this is true (set by S)
  let runSummary = '';         // final message of the last run (shown after the run)

  // Stats (gismo) request tracking, used to wait until data has really loaded
  let gismoSeq = 0;            // number of stats responses stored
  let gismoPending = 0;        // stats requests currently in flight
  let gismoLastAt = 0;         // time the last stats request finished

  function gmGetJson(key, fallback) {
    try {
      const raw = GM_getValue(key, null);
      return raw ? JSON.parse(raw) : fallback;
    } catch (e) { return fallback; }
  }
  function gmSetJson(key, val) { GM_setValue(key, JSON.stringify(val)); }

  function getStore() { return gmGetJson(STORE_KEY, []); }
  function setStore(a) { gmSetJson(STORE_KEY, a); }
  function getStatsStore() { return gmGetJson(STATS_STORE_KEY, []); }
  function setStatsStore(a) { gmSetJson(STATS_STORE_KEY, a); }
  function loadBB() {
    const s = gmGetJson(BB_STATE_KEY, null) || {};
    return {
      visited: s.visited || [],
      oddsMatches: s.oddsMatches || [],
      resultTickets: s.resultTickets || []
    };
  }
  function saveBB(s) { gmSetJson(BB_STATE_KEY, s); }
  function emptyBB() { return { visited: [], oddsMatches: [], resultTickets: [] }; }
  function loadVF() {
    const v = gmGetJson(VF_STATE_KEY, null) || {};
    return { visited: v.visited || [], matches: v.matches || [], tickets: v.tickets || [], bodies: v.bodies || {} };
  }
  function saveVF(v) { gmSetJson(VF_STATE_KEY, v); }
  function emptyVF() { return { visited: [], matches: [], tickets: [], bodies: {} }; }

  // v5.12: a real match page is football unless its URL says basketball.
  const sportOfKey = (k) => /\/sport\/basketball\//i.test(String(k)) ? 'basketball' : 'football';
  const isRealBasketballPage = () => /\/sport\/basketball\//i.test(location.pathname);

  function footballKeys() {
    const keys = new Set();
    getStore().forEach(e => { if ((e.markets || []).length > 0) keys.add(e.matchKey); });
    getStatsStore().forEach(e => { if (Object.keys(e.stats || {}).length > 0) keys.add(e.matchKey); });
    return keys;
  }
  // Everything held in memory: football matches + basketball odds matches + saved tickets.
  // This is the number on the D button; it goes up by one every time S saves something.
  function countStored() {
    const bb = loadBB();
    const vf = loadVF();
    return footballKeys().size + bb.oddsMatches.length + bb.resultTickets.length + vf.matches.length + vf.tickets.length;
  }
  function memorySummary() {
    const bb = loadBB();
    const parts = [];
    const realKeys = [...footballKeys()];
    const nBask = realKeys.filter(k => sportOfKey(k) === 'basketball').length;
    if (realKeys.length - nBask) parts.push(`${realKeys.length - nBask} football`);
    if (nBask) parts.push(`${nBask} basketball`);
    if (bb.oddsMatches.length) parts.push(`${bb.oddsMatches.length} odds`);
    if (bb.resultTickets.length) parts.push(`${bb.resultTickets.length} ticket(s)`);
    const vf = loadVF();
    if (vf.matches.length) parts.push(`${vf.matches.length} vFootball`);
    if (vf.tickets.length) parts.push(`${vf.tickets.length} vFootball ticket(s)`);
    return parts.length ? `In memory: ${parts.join(', ')}.` : '';
  }
  function hasAnyData() {
    const bb = loadBB();
    const vf = loadVF();
    return footballKeys().size > 0 || bb.oddsMatches.length > 0 || bb.resultTickets.length > 0 || vf.matches.length > 0 || vf.tickets.length > 0;
  }
  function isDownloaded() { return !!GM_getValue(DOWNLOADED_KEY, false); }
  function setDownloaded(v) { GM_setValue(DOWNLOADED_KEY, !!v); }

  // --- status line: stays on screen while R is working (a toast fades after a few seconds) ---
  let statusEl = null, statusHide = null;

  // --- toast (only ever called as a result of pressing S / D / C / R) ---

  // --- click helpers ---
  function simulateClick(el) {
    if (!el) return false;
    const target = el.closest('button, a, [role="tab"], [onclick]') || el;
    ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(type => {
      target.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true }));
    });
    return true;
  }
  function findLeafByText(text) {
    const all = document.querySelectorAll('body *');
    for (const el of all) {
      if (el.children.length === 0 && el.textContent.trim() === text) return el;
    }
    return null;
  }

  function saveJson(prefix, data) {
    const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${prefix}-${Date.now()}.json`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
  }


  // ==========================================================================
  // NETWORK HOOKS — installed at page load but INERT until S is pressed
  // ==========================================================================
  function getHeader() {
    const teamEls = document.querySelectorAll('.m-event-title-team-horizontal .team-name');
    const league = document.querySelector('.m-event-league');
    const dateEl = document.querySelector('.date-time .date');
    const timeEl = document.querySelector('.date-time .time');
    const clean = (el) => el ? el.innerText.replace(/\s+/g, ' ').trim() : null;
    return {
      homeTeam: clean(teamEls[0]),
      awayTeam: clean(teamEls[1]),
      league: clean(league),
      matchDate: clean(dateEl),
      matchTime: clean(timeEl)
    };
  }

  function mergeStatsIntoStore(header, queryUrl, docPayload) {
    const matchKey = location.href.split('?')[0];
    const store = getStatsStore();
    let entry = store.find(e => e.matchKey === matchKey);
    if (!entry) { entry = { matchKey, header, stats: {} }; store.push(entry); }
    else { entry.header = header; }
    entry.stats[queryUrl] = docPayload;
    setStatsStore(store);
    return Object.keys(entry.stats).length;
  }

  // v5.12 — vFootball Stats / League Info capture. While a vFootball stats read runs (vfNet is an array),
  // JSON answers of the page are collected for that match. Account, wallet, betslip and tracking addresses are never kept.
  let vfNet = null, vfNetPhase = '', vfNetPending = 0, vfNetLastAt = 0;
  const VF_NET_SKIP = /betslip|\/bet\/|placebet|booking|account|wallet|balance|login|logout|session|token|user|profile|payment|deposit|withdraw|analytics|track|advert|\.(png|jpe?g|gif|svg|webp|css|js|woff2?)(\?|$)/i;
  const VF_NET_MAX = 600000;   // bytes of one answer; bigger ones are listed but not kept
  function vfNetWanted(url) { return !!vfNet && !!url && !VF_NET_SKIP.test(url); }
  function vfNetAdd(url, body) {
    if (!vfNet || !body) return;
    if (body.length > VF_NET_MAX) { vfNet.push({ phase: vfNetPhase, url, truncated: true, bytes: body.length }); return; }
    const c = body.trimStart()[0];
    if (c !== '{' && c !== '[') return;
    try { JSON.parse(body); } catch (e) { return; }
    vfNet.push({ phase: vfNetPhase, url, body });
  }

  function handleGismoResponse(url, bodyText) {
    if (!recording) return;
    if (!url.includes('/gismo/')) return;
    if (vfNet) { vfNetAdd(url, bodyText); return; }   // a vFootball page: keep it with the vFootball match, not in the football store
    let parsed;
    try { parsed = JSON.parse(bodyText); } catch (e) { return; }
    if (!parsed || !parsed.queryUrl || !parsed.doc) return;
    const total = mergeStatsIntoStore(getHeader(), parsed.queryUrl, parsed.doc);
    gismoSeq++;
    toast(`Stats: ${total} endpoint(s) captured.`);
  }

  const origFetch = PW.fetch;
  PW.fetch = function (...args) {
    if (!recording) return origFetch.apply(this, args); // untouched before S
    const req = args[0];
    const url = typeof req === 'string' ? req : (req && req.url) || '';
    const isGismo = url.includes('/gismo/');
    if (isGismo) gismoPending++;
    const capNet = !isGismo && vfNetWanted(url);
    if (capNet) vfNetPending++;
    const p = origFetch.apply(this, args);
    if (capNet) {
      p.then(response => response.clone().text().then(text => vfNetAdd(url, text)))
        .catch(() => {})
        .finally(() => { vfNetPending--; vfNetLastAt = Date.now(); });
    }
    if (isGismo) {
      p.then(response => response.clone().text().then(text => handleGismoResponse(url, text)))
        .catch(() => {})
        .finally(() => { gismoPending--; gismoLastAt = Date.now(); });
    }
    return p;
  };

  const XHRP = PW.XMLHttpRequest.prototype;
  const origOpen = XHRP.open;
  const origSend = XHRP.send;
  XHRP.open = function (method, url, ...rest) {
    this.__babayagaUrl = url;
    return origOpen.call(this, method, url, ...rest);
  };
  XHRP.send = function (...args) {
    if (recording) {
      const url = String(this.__babayagaUrl || '');
      if (!url.includes('/gismo/') && vfNetWanted(url)) {
        vfNetPending++;
        this.addEventListener('loadend', () => {
          try { vfNetAdd(url, this.responseText); } catch (e) { /* not a text answer */ }
          finally { vfNetPending--; vfNetLastAt = Date.now(); }
        });
      }
      if (url.includes('/gismo/')) {
        gismoPending++;
        this.addEventListener('loadend', () => {
          try {
            let body = '';
            try { body = this.responseText; } catch (e) { return; }
            handleGismoResponse(url, body);
          } finally {
            gismoPending--; gismoLastAt = Date.now();
          }
        });
      }
    }
    return origSend.apply(this, args);
  };

  // ==========================================================================
  // MODE 1 — SportyBet REAL football match ("All" odds tab + Stats sub-tabs)
  // ==========================================================================
  function isLadder(el) { return !!el.querySelector('.m-specifier-colum-title'); }

  // Everything the cell shows EXCEPT its odds number / lock icon, as one clean string.
  // This is the selection label exactly as displayed (e.g. "Home/Draw & Over 1.5"), whatever
  // element the page puts it in. Text pieces from different elements are joined with a space.
  function visibleTextWithoutOdds(cell) {
    const clone = cell.cloneNode(true);
    clone.querySelectorAll('.m-odds-value, .m-icon-lock, svg, style, script').forEach(n => n.remove());
    const parts = [];
    (function walk(node) {
      node.childNodes.forEach(n => {
        if (n.nodeType === 3) { const s = squash(n.nodeValue); if (s) parts.push(s); }
        else if (n.nodeType === 1) walk(n);
      });
    })(clone);
    return squash(parts.join(' '));
  }

  // One outcome cell: displayed label + odds read from the SAME cell.
  // label is null only when the cell shows no text at all (then it is reported as unresolved).
  function readOutcomeCell(cell, idx) {
    const oddsWrap = cell.querySelector('.m-odds');
    if (!oddsWrap) return null;
    const valueEm = oddsWrap.querySelector('em.m-odds-value');
    const isLocked = !!(cell.querySelector('.m-icon-lock') || cell.classList.contains('m-outcome--disabled'));
    let odds = null;
    if (valueEm) {
      const n = parseFloat(valueEm.textContent.trim());
      if (isNaN(n)) return null;
      odds = n;
    } else if (!isLocked) {
      return null;                                   // locked = nil, anything else without odds is not a selection
    }
    return {
      label: visibleTextWithoutOdds(cell) || null,
      rawId: cell.getAttribute('data-op') || `outcome_${idx + 1}`,
      odds
    };
  }

  // Titles of the market's header row (e.g. Home / Away), used only to name line-only cells like "-0.5".
  function headerTitles(el) {
    const head = [...el.querySelectorAll('.m-table-row')].find(r => !r.querySelector('.m-odds-value, .m-outcome'));
    if (!head) return [];
    return [...head.querySelectorAll('.m-table-cell')].map(c => squash(c.textContent)).filter(Boolean);
  }
  const LINE_RE = /^[+-]?\d+(\.\d+)?(\s*[/,]\s*[+-]?\d+(\.\d+)?)?$/;

  function parseLadder(el) {
    const rows = el.querySelectorAll('.m-table-row');
    const values = {};
    const selections = [];
    if (rows.length === 0) return { values, selections };
    const columnLabels = [];
    rows[0].querySelectorAll('.m-outcome-combo-title, .m-outcome-row-specifier-combo-title').forEach(c => {
      const t = squash(c.textContent);
      if (t) columnLabels.push(t);
    });
    for (let i = 1; i < rows.length; i++) {
      const row = rows[i];
      const lineEl = row.querySelector('.m-specifier-colum-title em, .m-specifier-colum-title');
      if (!lineEl) continue;
      const line = lineEl.textContent.trim();
      const lineValues = {};
      const add = (label, rawId, n) => {
        lineValues[label || rawId] = n;
        const sel = { label: label || null, line, odds: n };
        if (n === null) sel.locked = true;
        if (!label) { sel.unresolved = true; sel.rawId = rawId; }
        selections.push(sel);
      };
      const cells = row.querySelectorAll('.m-table-cell.m-outcome');
      if (cells.length) {
        cells.forEach((cell, idx) => {
          const label = columnLabels[idx] || visibleTextWithoutOdds(cell) || null;
          const rawId = `col_${idx + 1}`;
          const oc = cell.querySelector('.m-odds-value');
          const n = oc ? parseFloat(oc.textContent.trim()) : NaN;
          if (!isNaN(n)) add(label, rawId, n);
          else if (cell.querySelector('.m-icon-lock') || cell.classList.contains('m-outcome--disabled')) add(label, rawId, null);  // locked = nil
        });
      } else {
        row.querySelectorAll('.m-odds-value').forEach((oc, idx) => {
          const label = columnLabels[idx] || null;
          const n = parseFloat(oc.textContent.trim());
          if (!isNaN(n)) add(label, `col_${idx + 1}`, n);
        });
      }
      if (Object.keys(lineValues).length) values[line] = lineValues;
    }
    return { values, selections };
  }

  function parseSimple(el) {
    const values = {};
    const selections = [];
    const heads = headerTitles(el);
    el.querySelectorAll('.m-table-cell.m-outcome, .m-table-cell.m-outcome-combo').forEach((cell, idx) => {
      const r = readOutcomeCell(cell, idx);
      if (!r) return;

      let key = r.label || r.rawId;
      if (key in values) { let k = 2; while ((`${key} #${k}`) in values) k++; key = `${key} #${k}`; }
      values[key] = r.odds;

      // a cell that shows only a line ("-0.5") takes its side (Home / Away) from the header row above it
      let side = null;
      if (r.label && LINE_RE.test(r.label) && heads.length) {
        const row = cell.closest('.m-table-row');
        if (row) {
          const outs = [...row.querySelectorAll('.m-table-cell.m-outcome, .m-table-cell.m-outcome-combo')];
          const pos = outs.indexOf(cell);
          if (pos >= 0 && outs.length === heads.length) side = heads[pos];
        }
      }
      const sel = side ? { label: side, line: r.label, odds: r.odds } : { label: r.label, odds: r.odds };
      if (r.odds === null) sel.locked = true;
      if (!r.label) { sel.unresolved = true; sel.rawId = r.rawId; }
      selections.push(sel);
    });
    return { values, selections };
  }

  // --------------------------------------------------------------------------
  // SLIDER MARKETS (the four Goal Bounds markets).
  // The page shows a two-handle range slider (.value-list labels + .m-slider-dot handles) and ONE odds
  // figure, for the range the handles currently select. There are no per-label outcome cells, so the
  // normal readers find nothing. This reads the selected range from the handle positions and the odds
  // of exactly that range. The odds of every other range are NOT in the page until a handle is moved,
  // so the market is reported as incomplete (partial) rather than as a full ladder.
  // --------------------------------------------------------------------------
  function isSlider(el) {
    return !!(el.querySelector('.value-list') && el.querySelector('.m-slider-dot'));
  }

  function parseSlider(el) {
    const none = (reason) => ({ values: {}, selections: [], reason });

    // labels along the slider, left to right (e.g. 0 1 2 3 4 5+)
    const labels = [...el.querySelectorAll('.value-list span')].map(s => squash(s.textContent)).filter(Boolean);
    if (labels.length < 2) return none('slider market: value labels not found');

    // x-centre of every tick, in the same px space as the handles' translateX
    const ticks = [...el.querySelectorAll('.m-slider-piecewise-item')].map(li => {
      const left = parseFloat(li.style.left);
      const w = parseFloat(li.style.width) || 0;
      return left + w / 2;
    });
    if (ticks.length !== labels.length || ticks.some(isNaN)) return none('slider market: ticks do not match the value labels');

    // x-centre of each handle: translateX is its left edge, so add half its width
    const dots = [...el.querySelectorAll('.m-slider-dot')];
    const minDot = el.querySelector('[data-op="slider-dot-min"]') || dots[0];
    const maxDot = el.querySelector('[data-op="slider-dot-max"]') || dots[1] || minDot;
    const centreOf = (dot) => {
      const m = String(dot.style.transform || '').match(/translateX\(\s*(-?[\d.]+)px\s*\)/);
      return m ? parseFloat(m[1]) + (parseFloat(dot.style.width) || 16) / 2 : NaN;
    };
    let minC = centreOf(minDot), maxC = centreOf(maxDot);
    if (isNaN(minC) || isNaN(maxC)) {                      // fallback: the green bar between the handles
      const bar = el.querySelector('.m-slider-process');
      const left = bar ? parseFloat(bar.style.left) : NaN;
      const width = bar ? parseFloat(bar.style.width) : NaN;
      if (isNaN(left) || isNaN(width)) return none('slider market: handle positions not readable');
      minC = left; maxC = left + width;
    }

    const pitch = (ticks[ticks.length - 1] - ticks[0]) / (ticks.length - 1);
    const idxOf = (x) => {
      let best = -1, dist = Infinity;
      ticks.forEach((t, i) => { const d = Math.abs(t - x); if (d < dist) { dist = d; best = i; } });
      return dist <= pitch * 0.3 ? best : -1;              // a handle between two ticks is not a selection
    };
    const a = idxOf(minC), b = idxOf(maxC);
    if (a < 0 || b < 0) return none('slider market: a handle is not on a tick');
    const lo = Math.min(a, b), hi = Math.max(a, b);

    // the single odds figure belongs to exactly this range
    const cell = el.querySelector('.m-table-cell.m-outcome') || el.querySelector('.m-outcome');
    const oddsEl = cell && cell.querySelector('em.odds, .m-odds-value, .odds');
    const locked = !!(cell && (cell.querySelector('.m-icon-lock') || cell.classList.contains('m-outcome--disabled')));
    let odds = null;
    if (oddsEl) { const n = parseFloat(oddsEl.textContent); if (!isNaN(n)) odds = n; }
    if (odds === null && !locked) return none('slider market: odds not found');

    const label = lo === hi ? labels[lo] : `${labels[lo]}-${labels[hi]}`;
    const sel = { label, odds, from: labels[lo], to: labels[hi] };
    if (odds === null) sel.locked = true;
    return {
      values: { [label]: odds },
      selections: [sel],
      partial: `slider market: only the selected range (${label}) is readable; the other ranges only appear when a handle is moved`
    };
  }

  function hasAnyOdd(v) {
    if (typeof v === 'number') return true;
    if (v && typeof v === 'object') return Object.values(v).some(hasAnyOdd);
    return false;
  }

  // Reads every market block on screen. A market whose heading was found is never silently dropped
  // when withFailed is true: it is kept with no selections (failed) or with all odds locked (unavailable).
  function scrapeMarkets(withFailed) {
    const markets = [];
    const seen = new Map();
    document.querySelectorAll('.m-market').forEach(block => {
      const titleEl = block.querySelector('.m-market-title .text');
      const marketName = titleEl ? squash(titleEl.innerText) : null;
      const contentEl = block.querySelector('.m-table.market-content');
      if (!marketName) return;
      if (seen.has(marketName)) { seen.get(marketName).duplicateHeading = true; return; }

      let m = null;
      if (!contentEl) {
        if (!withFailed) return;
        const closed = isMarketClosed(block);
        m = { marketName, rawMarketName: marketName, values: {}, selections: [], reason: closed ? 'market closed and could not be opened' : 'no market content found' };
        if (!closed) m.debug = { text: squash(block.innerText).slice(0, 1500), html: block.outerHTML.slice(0, 6000) };
      } else {
        let parsed = isLadder(contentEl) ? parseLadder(contentEl) : parseSimple(contentEl);
        if (!parsed.selections.length && isSlider(contentEl)) parsed = parseSlider(contentEl);   // Goal Bounds
        if (!parsed.selections.length) {
          if (!withFailed) return;
          m = { marketName, rawMarketName: marketName, values: {}, selections: [], reason: parsed.reason || 'market opened but no selections were read' };
        } else if (!hasAnyOdd(parsed.values)) {
          if (!withFailed) return;
          m = { marketName, rawMarketName: marketName, values: parsed.values, selections: parsed.selections, reason: 'all selections locked' };
        } else {
          m = { marketName, rawMarketName: marketName, values: parsed.values, selections: parsed.selections, sourceImage: 'sportybet-dom', confidence: 100 };
          if (parsed.partial) m.partial = parsed.partial;
        }
        // anything whose labels could not be read keeps its raw page text + HTML so the cause can be checked
        if (!parsed.selections.length || parsed.selections.some(s => s.unresolved)) {
          m.debug = { text: squash(contentEl.innerText).slice(0, 1500), html: contentEl.outerHTML.slice(0, 6000) };
        }
      }
      seen.set(marketName, m);
      markets.push(m);
    });
    return markets;
  }

  function mergeMarkets(existing, fresh) {
    const byName = new Map();
    (existing || []).forEach(m => byName.set(m.marketName, m));
    fresh.forEach(m => byName.set(m.marketName, m));
    return Array.from(byName.values());
  }

  function mergeIntoStore(header, freshMarkets) {
    const matchKey = location.href.split('?')[0];
    const store = getStore();
    let entry = store.find(e => e.matchKey === matchKey);
    if (!entry) { entry = { matchKey, header, markets: [] }; store.push(entry); }
    else { entry.header = header; }
    entry.markets = mergeMarkets(entry.markets, freshMarkets);
    setStore(store);
    return entry.markets.length;
  }

  // number of markets of the current match that were really read (placeholders for failed ones are not counted)
  function readMarketCount() {
    const entry = getStore().find(e => e.matchKey === location.href.split('?')[0]);
    return entry ? entry.markets.filter(m => Object.keys(m.values || {}).length > 0).length : 0;
  }

  // Finds the "All" tab of the odds tab bar (the bar that also contains "Main").
  // Only this one tab is ever clicked; the other odds tabs are left alone.
  function findOddsAllTab() {
    const leaves = [...document.querySelectorAll('body *')]
      .filter(el => el.children.length === 0 && el.textContent.trim() === 'All');
    for (const el of leaves) {
      let p = el.parentElement;
      for (let i = 0; i < 5 && p; i++, p = p.parentElement) {
        const hasMain = [...p.querySelectorAll('*')].some(x =>
          x !== el && x.children.length === 0 && x.textContent.trim() === 'Main');
        if (hasMain) return el;
      }
    }
    return null;
  }

  function findScrollContainer() {
    const firstMarket = document.querySelector('.m-market');
    if (!firstMarket) return document.scrollingElement || document.documentElement;
    let el = firstMarket.parentElement;
    while (el && el !== document.body) {
      const style = getComputedStyle(el);
      if ((style.overflowY === 'auto' || style.overflowY === 'scroll') && el.scrollHeight > el.clientHeight + 20) return el;
      el = el.parentElement;
    }
    return document.scrollingElement || document.documentElement;
  }

  function scrollStep(container) {
    if (container === document.scrollingElement || container === document.documentElement) {
      window.scrollBy(0, Math.max(300, window.innerHeight * 0.85));
    } else {
      container.scrollTop += Math.max(300, container.clientHeight * 0.85);
    }
  }
  function scrollToTop(container) {
    if (container === document.scrollingElement || container === document.documentElement) window.scrollTo(0, 0);
    else container.scrollTop = 0;
  }

  function countStatsForCurrentMatch() {
    const matchKey = location.href.split('?')[0];
    const entry = getStatsStore().find(e => e.matchKey === matchKey);
    return entry ? Object.keys(entry.stats || {}).length : 0;
  }

  // Finds a leaf with the given text that sits in the same bar as an anchor leaf
  // (used for Table's Overall / Home / Away so we never hit the odds "Home"/"Away").
  function findLeafNear(text, anchorText) {
    const leaves = [...document.querySelectorAll('body *')]
      .filter(el => el.children.length === 0 && el.textContent.trim() === text);
    for (const el of leaves) {
      let p = el.parentElement;
      for (let i = 0; i < 4 && p; i++, p = p.parentElement) {
        const hasAnchor = [...p.querySelectorAll('*')].some(x =>
          x !== el && x.children.length === 0 && x.textContent.trim() === anchorText);
        if (hasAnchor) return el;
      }
    }
    return null;
  }

  // Stats load slowly on mobile data: stay on a tab until nothing is loading and
  // nothing new has arrived for 2 s (15 s at most per tab).
  const STATS_QUIET_MS = 2000;
  const STATS_MAX_MS = 15000;
  async function waitStatsQuiet(needReply, seqBefore) {
    const start = Date.now();
    while (Date.now() - start < STATS_MAX_MS && !stopRequested) {
      const quietFor = Date.now() - Math.max(start, gismoLastAt);
      if ((!needReply || gismoSeq > seqBefore) && gismoPending <= 0 && quietFor >= STATS_QUIET_MS) return;
      await sleep(100);
    }
  }

  // Which of the needed data is not saved yet for this match (judged by the name of the stats feed).
  function missingStatsData() {
    const entry = getStatsStore().find(e => e.matchKey === location.href.split('?')[0]);
    const stats = (entry && entry.stats) || {};
    const keys = Object.keys(stats);
    const hasRows = (v) => {
      const d = Array.isArray(v) && v[0] && v[0].data;
      return !!(d && d.tables && Object.keys(d.tables).length);
    };
    const missing = [];
    if (!keys.some(k => k.startsWith('stats_season_tables/') || (k.startsWith('season_livetable/') && hasRows(stats[k])))) missing.push('Table');
    if (new Set(keys.filter(k => k.startsWith('stats_team_lastx')).map(k => k.split('/')[1])).size < 2) missing.push('Last matches');
    if (!keys.some(k => k.startsWith('stats_team_versusrecent/'))) missing.push('H2H');
    return missing;
  }

  async function openStatsTab(label, notFound) {
    const el = findLeafByText(label);
    if (!el) { notFound.add(label); return; }
    toast(`Stats: ${label}…`);
    simulateClick(el);
    await waitStatsQuiet(false, gismoSeq);

    if (label === 'Table') {
      for (const sub of ['Home', 'Away']) {
        if (stopRequested) break;
        const subEl = findLeafNear(sub, 'Overall');
        if (!subEl) { notFound.add(`Table/${sub}`); continue; }
        toast(`Stats: Table ${sub}…`);
        simulateClick(subEl);
        await waitStatsQuiet(false, gismoSeq);
      }
    }
  }

  async function autoNavigateStats() {
    const notFound = new Set();

    const statsTab = findLeafByText('Stats');
    if (!statsTab) {
      return { count: countStatsForCurrentMatch(), missing: ['Stats'], noData: missingStatsData() };
    }
    const seq = gismoSeq;
    simulateClick(statsTab);
    toast('Stats: waiting to load…');
    await waitStatsQuiet(true, seq);

    for (const label of STATS_SUBTAB_LABELS) {
      if (stopRequested) break;
      await openStatsTab(label, notFound);
    }

    // go back for anything that did not arrive: leave the tab, open it again (two rounds)
    const tabsFor = { 'Table': ['Table'], 'Last matches': ['H2H', 'H2H(New)'], 'H2H': ['H2H', 'H2H(New)'] };
    for (let round = 0; round < 2; round++) {
      const need = missingStatsData();
      if (!need.length || stopRequested) break;
      for (const label of new Set(need.flatMap(n => tabsFor[n]))) {
        if (stopRequested) break;
        await openStatsTab('Lineups', notFound);
        await openStatsTab(label, notFound);
      }
    }
    return { count: countStatsForCurrentMatch(), missing: [...notFound], noData: missingStatsData() };
  }

  // --------------------------------------------------------------------------
  // DROP — open every closed market before it is read (real + virtual football).
  // A closed market has its green arrow turned sideways (.dis-icon.hide) and no odds in the page.
  // Only the market title is clicked. The star and the "Counters" button are never touched.
  // --------------------------------------------------------------------------
  function fireClick(el) {
    if (!el) return false;
    ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(type => {
      el.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true, view: window }));
    });
    return true;
  }
  async function waitFor(fn, ms, step) {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (fn()) return true;
      await sleep(step || 60);
    }
    return !!fn();
  }

  const marketNameOf = (m) => {
    const t = m.querySelector('.m-market-title .text');
    return t ? String(t.textContent).replace(/\s+/g, ' ').trim() : '';
  };
  const isMarketClosed = (m) => {
    const icon = m.querySelector('.m-market-title .dis-icon');
    return !!(icon && icon.classList.contains('hide'));
  };
  const isMarketOpen = (m) => !isMarketClosed(m) && !!m.querySelector('.market-content, .m-table');

  // Opens one closed market: title first, then the arrow, then the name.
  // The state is re-checked before every new attempt so a slow first click is never undone.
  async function openMarket(m) {
    const title = m.querySelector('.m-market-title');
    if (!title) return false;
    const attempts = [
      () => title.click(),
      () => fireClick(title),
      () => fireClick(title.querySelector('.dis-icon')),
      () => fireClick(title.querySelector('.text'))
    ];
    for (const go of attempts) {
      if (!document.contains(m)) return false;
      if (!isMarketClosed(m)) return await waitFor(() => isMarketOpen(m), 1200);
      go();
      if (await waitFor(() => isMarketOpen(m), 1200)) return true;
    }
    return document.contains(m) && isMarketOpen(m);
  }

  const dropState = { failed: new Set(), opened: 0, streak: 0, dead: false };
  function resetDrop() { dropState.failed = new Set(); dropState.opened = 0; dropState.streak = 0; dropState.dead = false; }
  function dropNote() { return dropState.failed.size ? ` Could not open: ${[...dropState.failed].join(', ')}.` : ''; }

  async function dropClosed() {
    if (dropState.dead) return;
    for (const m of [...document.querySelectorAll('.m-market')]) {
      if (stopRequested) return;
      if (!document.contains(m) || !isMarketClosed(m)) continue;
      const name = marketNameOf(m);
      if (await openMarket(m)) {
        dropState.opened++; dropState.streak = 0; dropState.failed.delete(name);
        await sleep(150);
      } else {
        dropState.failed.add(name);
        // nothing has ever opened and three in a row refuse: stop trying, save the time
        if (++dropState.streak >= 3 && dropState.opened === 0) { dropState.dead = true; return; }
      }
    }
  }

  // --------------------------------------------------------------------------
  // v5.12 — REAL BASKETBALL: the only stats data kept is the H2H(New) tab
  // (Team stats + Last matches + Next Matches). Its data arrives as stats_team_seasonmatches/<team>/<season>,
  // one feed per team. Football tabs (H2H, Comparison, Lineups, Table, Standings, Commentary, Probability) are not opened.
  // --------------------------------------------------------------------------
  function missingBasketballData() {
    const entry = getStatsStore().find(e => e.matchKey === location.href.split('?')[0]);
    const keys = Object.keys((entry && entry.stats) || {});
    const teams = new Set(keys.filter(k => k.startsWith('stats_team_seasonmatches/')).map(k => k.split('/')[1]));
    return teams.size < 2 ? ['H2H(New)'] : [];
  }

  async function bbOpenNextMatches() {
    const next = findLeafByText('Next Matches');
    if (!next) return false;
    toast('Stats: H2H(New) Next Matches…');
    simulateClick(next);
    await waitStatsQuiet(false, gismoSeq);
    const last = findLeafByText('Last matches');
    if (last) { simulateClick(last); await sleep(400); }   // leave the tab as it was found
    return true;
  }

  async function autoNavigateBasketballStats() {
    const notFound = new Set();
    const statsTab = findLeafByText('Stats');
    if (!statsTab) return { count: countStatsForCurrentMatch(), missing: ['Stats'], noData: missingBasketballData() };
    const seq = gismoSeq;
    simulateClick(statsTab);
    toast('Stats: waiting to load…');
    await waitStatsQuiet(true, seq);

    await openStatsTab('H2H(New)', notFound);
    if (!notFound.has('H2H(New)')) await bbOpenNextMatches();

    // anything missing: leave the Stats tab (via Markets) and come back to H2H(New), two rounds
    for (let round = 0; round < 2; round++) {
      if (!missingBasketballData().length || stopRequested) break;
      const mk = findLeafByText('Markets');
      if (mk) { simulateClick(mk); await sleep(600); }
      const st = findLeafByText('Stats');
      if (st) { const sq = gismoSeq; simulateClick(st); await waitStatsQuiet(true, sq); }
      await openStatsTab('H2H(New)', notFound);
    }
    return { count: countStatsForCurrentMatch(), missing: [...notFound], noData: missingBasketballData() };
  }

  async function runSportyReal() {
    const header = getHeader();
    if (!header.homeTeam && !header.awayTeam) { runSummary = 'No match detected — open a real match page first.'; return; }

    const allTab = findOddsAllTab();
    if (allTab) {
      toast('Selecting "All" tab…');
      simulateClick(allTab);
      await sleep(900);
    } else {
      toast('"All" tab not found — scraping what is shown.');
    }

    toast('Scraping odds…');
    const container = findScrollContainer();
    scrollToTop(container);
    await sleep(300);

    resetDrop();
    let lastCount = 0, stagnant = 0;
    for (let i = 0; i < 60; i++) {
      if (stopRequested) break;
      await dropClosed();
      const total = mergeIntoStore(header, scrapeMarkets(true));
      if (total === lastCount) { stagnant++; if (stagnant >= 4) break; }
      else { stagnant = 0; }
      lastCount = total;
      scrollStep(container);
      await sleep(550);
    }
    if (stopRequested) { runSummary = `Stopped — ${readMarketCount()} market(s) kept.`; return; }

    const bball = isRealBasketballPage();
    toast(bball ? 'Scraping Stats (H2H(New) only)…' : 'Scraping Stats…');
    const r = bball ? await autoNavigateBasketballStats() : await autoNavigateStats();
    let msg = `${stopRequested ? 'Stopped' : (bball ? 'Basketball match saved' : 'Match saved')} — ${readMarketCount()} market(s), ${r.count} stat endpoint(s).`;
    if (r.missing.length) msg += ` Not found: ${r.missing.join(', ')}.`;
    if (r.noData.length) msg += ` STILL MISSING: ${r.noData.join(', ')}. Reload the page, don't open Stats, press S again.`;
    runSummary = msg + dropNote();
  }
  // Each market leaves with: normalized + raw heading, period, team, named selections
  // (label + line + odds), extraction status, issues. `values` is kept as before.
  // ==========================================================================
  const escRe = (s) => String(s).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

  function periodOf(raw) {
    const n = String(raw || '').toLowerCase();
    if (/half[\s-]*time\s*\/\s*full[\s-]*time/.test(n)) return 'Full Time';       // HT/FT markets cover both halves
    const first = /\b(1st|first)[\s-]*half\b/.test(n);
    const second = /\b(2nd|second)[\s-]*half\b/.test(n);
    if (first && second) return 'Full Time';
    if (second) return 'Second Half';
    if (first || /\bhalf[\s-]*time\b/.test(n)) return 'First Half';                // "Half-time Double Chance & Total Goals"
    return 'Full Time';
  }

  function teamOf(raw, header) {
    const n = String(raw || '').toLowerCase();
    const h = String(header.homeTeam || '').toLowerCase();
    const a = String(header.awayTeam || '').toLowerCase();
    if (h && n.includes(h)) return 'Home Team';
    if (a && n.includes(a)) return 'Away Team';
    if (/\bhome team\b|[-–]\s*home\s*$/.test(n)) return 'Home Team';
    if (/\baway team\b|[-–]\s*away\s*$/.test(n)) return 'Away Team';
    return null;
  }

  // The club names in a heading become Home Team / Away Team; the original stays in rawMarketName.
  function normalizeMarketName(raw, header) {
    let n = String(raw || '');
    if (header.homeTeam) n = n.replace(new RegExp(escRe(header.homeTeam), 'ig'), 'Home Team');
    if (header.awayTeam) n = n.replace(new RegExp(escRe(header.awayTeam), 'ig'), 'Away Team');
    return n;
  }

  // Markets stored by an older version have no `selections`: rebuild them from `values`.
  function selectionsFromValues(values) {
    const out = [];
    const generic = (k) => /^(outcome|col)_\d+$/.test(k);
    const make = (label, odds, line) => {
      const s = { label: generic(label) ? null : label, odds };
      if (line !== undefined) s.line = line;
      if (odds === null) s.locked = true;
      if (!s.label) { s.unresolved = true; s.rawId = label; }
      return s;
    };
    Object.entries(values || {}).forEach(([k, v]) => {
      if (v && typeof v === 'object') Object.entries(v).forEach(([lk, o]) => out.push(make(lk, o, k)));
      else out.push(make(k, v));
    });
    return out;
  }

  function finalizeMarket(m, header) {
    const raw = m.rawMarketName || m.marketName;
    const selections = Array.isArray(m.selections) ? m.selections : selectionsFromValues(m.values);
    const captured = selections.filter(s => typeof s.odds === 'number' && !isNaN(s.odds)).length;
    const unresolved = selections.filter(s => !s.label).length;
    const issues = [];
    if (m.reason) issues.push(m.reason);
    if (m.partial) issues.push(m.partial);
    if (unresolved) issues.push(`${unresolved} selection(s) without a readable label`);
    const seenSel = new Set();
    let dup = 0;
    selections.forEach(s => {
      const k = `${s.line || ''}|${s.label || s.rawId || ''}`;
      if (seenSel.has(k)) dup++; else seenSel.add(k);
    });
    if (dup) issues.push(`${dup} duplicate selection(s)`);
    if (m.duplicateHeading) issues.push('heading appears more than once on the page; only the first block was kept');

    let status;
    if (selections.length === 0) status = 'failed';
    else if (captured === 0) status = 'unavailable';
    else if (captured < selections.length || unresolved || m.partial) status = 'incomplete';
    else status = 'complete';

    const out = {
      marketName: normalizeMarketName(raw, header),
      rawMarketName: raw,
      period: periodOf(raw),
      team: teamOf(raw, header),
      status,
      capturedSelections: captured,
      totalSelections: selections.length,
      selections
    };
    if (issues.length) out.issues = issues;
    if (m.debug && (unresolved || selections.length === 0)) out.debug = m.debug;
    out.values = m.values || {};
    out.sourceImage = m.sourceImage || 'sportybet-dom';
    out.confidence = m.confidence === undefined ? 100 : m.confidence;
    return out;
  }

  const labelKey = (s) => squash(s).toLowerCase().replace(/\s*&\s*/g, ' & ').replace(/\s*\/\s*/g, '/');

  // The two confirmed Double Chance & Total Goals mappings from the specification (only for match 73068192).
  function fixtureRegression(match, markets) {
    if (match.matchId !== FIXTURE_ID) return null;
    const checks = Object.entries(FIXTURE_CHECKS).map(([name, exp]) => {
      const m = markets.find(x => String(x.rawMarketName).toLowerCase() === name.toLowerCase());
      if (!m) return { market: name, found: false };
      const got = new Map(m.selections.map(s => [labelKey(s.label), s.odds]));
      const missingLabels = [], oddsDiffer = [];
      Object.entries(exp.odds).forEach(([lab, o]) => {
        const k = labelKey(lab);
        if (!got.has(k)) missingLabels.push(lab);
        else if (got.get(k) !== o) oddsDiffer.push({ label: lab, expected: o, got: got.get(k) });
      });
      return {
        market: name, found: true,
        periodOk: m.period === exp.period,
        labelsOk: missingLabels.length === 0,
        oddsOk: oddsDiffer.length === 0,
        missingLabels, oddsDiffer, selectionCount: m.selections.length
      };
    });
    return {
      fixture: FIXTURE_ID,
      note: 'labelsOk + periodOk are the label test; oddsOk compares with the specification screenshots, odds may have moved since',
      checks
    };
  }

  function exportMatch(entry) {
    const header = entry.header || {};
    const idm = String(entry.matchKey || '').match(/sr:match:(\d+)/i);
    const match = {
      homeTeam: header.homeTeam || null,
      awayTeam: header.awayTeam || null,
      competition: header.league || null,
      matchId: idm ? idm[1] : null,
      matchDate: header.matchDate || null,
      matchTime: header.matchTime || null,
      sport: sportOfKey(entry.matchKey),
      source: 'SportyBet',
      url: entry.matchKey
    };
    const markets = (entry.markets || []).map(m => finalizeMarket(m, header));

    const count = (s) => markets.filter(m => m.status === s).length;
    const issues = [];
    markets.forEach(m => (m.issues || []).forEach(i => issues.push({ market: m.rawMarketName, issue: i })));
    if (!match.homeTeam || !match.awayTeam) issues.push({ market: null, issue: 'home/away team not read from the page header' });
    if (!match.matchId) issues.push({ market: null, issue: 'match ID not found in the URL' });
    const validation = {
      marketsTotal: markets.length,
      complete: count('complete'),
      incomplete: count('incomplete'),
      unavailable: count('unavailable'),
      failed: count('failed'),
      issues
    };
    const reg = fixtureRegression(match, markets);
    if (reg) validation.regression = reg;

    return { matchKey: entry.matchKey, match, header: entry.header, markets, stats: entry.stats || {}, validation };
  }

  function buildFootballMerged() {
    const map = new Map();
    getStore().forEach(e => {
      if ((e.markets || []).length === 0) return;
      map.set(e.matchKey, { matchKey: e.matchKey, header: e.header, markets: e.markets, stats: {} });
    });
    getStatsStore().forEach(e => {
      if (Object.keys(e.stats || {}).length === 0) return;
      const cur = map.get(e.matchKey) || { matchKey: e.matchKey, header: e.header, markets: [], stats: {} };
      cur.stats = e.stats;
      if (!cur.header) cur.header = e.header;
      map.set(e.matchKey, cur);
    });
    const matches = [...map.values()].map(exportMatch);
    return { exportedAt: new Date().toISOString(), totalMatches: matches.length, matches };
  }

  const VF_MAX = 50;
  const vfDigits = (s) => { const m = String(s || '').match(/\d+/); return m ? m[0] : ''; };
  const vfClean = (s) => String(s || '').replace(/\s+/g, ' ').trim();
  const isShown = (el) => !!el && el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';

  function vfGameId() {
    const el = document.querySelector('.event-gameid');
    const m = el ? el.textContent.match(/Game ID\s*(\d+)/i) : null;
    return m ? m[1] : '';
  }
  function vfHeader() {
    const q = (s) => document.querySelector('.m-event-title-team-horizontal ' + s);
    const teams = document.querySelectorAll('.m-event-title-team-horizontal .team-name');
    const dateText = q('.date-time .date') ? vfClean(q('.date-time .date').textContent) : '';
    const dm = dateText.match(/\d{1,2}\/\d{1,2}/);
    const lg = document.querySelector('.m-event-league');
    return {
      gameId: vfGameId(),
      home: teams[0] ? vfClean(teams[0].textContent) : null,
      away: teams[1] ? vfClean(teams[1].textContent) : null,
      league: lg ? vfClean(lg.textContent) : null,
      dateText,
      date: dm ? dm[0] : '',
      time: q('.date-time .time') ? vfClean(q('.date-time .time').textContent) : ''
    };
  }

  // ---- Switch match list ----
  function vfRows() {
    const panel = document.querySelector('#event-side-panel');
    if (!panel) return [];
    const rows = [];
    let day = '';
    panel.querySelectorAll('.day-date, .side-panel-event').forEach(el => {
      if (el.classList.contains('day-date')) {
        const dm = vfClean(el.textContent).match(/\d{1,2}\/\d{1,2}/);
        day = dm ? dm[0] : '';
        return;
      }
      const w = el.querySelector('.event-wrapper');
      if (!w) return;
      const names = [...w.querySelectorAll('.team-name')].map(n => vfClean(n.textContent));
      if (names.length < 2) return;
      const timeEl = w.querySelector('.date-time .time');
      const time = timeEl ? vfClean(timeEl.textContent) : '';
      const live = !!el.querySelector('.live-action') || !time;
      rows.push({ el: w, home: names[0], away: names[1], time, day, live, key: `${day}|${time}|${names[0]}|${names[1]}` });
    });
    return rows;
  }
  const vfPanelShown = () => isShown(document.querySelector('#event-side-panel'));

  async function vfOpenList() {
    if (vfRows().length && vfPanelShown()) return true;
    const btn = document.querySelector('.switch-match-btn-list');
    if (btn && !vfPanelShown()) {
      btn.click();
      await waitFor(() => vfPanelShown() && vfRows().length > 0, 3000, 100);
    }
    return vfRows().length > 0;
  }
  async function vfClosePanel() {
    if (!vfPanelShown()) return;
    const x = document.querySelector('#event-side-panel .side-bar-header svg');
    if (x) { fireClick(x); if (await waitFor(() => !vfPanelShown(), 1500, 100)) return; }
    const mask = document.querySelector('.side-panel-container .drawer__mask');
    if (mask) { fireClick(mask); await waitFor(() => !vfPanelShown(), 1500, 100); }
  }

  // Goes to a row of the list and waits until the new match is on screen.
  async function vfGo(row, prevId) {
    const tries = [
      () => row.el.click(),
      () => fireClick(row.el),
      () => { const c = row.el.querySelector('.date-time'); if (c) c.click(); }
    ];
    for (const go of tries) {
      go();
      if (await waitFor(() => { const g = vfGameId(); return !!g && g !== prevId; }, 3500, 100)) {
        await vfClosePanel();
        await waitFor(() => document.querySelector('.m-market') || /\/live\//i.test(location.pathname), 8000, 100);
        await sleep(300);
        return true;
      }
    }
    return false;
  }

  // ---- odds of the match on screen ("All" tab, closed markets opened) ----
  async function vfCollectMarkets() {
    let allTab = findOddsAllTab();
    if (!allTab) {                                   // v5.12: the page may still be on its Stats tab
      const mk = findLeafByText('Markets');
      if (mk) { simulateClick(mk); await sleep(800); allTab = findOddsAllTab(); }
    }
    if (allTab) { simulateClick(allTab); await sleep(900); }
    const container = findScrollContainer();
    scrollToTop(container);
    await sleep(300);
    let markets = [], lastCount = 0, stagnant = 0;
    for (let i = 0; i < 60; i++) {
      if (stopRequested) break;
      await dropClosed();
      markets = mergeMarkets(markets, scrapeMarkets());
      if (markets.length === lastCount) { stagnant++; if (stagnant >= 4) break; }
      else { stagnant = 0; }
      lastCount = markets.length;
      scrollStep(container);
      await sleep(550);
    }
    return markets;
  }

  // ---- Over 2.5 into the betslip ----
  function getSlipCount() {
    const el = document.querySelector('.betslip-theme-icon__count') || document.querySelector('[data-op="betslip-multi-count"]');
    if (!el) return null;
    const n = parseInt(String(el.textContent).replace(/\D/g, ''), 10);
    return isNaN(n) ? null : n;
  }
  async function vfClickOver25() {
    const cell = document.querySelector('[data-op="o/u-over-2.5"]');
    if (!cell) return { status: 'missing', odds: null };
    const oddsEl = cell.querySelector('.m-odds-value');
    const odds = oddsEl ? parseFloat(oddsEl.textContent.trim()) : null;
    if (cell.querySelector('.m-icon-lock') || cell.classList.contains('m-outcome--disabled') || odds === null || isNaN(odds)) {
      return { status: 'locked', odds: null };
    }
    const before = getSlipCount();
    const cls0 = cell.className;
    cell.click();
    if (before !== null) {
      let ok = await waitFor(() => getSlipCount() !== before, 1500, 80);
      if (!ok) { fireClick(cell); ok = await waitFor(() => getSlipCount() !== before, 1500, 80); }
      const after = getSlipCount();
      if (after === before + 1) return { status: 'added', odds };
      if (after === before - 1) {          // it was already in the slip and the tap removed it: put it back
        cell.click();
        await waitFor(() => getSlipCount() === before, 1500, 80);
        return { status: getSlipCount() === before ? 'added' : 'failed', odds };
      }
      return { status: 'failed', odds };
    }
    const changed = await waitFor(() => cell.className !== cls0, 1500, 80);
    return { status: changed ? 'clicked' : 'failed', odds };
  }

  // ---- v5.12: Stats tab + League Info of the match on screen, read BEFORE the walk moves to the next match ----
  // Everything the page shows is kept as text lines (nothing is calculated or guessed). If the page also answers with
  // JSON while a tab opens, those answers are kept next to the text (see vfNet). Own buttons / toast are hidden while reading.
  const VF_LEAGUE_TABS = ['Schedule', 'Standings', 'Results'];
  const vfStat = { stats: 0, statsFail: 0, league: 0, leagueFail: 0, closeFail: 0 };

  function vfLinesOf(root) {
    const own = [...document.querySelectorAll('#babayaga-toast, #babayaga-stack, #babayaga-status')];
    const old = own.map(e => e.style.display);
    own.forEach(e => { e.style.display = 'none'; });
    let text = '';
    try { text = (root || document.body).innerText || ''; } finally { own.forEach((e, i) => { e.style.display = old[i]; }); }
    return text.split('\n').map(vfClean).filter(Boolean);
  }

  // The element that scrolls (largest scrollable box inside root, or the page itself).
  function vfScroller(root) {
    let best = null, bestArea = 0;
    for (const el of [...(root ? [root] : []), ...(root || document.body).querySelectorAll('*')]) {
      const st = getComputedStyle(el);
      if ((st.overflowY === 'auto' || st.overflowY === 'scroll') && el.scrollHeight > el.clientHeight + 40) {
        const a = el.clientHeight * el.clientWidth;
        if (a > bestArea) { best = el; bestArea = a; }
      }
    }
    return best || (root ? null : (document.scrollingElement || document.documentElement));
  }

  // Reads the visible text, scrolls down in steps and adds every new line, so lazily drawn rows are included.
  async function vfScrollRead(root) {
    const scroller = vfScroller(root);
    const seen = new Set(), lines = [];
    const take = () => { let n = 0; for (const l of vfLinesOf(root)) { if (!seen.has(l)) { seen.add(l); lines.push(l); n++; } } return n; };
    take();
    if (scroller) {
      const isPage = scroller === document.scrollingElement || scroller === document.documentElement;
      if (isPage) window.scrollTo(0, 0); else scroller.scrollTop = 0;
      await sleep(250);
      take();
      let stagnant = 0;
      for (let i = 0; i < 40 && !stopRequested; i++) {
        const before = isPage ? window.scrollY : scroller.scrollTop;
        if (isPage) window.scrollBy(0, Math.max(300, window.innerHeight * 0.8));
        else scroller.scrollTop += Math.max(200, scroller.clientHeight * 0.8);
        await sleep(450);
        const added = take();
        const after = isPage ? window.scrollY : scroller.scrollTop;
        if (after === before) { stagnant += 2; } else if (added === 0) { stagnant++; } else { stagnant = 0; }
        if (stagnant >= 2) break;
      }
      if (isPage) window.scrollTo(0, 0); else scroller.scrollTop = 0;
    }
    return lines;
  }

  async function vfNetQuiet(minQuiet, maxWait) {
    const start = Date.now();
    while (Date.now() - start < maxWait && !stopRequested) {
      const last = Math.max(start, gismoLastAt, vfNetLastAt);
      if (gismoPending <= 0 && vfNetPending <= 0 && Date.now() - last >= minQuiet) return;
      await sleep(100);
    }
  }

  // The League Info sheet: the smallest element that holds the title and the Schedule tab.
  function vfLeagueSheet() {
    const title = findLeafByText('vFootball League Info');
    const sched = findLeafByText('Schedule');
    if (!title || !sched) return null;
    let el = title;
    while (el && el !== document.body && !el.contains(sched)) el = el.parentElement;
    return (el && el !== document.body) ? el : null;
  }

  async function vfCloseLeagueSheet(sheet) {
    const gone = () => !document.contains(sheet) || !isShown(sheet) || !isShown(findLeafByText('vFootball League Info'));
    const tries = [
      () => {                                   // the X sits in the title row, next to the title
        const title = findLeafByText('vFootball League Info');
        let row = title && title.parentElement;
        for (let i = 0; i < 3 && row; i++, row = row.parentElement) {
          const x = [...row.querySelectorAll('[class*="close" i], svg, [class*="icon" i]')].find(n => !n.contains(title));
          if (x) { fireClick(x); return; }
        }
      },
      () => document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true })),
      () => { const m = document.querySelector('.drawer__mask'); if (m) fireClick(m); }
    ];
    for (const go of tries) {
      if (gone()) return true;
      try { go(); } catch (e) { /* try the next way */ }
      if (await waitFor(gone, 1500, 100)) return true;
    }
    return gone();
  }

  async function vfReadStatsTab() {
    const tab = findLeafByText('Stats');
    if (!tab) return { ok: false, reason: 'Stats tab not found', lines: [] };
    vfNetPhase = 'stats';
    simulateClick(tab);
    await sleep(700);
    await vfNetQuiet(1800, 12000);
    const lines = await vfScrollRead(null);
    // keep only what follows the Markets / Stats tab bar: the page header is not stats
    let from = 0;
    for (let i = 0; i < lines.length; i++) {
      if (/^Markets\s+Stats$/.test(lines[i])) { from = i + 1; break; }
      if (lines[i] === 'Markets' && lines[i + 1] === 'Stats') { from = i + 2; break; }
    }
    const body = lines.slice(from);
    return { ok: body.length > 0, reason: body.length ? '' : 'Stats tab opened but shows no text', lines: body };
  }

  async function vfReadLeagueInfo() {
    const btn = findLeafByText('League Info');
    if (!btn) return { ok: false, reason: 'League Info button not found', tabs: {} };
    vfNetPhase = 'leagueInfo';
    simulateClick(btn);
    if (!(await waitFor(() => !!vfLeagueSheet(), 4000, 100))) return { ok: false, reason: 'League Info did not open', tabs: {} };
    await vfNetQuiet(1500, 8000);
    let sheet = vfLeagueSheet();
    const tabs = {};
    for (const label of VF_LEAGUE_TABS) {
      if (stopRequested) break;
      sheet = vfLeagueSheet() || sheet;
      const leaf = findLeafByText(label);
      if (!leaf) { tabs[label] = { ok: false, lines: [] }; continue; }
      vfNetPhase = 'leagueInfo:' + label;
      simulateClick(leaf);
      await sleep(600);
      await vfNetQuiet(1500, 8000);
      sheet = vfLeagueSheet() || sheet;
      const lines = await vfScrollRead(sheet);
      tabs[label] = { ok: lines.length > 0, lines };
    }
    const closed = sheet ? await vfCloseLeagueSheet(sheet) : true;
    if (!closed) vfStat.closeFail++;
    const ok = VF_LEAGUE_TABS.every(l => tabs[l] && tabs[l].ok);
    return { ok, reason: ok ? '' : 'some League Info tabs are empty', tabs, closed };
  }

  // One call per match, between the odds/slip step and the move to the next match.
  async function vfCollectStatsAndLeague() {
    vfNet = [];
    let stats = { ok: false, reason: 'not read', lines: [] }, leagueInfo = { ok: false, reason: 'not read', tabs: {} };
    try {
      toast('vFootball: reading Stats…');
      stats = await vfReadStatsTab();
      if (!stopRequested) {
        toast('vFootball: reading League Info…');
        leagueInfo = await vfReadLeagueInfo();
      }
    } catch (e) {
      console.error(e);
      const reason = 'error: ' + (e && e.message || e);
      if (!stats.ok) stats = { ok: false, reason, lines: stats.lines || [] };
      else leagueInfo = { ok: false, reason, tabs: leagueInfo.tabs || {} };
    }
    const net = vfNet; vfNet = null; vfNetPhase = '';
    // back to the Markets tab, so the next match opens where its odds are read
    const mk = findLeafByText('Markets');
    if (mk) { simulateClick(mk); await sleep(500); }
    if (stats.ok) vfStat.stats++; else vfStat.statsFail++;
    if (leagueInfo.ok) vfStat.league++; else vfStat.leagueFail++;
    return { stats, leagueInfo, net };
  }

  // Answers are stored once per distinct body (the same League Info answer is seen for many matches).
  function vfStoreNet(state, net) {
    const hash = (str) => { let h = 5381; for (let i = 0; i < str.length; i++) h = ((h << 5) + h + str.charCodeAt(i)) | 0; return (h >>> 0).toString(36) + '_' + str.length; };
    return (net || []).map(n => {
      if (n.truncated || !n.body) return { phase: n.phase, url: n.url, truncated: true, bytes: n.bytes || 0 };
      const k = hash(n.body);
      if (!state.bodies[k]) state.bodies[k] = n.body;
      return { phase: n.phase, url: n.url, ref: k };
    });
  }

  // ---- the walk ----
  async function runVFWalk() {
    resetDrop();
    const state = loadVF();
    const seen = new Set(state.matches.map(m => m.rowKey));
    const slip = { added: 0, clicked: 0, locked: 0, missing: 0, failed: 0 };
    vfStat.stats = vfStat.statsFail = vfStat.league = vfStat.leagueFail = vfStat.closeFail = 0;
    let added = 0, steps = 0, navFail = 0, end = '', curKey = '', hk = '';

    await vfClosePanel();
    for (let guard = 0; guard < 200; guard++) {
      if (stopRequested) { end = 'stopped'; break; }
      const h = vfHeader();
      hk = (h.gameId && h.home && h.away) ? `${h.date}|${h.time}|${h.home}|${h.away}` : '';
      if (!h.gameId || !h.home || !h.away) {
        if (steps === 0) { end = 'no pre-match vFootball page — open a match first'; break; }
        seen.add(curKey);                       // the match went live while walking: skip it
      } else {
        const rowKey = `${h.date}|${h.time}|${h.home}|${h.away}`;
        seen.add(rowKey);
        if (!state.visited.includes(h.gameId)) {
          toast(`vFootball ${added + 1}/${VF_MAX}: ${h.home} vs ${h.away}`);
          const markets = await vfCollectMarkets();
          if (stopRequested) { end = 'stopped'; break; }
          if (markets.length) {
            const over25 = await vfClickOver25();
            slip[over25.status] = (slip[over25.status] || 0) + 1;
            const extra = await vfCollectStatsAndLeague();     // v5.12: Stats + League Info BEFORE the next match
            state.matches.push({
              gameId: h.gameId, rowKey, league: h.league, homeTeam: h.home, awayTeam: h.away,
              date: h.date, dateText: h.dateText, time: h.time, scrapedAt: new Date().toISOString(),
              markets, over25,
              stats: extra.stats, leagueInfo: extra.leagueInfo, net: vfStoreNet(state, extra.net)
            });
            state.visited.push(h.gameId);
            saveVF(state);
            added++;
          }
        }
        if (added >= VF_MAX) { end = 'limit'; break; }
      }
      steps++;

      if (!(await vfOpenList())) { end = 'could not open Switch match'; break; }
      const rows = vfRows().filter(r => !r.live);
      const idx = rows.findIndex(r => r.key === hk || r.key === curKey);
      const next = (idx >= 0 ? rows.slice(idx + 1) : rows).find(r => !seen.has(r.key));
      if (!next) { await vfClosePanel(); end = 'last match'; break; }

      const prevId = vfGameId();
      if (await vfGo(next, prevId)) { navFail = 0; curKey = next.key; seen.add(next.key); }
      else {
        seen.add(next.key);
        if (++navFail >= 3) { await vfClosePanel(); end = 'could not open the next match'; break; }
      }
    }
    await vfClosePanel();

    let msg = `vFootball: ${added} match(es) saved`;
    if (end === 'limit') msg += ` (limit ${VF_MAX})`;
    else if (end === 'last match') msg += ' (last match reached)';
    else if (end) msg += ` — ${end}`;
    msg += '.';
    const parts = [];
    if (slip.added) parts.push(`${slip.added} added`);
    if (slip.clicked) parts.push(`${slip.clicked} clicked`);
    if (slip.locked) parts.push(`${slip.locked} locked`);
    if (slip.missing) parts.push(`${slip.missing} missing`);
    if (slip.failed) parts.push(`${slip.failed} failed`);
    if (parts.length) msg += ` Over 2.5: ${parts.join(', ')}.`;
    msg += ` Stats: ${vfStat.stats} read${vfStat.statsFail ? `, ${vfStat.statsFail} empty/not found` : ''}.`;
    msg += ` League Info: ${vfStat.league} read${vfStat.leagueFail ? `, ${vfStat.leagueFail} incomplete/not found` : ''}.`;
    if (vfStat.closeFail) msg += ` League Info sheet would not close ${vfStat.closeFail} time(s).`;
    runSummary = msg + dropNote();
  }
  const ALL_49 = Array.from({ length: 49 }, (_, i) => i + 1);
  const ALL_21 = Array.from({ length: 21 }, (_, i) => i + 1);
  const ALL_32 = Array.from({ length: 32 }, (_, i) => i + 1);
  const ALL_40 = Array.from({ length: 40 }, (_, i) => i + 1);
  let rBusy = false;
  let rStop = false;

  function getRState() { return gmGetJson(R_STATE_KEY, null); }
  function setRState(s) { gmSetJson(R_STATE_KEY, s); }
  function rLeft(s) { return s ? s.total - s.done : 0; }
  // BABAYAGA: the last all-matches bet (st.finalAll, st.fin 0/1/2) counts as one more thing to do
  function rRemaining(s) { return s ? rLeft(s) + (s.finalAll && s.fin !== 2 ? 1 : 0) : 0; }
  const R_RUN_MAX_AGE = 20 * 60 * 1000;   // a run flag older than this is forgotten (browser closed, etc.)
  const R_RUN_STALE   = 3500;             // heartbeat older than this = nobody is running R any more
  function rRunInfo() { return gmGetJson(R_RUN_KEY, null); }
  function setRunInfo(on) { gmSetJson(R_RUN_KEY, on ? { on: true, ts: Date.now() } : null); }
  function rRunActive() { const i = rRunInfo(); return !!(i && i.on && Date.now() - i.ts < R_RUN_MAX_AGE); }
  const cleanText = (t) => String(t || '').replace(/\s+/g, ' ').trim();

  // Every selection on the slip, top to bottom: { row, name }.
  function readSlipRows() {
    const rows = [];
    document.querySelectorAll('.bet-swipe-container').forEach(row => {
      const nameEl = row.querySelector('.event-name');
      const name = nameEl ? cleanText(nameEl.textContent) : '';
      if (name) rows.push({ row, name });
    });
    return rows;
  }
  // Only the rows that are really on screen (a slip that is closed does not count).
  const rVisibleRows = () => readSlipRows().filter(r => isShown(r.row));

  // BABAYAGA: a bet keeps the slip positions listed in st.bets[st.done] (1 = top of the slip); every other match is removed.
  // (The scraper chose the groups from its own tables; the app now hands over the finished list of bets.)
  function rGroupNames(st) {
    const keep = new Set(st.bets[st.done]);
    return st.names.filter((n, i) => !keep.has(i + 1));
  }
  function rKept(st) { return st.single ? st.pool : st.bets[0].length; }

  // BABAYAGA: "full game alone": the whole slip is ONE single bet. No removing, no Rebet, no Flexi.
  async function rSingle(st) {
    const tag = 'Full game';
    await rWaitOnline();
    if (rSuccessOn()) {
      const e0 = await rLeaveSuccess('ok');
      if (e0) return `${tag}: ${e0}`;
      st.done = st.total; st.step = 0; setRState(st);
      return `R finished — ${st.done} groups placed.`;
    }
    if (!(await rEnsureSlip(st.pool, 4000, 5000))) return `Load the full slip (${st.pool} matches) first.`;
    toast(`${tag}: placing the bet…`);
    const e = await rPlaceBet(st, false, tag);
    if (e) return e;
    const eO = await rLeaveSuccess('ok');
    if (eO) return `${tag}: ${eO}`;
    st.done = st.total; st.step = 0; setRState(st);
    return `R finished — ${st.done} groups placed.`;
  }

  // Waits (up to ~1.2 s) until the match is really gone from the slip.
  async function slipRowGone(name) {
    for (let i = 0; i < 40; i++) {
      await sleep(30);
      if (!readSlipRows().some(r => r.name === name)) return true;
    }
    return false;
  }

  // Presses the slip's own X on one row and confirms the row disappeared.
  // The X on the left of each row is the .m-outcomes-opt control; the swipe-delete strip
  // on the right (.delete) is only a fallback.
  async function removeSlipRow(row, name) {
    const x = row.querySelector('.m-outcomes-opt');
    if (x) {
      x.click();
      if (await slipRowGone(name)) return true;
    }
    const del = row.querySelector('.delete');
    if (del) {
      const target = del.querySelector('svg') || del;
      ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(type => {
        target.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true }));
      });
      if (await slipRowGone(name)) return true;
    }
    return false;
  }

  // Removes the current group's matches from the slip.
  async function rRemoveGroup(st) {
    let removed = 0;
    for (const name of rGroupNames(st)) {
      const hit = readSlipRows().find(r => r.name === name);
      if (!hit) continue;
      if (await removeSlipRow(hit.row, name)) removed++;
      else return { removed, failed: name };
    }
    return { removed, failed: null };
  }

  // ---- finding buttons by the text the page shows (own text of the element, case-insensitive) ----
  const rOwn = (el) => squash([...el.childNodes].filter(n => n.nodeType === 3).map(n => n.nodeValue).join(' '));
  const rInView = (el) => {
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && r.bottom > 0 && r.top < window.innerHeight;
  };
  const rIs = (s) => (t) => t === s;

  function rFindAll(test, root) {
    const out = [];
    (root || document.body).querySelectorAll('*').forEach(el => {
      const raw = rOwn(el);
      if (!raw) return;
      if (!test(raw.toLowerCase(), raw)) return;
      if (el.closest('#babayaga-stack, #babayaga-toast')) return;
      if (!isShown(el)) return;
      out.push(el);
    });
    return out;
  }
  // True when the element is really the top layer at its centre (not hidden under another page or sheet).
  // The floating S/C/R stack does not count as covering.
  function rTop(el) {
    const r = el.getBoundingClientRect();
    const x = Math.min(Math.max(r.left + r.width / 2, 1), window.innerWidth - 1);
    const y = Math.min(Math.max(r.top + r.height / 2, 1), window.innerHeight - 1);
    const t = document.elementFromPoint(x, y);
    return !!t && (el.contains(t) || t.contains(el) || !!t.closest('#babayaga-stack'));
  }
  function rFind(test, root) {
    const all = rFindAll(test, root);
    if (!all.length) return null;
    const vis = all.filter(rInView);
    const pool = vis.length ? vis : all;
    const top = vis.length ? pool.filter(rTop) : [];
    const use = top.length ? top : pool;
    return use[use.length - 1];
  }
  // Fallback when the label is not the element's own text: the smallest visible element whose whole text is the label.
  function rFindText(label) {
    const hits = [];
    document.body.querySelectorAll('button, a, div, span, p, li').forEach(el => {
      if (squash(el.textContent).toLowerCase() !== label) return;
      if ([...el.children].some(c => squash(c.textContent).toLowerCase() === label)) return;
      if (el.closest('#babayaga-stack, #babayaga-toast')) return;
      if (!isShown(el) || !rInView(el)) return;
      hits.push(el);
    });
    const top = hits.filter(rTop);
    return (top.length ? top : hits).pop() || null;
  }
  // The "Bet Successful" screen counts only while it is really on screen (a hidden left-over copy does not).
  const rSuccessOn = () => rFindAll(t => t.includes('bet success')).some(rInView);
  // The slip is on top when one of its rows is on screen and is the top layer.
  const rSlipOnTop = () => rVisibleRows().some(r => rInView(r.row) && rTop(r.row));

  function rTap(el) {
    const t = el.closest('button, a, [role="button"], label') || el;
    t.click();
  }
  // Taps once; if the expected result has not appeared in time, taps once more the other way.
  async function rTapUntil(find, done, ms) {
    const el = find();
    if (!el) return false;
    rTap(el);
    if (await waitFor(done, ms, 100)) return true;
    const el2 = find();
    if (!el2) return !!done();
    fireClick(el2.closest('button, a, [role="button"], label') || el2);
    return await waitFor(done, ms, 100);
  }

  // ---- the slip on screen ----
  // Waits for exactly n rows; if the slip is closed, taps the floating slip counter once to open it.
  async function rEnsureSlip(n, firstMs, secondMs) {
    if (await waitFor(() => rVisibleRows().length === n, firstMs || 5000, 100)) return true;
    if (rVisibleRows().length === 0) {
      const c = document.querySelector('.betslip-theme-icon__count, [data-op="betslip-multi-count"]');
      if (c) (c.closest('[class*="betslip"], button') || c).click();
    }
    return await waitFor(() => rVisibleRows().length === n, secondMs || 6000, 100);
  }

  // ---- the stake ----
  function rStakeInput() {
    const inputs = [...document.querySelectorAll('input')].filter(i =>
      isShown(i) && !i.closest('#babayaga-stack') && i.type !== 'checkbox' && i.type !== 'radio' && i.type !== 'hidden');
    return inputs.find(i => /min/i.test(i.placeholder || ''))
      || inputs.find(i => /NGN/.test((i.parentElement && i.parentElement.innerText) || ''))
      || null;
  }
  function rSetValue(inp, val) {
    const desc = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(inp), 'value');
    if (desc && desc.set) desc.set.call(inp, val); else inp.value = val;
    inp.dispatchEvent(new Event('input', { bubbles: true }));
    inp.dispatchEvent(new Event('change', { bubbles: true }));
  }
  // Remembers the stake that is in the box; types it back only if the box is empty.
  function rEnsureStake(st) {
    const inp = rStakeInput();
    if (!inp) return;
    const raw = String(inp.value || '').trim();
    const v = parseFloat(raw.replace(/,/g, ''));
    if (v > 0) {
      if (String(st.stake || '') !== raw) { st.stake = raw; setRState(st); }
      return;
    }
    if (st.stake) rSetValue(inp, String(st.stake));
  }

  // ---- placing a bet ----
  // The Confirm box ("Confirm to Pay" + Cancel + Confirm). Returns its element, or null.
  function rDialog() {
    const title = rFind(rIs('confirm to pay'));
    if (!title) return null;
    let el = title;
    for (let i = 0; i < 8 && el.parentElement; i++) {
      el = el.parentElement;
      if (rFindAll(rIs('confirm'), el).length && rFindAll(rIs('cancel'), el).length) return el;
    }
    return title.parentElement;
  }

  async function rToggleFlexi(attempt) {
    const lab = rFind(rIs('flexi'));
    if (!lab) return false;
    const targets = [lab];
    let p = lab.parentElement;
    for (let i = 0; i < 3 && p; i++, p = p.parentElement) {
      p.querySelectorAll('input[type="checkbox"], [class*="check"], [class*="box"]').forEach(c => {
        if (isShown(c) && !targets.includes(c)) targets.push(c);
      });
      if (targets.length > 1) break;
    }
    rTap(targets[attempt % targets.length]);
    await sleep(600);
    return true;
  }

  // Place Bet (accepting changed odds) -> Confirm box -> check Flexi is as wanted -> Confirm -> "Bet Successful".
  // The Confirm box shows "Options to be Correct" only for a Flexi bet, so that line is how Flexi is verified.
  // Returns '' when the bet is placed, otherwise the reason it stopped.
  async function rPlaceBet(st, wantFlexi, tag) {
    for (let attempt = 0; attempt < 4; attempt++) {
      rEnsureStake(st);

      let dialog = null;
      for (let i = 0; i < 6 && !dialog; i++) {
        const acc = rFind(rIs('accept changes'));
        if (acc) { rTap(acc); await sleep(900); continue; }
        const pb = rFind(t => t.startsWith('place bet'));
        if (!pb) { await sleep(500); continue; }
        rTap(pb);
        await waitFor(() => rDialog() || rFind(rIs('accept changes')), 3500, 100);
        dialog = rDialog();
      }
      if (!dialog) {
        return /you need a balance of/i.test(document.body.innerText)
          ? `${tag}: balance too low for this bet.`
          : `${tag}: Place Bet did not open the Confirm box.`;
      }

      const isFlexi = /options to be correct/i.test(dialog.innerText || '');
      if (isFlexi !== wantFlexi) {
        const cancel = rFind(rIs('cancel'), dialog);
        if (cancel) rTap(cancel);
        await waitFor(() => !rDialog(), 3000, 100);
        if (!(await rToggleFlexi(attempt))) return `${tag}: Flexi box not found.`;
        continue;
      }

      const ok = rFind(rIs('confirm'), dialog);
      if (!ok) return `${tag}: Confirm button not found.`;
      rTap(ok);
      if (await waitFor(rSuccessOn, 60000, 150)) return '';
      return `${tag}: no "Bet Successful" after Confirm.`;
    }
    return `${tag}: could not set Flexi ${wantFlexi ? 'on' : 'off'}.`;
  }

  // On the "Bet Successful" screen: press Rebet or OK and wait for that screen to go.
  // Returns '' when the screen was left, otherwise the reason (button not found / found but the tap did nothing).
  async function rLeaveSuccess(which) {
    const label = which === 'rebet' ? 'Rebet' : 'OK';
    const find = () => rFind(rIs(which)) || rFindText(which);
    if (!(await waitFor(find, 8000, 150))) return `${label} button not found on the Bet Successful screen.`;
    const done = () => !rSuccessOn() || (which === 'rebet' && rSlipOnTop());
    const click = (el) => (el.closest('button, a, [role="button"]') || el);

    // 1) plain tap on the button
    let el = find();
    if (el) click(el).click();
    if (await waitFor(done, 4000, 100)) return '';

    // 2) full pointer sequence on the button
    el = find();
    if (el) fireClick(click(el));
    if (await waitFor(done, 3000, 100)) return '';

    // 3) the same on the parents, one at a time
    el = find();
    let p = el ? click(el) : null;
    for (let i = 0; i < 3 && p && p.parentElement && p.parentElement !== document.body; i++) {
      p = p.parentElement;
      fireClick(p);
      if (await waitFor(done, 2000, 100)) return '';
    }
    return `${label} was found but tapping it did not leave the Bet Successful screen.`;
  }

  // ---- booking code (first time only) ----
  function rReadCode() {
    const lab = rFind(rIs('booking code'));
    if (!lab) return '';
    let p = lab;
    for (let i = 0; i < 4 && p; i++, p = p.parentElement) {
      const hit = rFindAll((t, raw) => /^[A-Z0-9]{5,8}$/.test(raw) && /[A-Z]/.test(raw), p)[0];
      if (hit) return rOwn(hit);
    }
    return '';
  }

  async function rCloseBooking(st, n) {
    const open = () => !!rFind(rIs('booking code'));
    const tries = [
      () => { const m = [...document.querySelectorAll('[class*="mask"], [class*="overlay"], [class*="backdrop"]')].filter(e => isShown(e))[0]; if (m) m.click(); },
      () => { const c = [...document.querySelectorAll('[class*="close"]')].filter(e => isShown(e)).pop(); if (c) c.click(); },
      () => history.back()
    ];
    for (const go of tries) {
      if (!open()) break;
      go();
      await waitFor(() => !open(), 2000, 100);
    }
    if (open()) return `Code ${st.code} saved. Close the booking sheet yourself, then press R again.`;
    if (!(await rEnsureSlip(n || st.pool, 4000, 5000))) return `Code ${st.code} saved. Open the slip, then press R again.`;
    return '';
  }

  async function rBookCode(st) {
    const bb = () => rFind(rIs('book bet'));
    if (!(await waitFor(bb, 3000, 150))) return 'Book Bet button not found.';
    if (!(await rTapUntil(bb, () => !!rReadCode(), 10000))) return 'Booking code not found on screen.';
    st.code = rReadCode();
    setRState(st);
    return await rCloseBooking(st);
  }

  // ---- Load Code (home Load Code icon -> Code Hub page -> Booking Code box -> paste -> Load) ----
  // The Load Code icon opens the Code Hub page. Only its Booking Code box and Load button are used there;
  // the Code Hub / My Pins / Recent Codes tabs and the recommended codes are never tapped.
  // Two Code Hub layouts exist: the box under "Please insert booking code" (placeholder "Booking Code"), and the
  // full page headed "Load a code or choose one from the feed." (placeholder "Insert a code to load to betslip").
  function rBookingInput() {
    const vis = [...document.querySelectorAll('input')].filter(i =>
      isShown(i) && !i.closest('#babayaga-stack') && !['checkbox', 'radio', 'hidden', 'button', 'submit', 'file'].includes(i.type));
    const hint = (i) => [i.placeholder, i.getAttribute('aria-label'), i.name, i.id].join(' ');
    const byHolder = vis.find(i => /booking\s*code|insert a code|code to load|load to betslip/i.test(hint(i)));
    if (byHolder) return byHolder;
    const head = rFind(t => t.startsWith('please insert booking code') || t.startsWith('load a code or choose'));
    let p = head;
    for (let i = 0; i < 7 && p; i++, p = p.parentElement) {
      const inp = [...p.querySelectorAll('input')].find(e => vis.includes(e));
      if (inp) return inp;
    }
    // on the Code Hub page the only text box is the code box
    if (rOnHub() && vis.length === 1) return vis[0];
    return null;
  }
  // True while a Code Hub page is on screen (looked at only, never tapped).
  const rOnHub = () => !!rFind(t => t === 'recent codes' || t === 'my pins' || t.startsWith('please insert booking code') || t.startsWith('load a code or choose'));

  async function rLoadCode(st) {
    if (!st.code) return 'no booking code saved.';
    let inp = rBookingInput();
    if (!inp) {
      if (!rOnHub()) {
        if (!(await waitFor(() => rFind(rIs('load code')) || rBookingInput(), 20000, 150))) return 'the Load Code icon is not on this page.';
        if (!rBookingInput()) rTap(rFind(rIs('load code')));
      }
      // The page may reload here. If it does, R starts again by itself (see rWatchResume) and carries on from this box.
      if (!(await waitFor(() => rBookingInput(), 60000, 200))) return 'the Booking Code box did not open.';
      inp = rBookingInput();
    }

    // paste the code (typed again if the box did not keep it)
    for (let a = 0; a < 3; a++) {
      inp.focus();
      rSetValue(inp, st.code);
      inp.dispatchEvent(new KeyboardEvent('keyup', { bubbles: true }));
      await sleep(500);
      if (String(inp.value || '').trim() === st.code) break;
      inp = rBookingInput() || inp;
    }
    if (String(inp.value || '').trim() !== st.code) return 'the Booking Code box did not take the code.';

    // Load is greyed out until there is a code in the box
    const loadBtn = () => rFind(rIs('load'));
    const loadOn = () => {
      const el = loadBtn();
      if (!el) return false;
      const b = el.closest('button, a, [role="button"]') || el;
      return !(b.disabled || b.getAttribute('aria-disabled') === 'true' || /disabled/i.test(String(b.className)));
    };
    if (!(await waitFor(loadBtn, 10000, 100))) return 'the Load button was not found.';
    await waitFor(loadOn, 4000, 100);
    await rTapUntil(loadBtn, () => !rBookingInput() || rVisibleRows().length === st.pool, 6000);
    if (await rEnsureSlip(st.pool, 12000, 5000)) return '';
    // still on the Code Hub page (it has no slip of its own): go back once to the page that holds the slip
    if (rOnHub() || rBookingInput()) {
      toast('R: code loaded — going back to the slip…');
      history.back();
      if (await rEnsureSlip(st.pool, 15000, 10000)) return '';
    }
    return `the saved code did not bring back the full slip (${st.pool}).`;
  }

  // ---- patience: network, reloads, slow pages ----
  // Results that end the run for good. Everything else is "wait and try the same step again".
  const R_HARD = /^R finished|^Stopped|balance too low|^Load the full slip|^R: nothing to run/i;
  let rBeatTimer = null;

  // Sleeps in short slices so that C can cut it short.
  async function rSleepStop(ms) {
    const end = Date.now() + ms;
    while (Date.now() < end && !rStop) await sleep(300);
  }
  // Waits while the browser is offline.
  async function rWaitOnline() {
    let told = false;
    while (navigator.onLine === false && !rStop) {
      if (!told) { toast('R: no connection — waiting for the network…'); told = true; }
      await sleep(1000);
    }
    if (told && !rStop) { toast('R: connection is back — continuing…'); await sleep(1500); }
  }

  function rGroupDone(st) { st.done++; st.step = 0; st.rebet = false; setRState(st); refreshButtons(); }

  // Wakes up on a "Bet Successful" screen (R restarted after a reload or a retry): finishes that screen first,
  // so a bet that is already placed is not placed again.
  // step 0 = nothing placed, 1 = full-game bet placed (rebet = Rebet not pressed yet), 2 = Flexi bet placed.
  async function rFinishScreen(st, kept) {
    if (rSuccessOn()) {
      const fullGame = st.step === 0 || (st.step === 1 && st.rebet);
      if (fullGame) {
        if (st.step === 0) { st.step = 1; st.rebet = true; setRState(st); }
        const eR = await rLeaveSuccess('rebet');
        if (eR) return eR;
        st.rebet = false; setRState(st);
        if (!(await rEnsureSlip(kept, 6000, 6000))) return `the Rebet slip does not hold ${kept} matches.`;
        return '';
      }
      st.step = 2; setRState(st);
      const eO = await rLeaveSuccess('ok');
      if (eO) return eO;
    }
    if (st.step === 2) rGroupDone(st);   // Flexi was placed, only the counter was left
    return '';
  }

  // ---- the whole session (one pass; safe to call again at any time — it carries on from the saved group / step) ----
  // =====================================================================================================
  // BABAYAGA: Book mode, Codes mode and the last "all matches" bet.
  // State fields used here:  st.mode  'bet' (default) | 'book' | 'codes';  st.run (id of the run, for the app);
  // bet mode: st.finalAll + st.fin (0 not placed, 1 placed / OK not pressed, 2 done) = the last bet with every match;
  // codes mode: st.items [{code, n, kind 'group'|'all', run, idx}], st.loading (code that is being / has been loaded).
  // =====================================================================================================

  // Removes every row from the slip. Returns how many rows are left (0 when it worked).
  async function rClearRows() {
    let guard = 0;
    while (rVisibleRows().length && guard++ < 150) {
      const hit = rVisibleRows()[0];
      if (!(await removeSlipRow(hit.row, hit.name))) break;
    }
    return rVisibleRows().length;
  }

  // Presses Book Bet on the slip that is on screen (it must hold n matches) and reads the code.
  // Always closes the sheet again. Returns { code, err } — a code can come back together with an err
  // (the code was read but the sheet would not close), so the caller keeps the code first.
  async function rBookOne(n) {
    const bb = () => rFind(rIs('book bet'));
    if (!(await waitFor(bb, 3000, 150))) return { code: '', err: 'Book Bet button not found.' };
    if (!(await rTapUntil(bb, () => !!rReadCode(), 10000))) return { code: '', err: 'Booking code not found on screen.' };
    const code = rReadCode();
    const err = await rCloseBooking({ code, pool: n }, n);
    return { code, err };
  }

  // Loads st.code onto the slip (clearing leftovers first, unless a Code Hub page is already open).
  async function rLoadFresh(st, n) {
    const atHub = !!rBookingInput() || rOnHub();
    const rows = rVisibleRows().length;
    if (!atHub && rows > 0) {
      const left = await rClearRows();
      if (left > 0) return `could not clear the slip (${left} left).`;
    }
    const saved = st.pool;
    st.pool = n;
    const e = await rLoadCode(st);
    st.pool = saved;
    return e;
  }

  // ---- the last bet: every match of the full slip, placed once, no Flexi ----
  async function rFinalAll(st) {
    const tag = 'All matches';
    await rWaitOnline();
    if (rSuccessOn()) {
      const e = await rLeaveSuccess('ok');
      if (e) return `${tag}: ${e}`;
      if (st.fin === 1) { st.fin = 2; setRState(st); return ''; }
    }
    if (st.fin === 1) { st.fin = 2; setRState(st); return ''; }   // placed earlier, only the OK was left
    const pool = st.pool;
    if (rVisibleRows().length !== pool) {
      if (!st.code) return `Load the full slip (${pool} matches) first.`;
      const e = await rLoadFresh(st, pool);
      if (e) return `${tag}: ${e}`;
    }
    toast(`${tag}: placing the bet…`);
    const e1 = await rPlaceBet(st, false, tag);
    if (e1) return e1;
    st.fin = 1; setRState(st);
    const e2 = await rLeaveSuccess('ok');
    if (e2) return `${tag}: ${e2}`;
    st.fin = 2; setRState(st);
    return '';
  }

  // Bet mode: all groups are done. Place the last bet (if the app asked for it), then finish.
  async function rEndPass(st) {
    if (st.finalAll && st.fin !== 2) {
      const e = await rFinalAll(st);
      if (e) return e;
    }
    return `R finished — ${st.done + (st.finalAll ? 1 : 0)} bets placed.`;
  }

  // ---- Book mode: the same removals as a bet run, but every bet is only booked; the codes go to the app ----
  async function rBookRun(st) {
    const pool = st.pool, kept = rKept(st), total = st.total;
    await rWaitOnline();
    if (!st.code) {
      // the full slip first: its code is also the code of the last all-matches bet
      if (rVisibleRows().length !== pool && !(await rEnsureSlip(pool, 2500, 4000))) return `Load the full slip (${pool} matches) first.`;
      toast('Booking the full slip…');
      const b = await rBookOne(pool);
      if (b.code) {
        st.code = b.code; setRState(st);
        post({ t: 'code', run: st.run, idx: -1, kind: 'all', n: pool, code: b.code });
      }
      if (b.err) return `R: ${b.err}`;
    }
    while (rLeft(st) > 0) {
      if (rStop) return `Stopped. ${rLeft(st)} left to book.`;
      await rWaitOnline();
      const tag = `Book ${st.done + 1}/${total}`;
      if (rVisibleRows().length !== pool) {
        const e = await rLoadFresh(st, pool);
        if (e) return `${tag}: ${e}`;
      }
      toast(`${tag}: removing the group…`);
      const r = await rRemoveGroup(st);
      if (r.failed) return `${tag}: could not remove "${r.failed}".`;
      if (r.removed === 0) return `${tag}: nothing removed — the full slip is not on screen.`;
      await sleep(300);
      const left = rVisibleRows().length;
      if (left !== kept) return `${tag}: ${left} matches left after removing, expected ${kept}.`;
      toast(`${tag}: booking…`);
      const b = await rBookOne(kept);
      if (b.code) {
        post({ t: 'code', run: st.run, idx: st.done, kind: 'group', n: kept, code: b.code });
        rGroupDone(st);
      }
      if (b.err) return `${tag}: ${b.err}`;
    }
    return `R finished — ${st.done + 1} codes booked.`;
  }

  // ---- Codes mode: place booked codes. One item = one saved code. ----
  async function rCodesRun(st) {
    const items = st.items || [];
    const itemDone = (i) => { const it = items[i]; post({ t: 'codeDone', run: it.run, idx: it.idx, code: it.code }); };
    while (st.done < items.length) {
      if (rStop) return `Stopped. ${items.length - st.done} code(s) left.`;
      await rWaitOnline();
      const i = st.done, it = items[i], n = it.n, tag = `Code ${i + 1}/${items.length}`;
      if (st.code !== it.code || st.pool !== n) {
        st.code = it.code; st.pool = n; st.step = 0; st.rebet = false; st.loading = ''; setRState(st);
      }

      // wake up on a "Bet Successful" screen: finish it first so nothing is placed twice
      if (rSuccessOn()) {
        if (it.kind === 'all') {
          const e = await rLeaveSuccess('ok');
          if (e) return `${tag}: ${e}`;
          if (st.step === 1) { itemDone(i); rGroupDone(st); continue; }
        } else if (st.step > 0) {
          const before = st.done;
          const e = await rFinishScreen(st, n);
          if (e) return `${tag}: ${e}`;
          if (st.done > before) { itemDone(before); continue; }
        } else {
          const e = await rLeaveSuccess('ok');     // a left-over screen from before: just leave it
          if (e) return `${tag}: ${e}`;
        }
      } else if (it.kind === 'all' ? st.step === 1 : st.step === 2) {
        itemDone(i); rGroupDone(st); continue;      // placed, and the screen is already gone
      }

      // the slip of this code must be on screen (a Rebet slip needs a moment to appear)
      if (st.step === 1 && rVisibleRows().length !== n) await rEnsureSlip(n, 12000, 8000);
      const rows = rVisibleRows().length;
      const hubOpen = !!rBookingInput() || rOnHub();
      if (!(rows === n && st.loading === it.code && !hubOpen)) {
        if (!(st.step === 1 && rows === n)) {
          toast(`${tag}: loading the code…`);
          st.loading = it.code; setRState(st);
          const e = await rLoadFresh(st, n);
          if (e) return `${tag}: ${e}`;
        }
      }

      if (it.kind === 'all') {
        toast(`${tag}: placing the bet…`);
        const e = await rPlaceBet(st, false, tag);
        if (e) return e;
        st.step = 1; setRState(st);
        const eO = await rLeaveSuccess('ok');
        if (eO) return `${tag}: ${eO}`;
        itemDone(i); rGroupDone(st);
        continue;
      }

      if (st.step !== 1) {
        toast(`${tag}: placing the full-game bet…`);
        const e = await rPlaceBet(st, false, tag);
        if (e) return e;
        st.step = 1; st.rebet = true; setRState(st);
        toast(`${tag}: Rebet…`);
        const eR = await rLeaveSuccess('rebet');
        if (eR) return `${tag}: ${eR}`;
        st.rebet = false; setRState(st);
        if (!(await rEnsureSlip(n, 6000, 6000))) return `${tag}: the Rebet slip does not hold ${n} matches.`;
      }
      toast(`${tag}: placing the Flexi bet…`);
      const e2 = await rPlaceBet(st, true, tag);
      if (e2) return e2;
      st.step = 2; setRState(st);
      const eO = await rLeaveSuccess('ok');
      if (eO) return `${tag}: ${eO}`;
      itemDone(i); rGroupDone(st);
    }
    return `R finished — ${st.done} codes placed.`;
  }

  async function rAutoRunOnce() {
    const st = getRState();
    if (!st) return 'R: nothing to run — load the full slip (21, 32, 40 or 49) and press R.';
    if (st.mode === 'book') return await rBookRun(st);
    if (st.mode === 'codes') return await rCodesRun(st);
    if (rLeft(st) <= 0) return await rEndPass(st);
    const pool = st.pool;
    const kept = rKept(st);     // BABAYAGA: matches left on the slip after one bet's removals
    const total = st.total;
    if (st.single) return await rSingle(st);

    await rWaitOnline();
    const e0 = await rFinishScreen(st, kept);
    if (e0) return `R ${st.done + 1}/${total}: ${e0}`;
    if (rLeft(st) <= 0) return await rEndPass(st);

    // a slip on screen: the full one, or (resuming) the reduced one waiting for its Flexi bet.
    // If the Booking Code box is already open (Code Hub), go straight to it.
    let n0 = rVisibleRows().length;
    // Just after Rebet the page reloads and the reduced slip takes a moment to appear: give it time first.
    if (st.step === 1 && n0 !== kept) {
      toast(`R ${st.done + 1}/${total}: waiting for the Rebet slip…`);
      await rEnsureSlip(kept, 12000, 8000);
      n0 = rVisibleRows().length;
    }
    const resumeReduced = st.step === 1 && n0 === kept;
    if (!resumeReduced && n0 !== pool) {
      if (!st.code) {
        if (!(await rEnsureSlip(pool, 2500, 4000))) return `Load the full slip (${pool} matches) first.`;
      } else if (rBookingInput() || rOnHub() || !(await rEnsureSlip(pool, 2500, 4000))) {
        const e = await rLoadCode(st);
        if (e) return `R: ${e}`;
      }
    }

    if (!st.code) {
      toast('R: booking the slip…');
      const e = await rBookCode(st);
      if (e) return `R: ${e}`;
    }

    while (rLeft(st) > 0) {
      if (rStop) return `Stopped. ${rLeft(st)} group(s) left.`;
      await rWaitOnline();
      const tag = `R ${st.done + 1}/${total}`;
      const rows = rVisibleRows().length;
      const reducedReady = st.step === 1 && rows === kept;

      if (!reducedReady) {
        if (rows !== pool) {
          const e = await rLoadCode(st);
          if (e) return `${tag}: ${e}`;
        }
        toast(`${tag}: removing the group…`);
        const r = await rRemoveGroup(st);
        if (r.failed) return `${tag}: could not remove "${r.failed}".`;
        if (r.removed === 0) return `${tag}: nothing removed — the full slip is not on screen.`;
        await sleep(300);
        const left = rVisibleRows().length;
        if (left !== kept) return `${tag}: ${left} matches left after removing, expected ${kept}.`;

        if (st.step !== 1) {
          toast(`${tag}: placing the full-game bet…`);
          const e = await rPlaceBet(st, false, tag);
          if (e) return e;
          st.step = 1; st.rebet = true;
          setRState(st);
          toast(`${tag}: Rebet…`);
          const eR = await rLeaveSuccess('rebet');
          if (eR) return `${tag}: ${eR}`;
          st.rebet = false;
          setRState(st);
          if (!(await rEnsureSlip(kept, 6000, 6000))) return `${tag}: the Rebet slip does not hold ${kept} matches.`;
        }
      }

      toast(`${tag}: placing the Flexi bet…`);
      const e2 = await rPlaceBet(st, true, tag);
      if (e2) return e2;
      st.step = 2;
      setRState(st);
      const eO = await rLeaveSuccess('ok');
      if (eO) return `${tag}: ${eO}`;
      rGroupDone(st);

      if (rLeft(st) > 0) {
        toast(`${tag} done (${rLeft(st)} left). Loading the code…`);
        const e3 = await rLoadCode(st);
        if (e3) return `${tag} done, but ${e3}`;
      }
    }
    return await rEndPass(st);
  }

  // Runs passes until the session is finished, stopped with C, or hits a real dead end.
  // Any other problem (network, slow page, a button that is late) = wait a little and run the same step again.
  async function rAutoRun() {
    let delay = 3000, lastSig = '', fails = 0;
    for (;;) {
      let msg;
      try { msg = await rAutoRunOnce(); }
      catch (e) { console.error(e); msg = 'R: error — ' + (e && e.message || e) + '.'; }
      if (rStop) return `Stopped. ${rRemaining(getRState())} group(s) left.`;
      if (R_HARD.test(msg)) return msg;
      const s = getRState();
      const sig = s ? `${s.done}:${s.step}` : '';
      if (sig !== lastSig) { delay = 3000; lastSig = sig; fails = 0; }
      // BABAYAGA: the same step keeps failing: tell the app once (it shows a phone notification), the run itself carries on
      if (++fails === 3) post({ t: 'rError', msg: String(msg) });
      toast(`${msg} Waiting ${Math.round(delay / 1000)}s, then trying again… (C stops R)`);
      await rSleepStop(delay);
      await rWaitOnline();
      delay = Math.min(delay + 2000, 12000);
    }
  }

  async function rRunSession(resumed) {
    if (running || rBusy) return;
    const st = getRState();
    if (!st || rRemaining(st) <= 0) { setRunInfo(false); return; }
    rBusy = true;
    rStop = false;
    setRunInfo(true);
    clearInterval(rBeatTimer);
    rBeatTimer = setInterval(() => { if (rBusy && !rStop) setRunInfo(true); }, 1000);   // heartbeat
    refreshButtons();
    toast(resumed ? 'R: page loaded — continuing the session…' : 'R: starting…');
    let msg = '';
    try { msg = await rAutoRun(); }
    catch (e) { console.error(e); msg = 'Error: ' + (e && e.message || e); }
    clearInterval(rBeatTimer);
    setRunInfo(false);
    rBusy = false;
    rStop = false;
    refreshButtons();
    toast(msg);
    setStatus(msg, 90000);
    post({ t: 'rDone', msg });
  }

  // Called on every page load. If R was in the middle of a session (the page was reloaded under it, e.g. by the
  // Load Code icon), it waits until the page is ready and the old run's heartbeat has gone quiet, then carries on.
  // Another tab that is still running R keeps beating, so it is never run twice.
  async function rWatchResume() {
    if (!rRunActive()) { if (rRunInfo()) setRunInfo(false); return; }
    toast('R: page loaded — carrying on… (C cancels)');
    // do not wait for every last image / ad on the page: some text on screen is enough (8 s at most)
    await waitFor(() => document.readyState === 'complete' || (document.body && document.body.innerText.length > 300), 8000, 200);
    await sleep(800);
    for (;;) {
      if (rBusy || running) return;
      const info = rRunInfo();
      if (!info || !info.on) return;                                  // C was pressed, or the run ended
      if (Date.now() - info.ts > R_RUN_MAX_AGE) { setRunInfo(false); return; }
      if (Date.now() - info.ts >= R_RUN_STALE) { rRunSession(true); return; }
      await sleep(500);
    }
  }
  // ---------- end of scraper code ----------

  // =========================== BABAYAGA glue (not from the scraper) ===========================
  recording = true;                 // the network hooks record from the start
  function refreshButtons() {}
  function noteNewData() {}
  function setStatus(msg) { if (msg) log(msg); }
  function toast(msg) { log(msg); }

  function log(m) { try { BYJ.log(String(m)); } catch (e) { /* no bridge */ } }
  function post(o) { try { BYJ.event(JSON.stringify(o)); } catch (e) { /* no bridge */ } }
  const clean = (s) => String(s == null ? '' : s).replace(/\s+/g, ' ').trim();

  // gap: ms the list gets to load after every scroll. loadWait: how long the app waits at the last loaded match for more
  // rows to come in (the same 60 s for the list after Back). The page is never reloaded and Today / Sort are never pressed
  // again while it waits.
  const W = { stop: false, running: false, pending: {}, seq: 0, cfg: null, handled: new Set(), picks: [], gap: 3000, loadWait: 60000 };

  // ---- balance, slip ----
  function readBalance() {
    const el = document.querySelector('[data-op="betslip-multi-balance"]') || document.querySelector('[data-op="me_balance"]');
    if (el) return clean(el.textContent).replace(/ /g, ' ');
    const cur = document.querySelector('header .currency');
    if (cur && cur.nextElementSibling) return clean(cur.textContent + ' ' + cur.nextElementSibling.textContent);
    return '';
  }
  function slipCount() { const n = getSlipCount(); return n === null ? 0 : n; }
  function slipNames() { return readSlipRows().map(r => r.name); }

  // ---- generic page helpers ----
  const listRows = () => [...document.querySelectorAll('div[data-key^="sr:match:"]')];
  const onMatchPage = () => !!document.querySelector('.m-event-title-team-horizontal .team-name');
  function listScroller() {
    const first = listRows()[0];
    let el = first ? first.parentElement : null;
    while (el && el !== document.body && el !== document.documentElement) {
      const st = getComputedStyle(el);
      if ((st.overflowY === 'auto' || st.overflowY === 'scroll') && el.scrollHeight > el.clientHeight + 20) return el;
      el = el.parentElement;
    }
    return document.scrollingElement || document.documentElement;
  }
  const scPos = (sc) => (sc === document.scrollingElement || sc === document.documentElement) ? window.scrollY : sc.scrollTop;
  function scTo(sc, y) { if (sc === document.scrollingElement || sc === document.documentElement) window.scrollTo(0, y); else sc.scrollTop = y; }
  function scDown(sc, k) {
    const h = (sc === document.scrollingElement || sc === document.documentElement) ? window.innerHeight : sc.clientHeight;
    const dy = Math.max(300, h * 0.8) * (k || 1);
    if (sc === document.scrollingElement || sc === document.documentElement) window.scrollBy(0, dy);
    else sc.scrollTop += dy;
    return dy;
  }
  function scUp(sc, dy) {
    if (sc === document.scrollingElement || sc === document.documentElement) window.scrollBy(0, -dy);
    else sc.scrollTop -= dy;
  }

  // ---- list rows: id, kick-off, teams ----
  function rowInfo(el) {
    const id = String(el.getAttribute('data-key') || '').replace('sr:match:', '');
    const tm = el.querySelector('.m-time');
    const hm = tm ? clean(tm.textContent).match(/(\d{1,2}):(\d{2})/) : null;
    if (!id || !hm) return null;
    let p = el.previousElementSibling, dtxt = '';
    while (p) {
      if (p.classList && p.classList.contains('m-date-row')) { const d = p.querySelector('.m-date'); dtxt = d ? clean(d.textContent) : ''; break; }
      p = p.previousElementSibling;
    }
    const dm = dtxt.match(/(\d{1,2})\/(\d{1,2})/);
    if (!dm) return null;
    const now = new Date();
    let d = new Date(now.getFullYear(), parseInt(dm[2], 10) - 1, parseInt(dm[1], 10), parseInt(hm[1], 10), parseInt(hm[2], 10), 0, 0);
    if (d.getTime() < now.getTime() - 180 * 86400000) d = new Date(d.getFullYear() + 1, d.getMonth(), d.getDate(), d.getHours(), d.getMinutes(), 0, 0);
    const teams = [...el.querySelectorAll('.m-info-cell .team')].map(t => clean(t.textContent));
    const lg = el.querySelector('.m-league-name');
    return { id, ts: d.getTime(), time: hm[1].padStart(2, '0') + ':' + hm[2], date: dm[1] + '/' + dm[2], home: teams[0] || '', away: teams[1] || '', league: lg ? clean(lg.textContent) : '' };
  }

  // ---- Sort = Time, Daily = All ----
  async function setSortTime() {
    const getBox = () => document.querySelector('.m-choose-sort');      // looked up again each time: the page may redraw it
    if (!getBox()) return 'no Sort control';
    const timeLi = () => { const b = getBox(); return b ? [...b.querySelectorAll('li')].find(li => (li.querySelector('[data-cms-key="time"]') || li).textContent.trim().toLowerCase() === 'time') : null; };
    const isTime = () => { const li = timeLi(); return !!li && li.classList.contains('checked'); };
    if (isTime()) return 'Sort already Time';
    for (let a = 0; a < 3 && !isTime(); a++) {
      const b = getBox();
      if (!b) break;
      simulateClick(b.querySelector('.m-title') || b);
      await waitFor(() => { const x = getBox(); const l = x && x.querySelector('.m-list'); return !!l && getComputedStyle(l).display !== 'none'; }, 2000, 100);
      const li = timeLi();
      if (li) simulateClick(li.querySelector('span') || li);
      await waitFor(isTime, 3000, 100);
    }
    await sleep(600);
    return isTime() ? 'Sort set to Time' : 'could not set Sort to Time';
  }
  // ---- Daily: one list per day (Today, Tomorrow, then the weekday names); Sort = Time is set after it, once ----
  const DAY3 = ['sun', 'mon', 'tue', 'wed', 'thu', 'fri', 'sat'];
  const dmKey = (s) => String(s || '').split('/').map(n => parseInt(n, 10)).join('/');
  // The days of the time frame, in order: [{off, label, re, date}]. The list of a day shows that day's matches only.
  function dayPlan(cfg) {
    const sod = (t) => { const d = new Date(t); return new Date(d.getFullYear(), d.getMonth(), d.getDate()); };
    const today = sod(Date.now()).getTime();
    const days = [];
    for (let d = sod(cfg.from); d.getTime() <= cfg.to && days.length < 7; d = new Date(d.getFullYear(), d.getMonth(), d.getDate() + 1)) {
      const off = Math.max(0, Math.round((d.getTime() - today) / 86400000));
      if (off > 6) break;                                    // the Daily list only offers the coming days
      const abbr = DAY3[d.getDay()];
      const label = off === 0 ? 'Today' : off === 1 ? 'Tomorrow' : abbr.charAt(0).toUpperCase() + abbr.slice(1);
      const re = off === 0 ? /^today/i : off === 1 ? /^tomorrow/i : new RegExp('^' + abbr, 'i');
      days.push({ off, label, re, date: dmKey(d.getDate() + '/' + (d.getMonth() + 1)) });
    }
    return days;
  }
  const optText = (t) => clean(t).replace(/\s*\(\d+\)\s*$/, '');
  // What the list shows for Daily right now. ok = it is this day's list; wrong = it is plainly another day's list.
  function dayView(day) {
    const db = document.querySelector('.m-choose-time');
    if (!db) return { ctl: false, ok: false, wrong: false, title: '' };
    const t = db.querySelector('.m-title');
    const title = optText(t ? t.textContent : '');
    const rows = listRows().map(rowInfo).filter(Boolean);
    const titleOk = day.re.test(title);
    const rowsOk = rows.length > 0 && rows.every(r => dmKey(r.date) === day.date);
    const known = /^(all|today|tomorrow|mon|tue|wed|thu|fri|sat|sun|weekend|custom)/i.test(title);
    const rowsOther = rows.length > 0 && rows.some(r => dmKey(r.date) !== day.date);
    return { ctl: true, title, ok: titleOk || rowsOk, wrong: !titleOk && !rowsOk && (known || rowsOther) };
  }
  async function setDay(day) {
    const getBox = () => document.querySelector('.m-choose-time');      // looked up again each time: the page may redraw it
    if (!getBox()) return 'no Daily control';
    if (dayView(day).ok) return 'Daily already ' + day.label;
    const toggle = () => { const b = getBox(); if (b) simulateClick(b.querySelector('.m-title') || b); };
    const isOpen = () => { const b = getBox(); const l = b && b.querySelector('.m-list'); return !!l && getComputedStyle(l).display !== 'none'; };
    toggle();
    await waitFor(isOpen, 2000, 100);
    const find = () => { const b = getBox(); return b ? [...b.querySelectorAll('.m-list *')].find(e => e.children.length === 0 && day.re.test(optText(e.textContent))) : null; };
    await waitFor(find, 2500, 100);                       // the options are drawn a moment after the list opens
    const leaf = find();
    if (!leaf) {
      const b = getBox();
      const opts = b ? [...b.querySelectorAll('.m-list li')].map(li => clean(li.textContent)).filter(Boolean).slice(0, 12).join(' | ') : '';
      if (isOpen()) toggle();
      return 'could not set Daily to ' + day.label + ' (not in the options: ' + (opts || 'none drawn') + ')';
    }
    const li = leaf.closest('li');
    const cnt = li ? clean(li.textContent).match(/\((\d+)\)\s*$/) : null;
    if (cnt && parseInt(cnt[1], 10) === 0) {
      if (isOpen()) toggle();
      return 'empty: ' + day.label + ' has no matches';
    }
    simulateClick(leaf);
    await waitFor(() => dayView(day).ok, 4000, 150);
    await sleep(500);
    const v = dayView(day);
    return v.ok ? 'Daily set to ' + day.label : 'Daily ' + day.label + ' pressed, the page shows "' + v.title + '"';
  }
  // What Sort shows, without touching it: null = no Sort control on the page.
  function sortIsTime() {
    const sb = document.querySelector('.m-choose-sort');
    if (!sb) return null;
    const li = [...sb.querySelectorAll('li')].find(x => (x.querySelector('[data-cms-key="time"]') || x).textContent.trim().toLowerCase() === 'time');
    return !!li && li.classList.contains('checked');
  }
  // One day's list: Daily first, then Sort = Time (once). 'ok' | 'empty' | 'fail'
  async function selectDay(day) {
    const r = await setDay(day);
    log(r);
    if (/^could not set/.test(r)) return 'fail';
    if (/^empty/.test(r)) return 'empty';
    log(await setSortTime());
    await waitFor(() => listRows().length > 0, 8000, 200);
    await sleep(400);
    return listRows().length > 0 ? 'ok' : 'empty';
  }
  // Before every search of the list: put Daily / Sort back only if the site has reset them (once, with a line in the log).
  async function ensureListState(day) {
    let fixed = false;
    const dv = dayView(day);
    if (dv.ctl && dv.wrong) { log('The site reset Daily: ' + await setDay(day)); fixed = true; }
    if (fixed || sortIsTime() === false) {
      log((fixed ? '' : 'The site reset Sort: ') + await setSortTime());
      fixed = true;
    }
    if (fixed) {
      W.fromTop = true;
      await waitFor(() => listRows().length > 0, 8000, 200);
      await sleep(400);
    }
    return fixed;
  }
  // The list page is there (rows, or at least the Daily control: an empty day has no rows).
  const listReady = () => waitFor(() => listRows().length > 0 || !!document.querySelector('.m-choose-time'), 25000, 250);

  // ---- finding the next match of the frame ----
  async function findNext(cfg) {
    for (let attempt = 0; ; attempt++) {
      const res = await scanList(cfg);
      if (res.end === 'end of the list') {
        if (res.rows > 0 && res.parsed === 0 && attempt < 2 && !W.stop) {      // rows there but nothing readable: still drawing
          log('The list is not readable yet: looking again');
          await sleep(3500);
          continue;
        }
        log('List: ' + res.rows + ' rows, ' + res.parsed + ' read' + (res.first ? ', first ' + res.first + ', last ' + res.last : ''));
      }
      return res;
    }
  }
  // After Back the list may still be where it was. Rows above the view that are done (opened before, or earlier than the
  // frame) need no looking at, so the search carries on from here; go up only while the first row in view is still open.
  async function placeList(sc, cfg) {
    for (let k = 0; k < 80 && !W.stop; k++) {
      if (scPos(sc) <= 0) return;
      let top = listRows().map(rowInfo).find(Boolean);
      if (!top) {
        // rows not drawn yet: give the page up to 60 s, then carry on from here (never jump to the top and start over)
        await waitFor(() => listRows().map(rowInfo).find(Boolean), W.loadWait, 500);
        top = listRows().map(rowInfo).find(Boolean);
        if (!top) return;
      }
      if (W.handled.has(top.id) || top.ts < cfg.from) return;
      scUp(sc, Math.max(300, (sc === document.scrollingElement || sc === document.documentElement ? window.innerHeight : sc.clientHeight) * 0.8));
      await sleep(W.gap);
    }
  }
  // What the loaded list looks like right now (rows + height): it changes when the page brings in more rows.
  const listSig = (sc) => listRows().length + ':' + ((sc === document.scrollingElement || sc === document.documentElement) ? document.documentElement.scrollHeight : sc.scrollHeight);
  // The scroll is at the end of what is loaded. Stay here and give the page up to W.loadWait ms to bring in more rows,
  // nudging the scroll every W.gap ms so the page's own loader fires. No reload, no Daily / Sort. true = more rows came.
  async function waitMoreRows(sc, sig0) {
    const t0 = Date.now();
    let nextNudge = t0 + W.gap, nextLog = t0 + 10000;
    while (Date.now() - t0 < W.loadWait && !W.stop) {
      await sleep(Math.min(500, W.gap));
      if (listSig(sc) !== sig0) { await sleep(300); return true; }
      const now = Date.now();
      if (now >= nextLog) { log('At the last loaded match: waiting for more to load (' + Math.round((now - t0) / 1000) + ' s)'); nextLog = now + 10000; }
      if (now >= nextNudge) {
        nextNudge = now + W.gap;
        const h = (sc === document.scrollingElement || sc === document.documentElement) ? window.innerHeight : sc.clientHeight;
        scUp(sc, Math.max(120, h * 0.25));       // a small bounce: up a little, then down to the end again
        await sleep(250);
        scDown(sc, 1);
        if (listSig(sc) !== sig0) { await sleep(300); return true; }
      }
    }
    return listSig(sc) !== sig0;
  }
  async function scanList(cfg) {
    const sc = listScroller();
    if (W.fromTop === false) await placeList(sc, cfg);       // after Back: stay where the list is and carry on downwards
    else { scTo(sc, 0); await sleep(W.gap); }
    W.fromTop = false;
    const base = Math.max(cfg.from, W.progressTs || 0);        // everything before this is done: no need to read it slowly
    let stagnant = 0, rows = 0, first = '', last = '';
    const seen = new Set();
    let fast = true, jumped = 0, lastTs = null;
    const hhmm = (t) => { const d = new Date(t); return String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0'); };
    for (let i = 0; i < 400 && !W.stop; i++) {
      rows = Math.max(rows, listRows().length);
      if (i % 5 === 4) log('Looking for matches from ' + hhmm(cfg.from) + ': now at ' + (last || 'the top') + ' (' + seen.size + ' rows read)');
      if (jumped) {        // after a big step: if the first row now in view is already inside the frame, rows may have been skipped
        const top = listRows().map(rowInfo).find(Boolean);
        const dy = jumped; jumped = 0;
        if (top && top.ts >= base) { fast = false; scUp(sc, dy); await sleep(W.gap); continue; }
      }
      lastTs = null;
      for (const el of listRows()) {
        let r = rowInfo(el);
        if (!r) {
          // the list only draws the rows near the screen: an empty row on screen is still being drawn
          const rc = el.getBoundingClientRect();
          if (rc.bottom > 0 && rc.top < window.innerHeight) { await sleep(350); r = rowInfo(el); }
        }
        if (r) { if (!first) first = r.date + ' ' + r.time; last = r.date + ' ' + r.time; seen.add(r.id); lastTs = r.ts; }
        if (!r || W.handled.has(r.id)) continue;
        if (r.ts < cfg.from) { W.handled.add(r.id); continue; }       // earlier than the frame
        if (r.ts > cfg.to) return { end: 'past the end of the time frame' };
        return { el, info: r };
      }
      const before = scPos(sc), sig0 = listSig(sc);
      // far before the frame: nothing to read there, take bigger steps (and step back if one overshoots)
      const big = fast && lastTs !== null && lastTs < base - 90 * 60000;
      const moved = scDown(sc, big ? 3 : 1);
      if (big) jumped = moved;
      await sleep(W.gap);                                   // 3 s for the page to load before the next scroll
      if (scPos(sc) === before && listSig(sc) === sig0) {
        // The end of what is loaded. The page needs time to bring in more rows: stay here and wait (up to 60 s),
        // never go back to Daily / Sort and never reload. Only if no row ever comes is this the end of the list.
        if (!(await waitMoreRows(sc, sig0))) return { end: W.stop ? 'stopped' : 'end of the list', rows, parsed: seen.size, first, last };
        stagnant = 0;
      } else stagnant = 0;
    }
    return { end: W.stop ? 'stopped' : 'scan limit', rows, parsed: seen.size, first, last };
  }

  async function openRow(el, info) {
    el.scrollIntoView({ block: 'center' });
    await sleep(300);
    const targets = [el.querySelector('.m-info-cell'), el.querySelector('.m-event-sport'), el];
    for (const t of targets) {
      if (!t) continue;
      t.click();
      if (await waitFor(() => onMatchPage(), 4500, 120)) return true;
      fireClick(t);
      if (await waitFor(() => onMatchPage(), 3500, 120)) return true;
    }
    return false;
  }

  // Back from a match. true = the list is there. 'noList' = Back worked but no row came in W.loadWait ms (nothing is reloaded).
  // The page is reloaded only when Back itself does not leave the match page (twice), the one case with no other way out.
  async function backToList(cfg) {
    if (!onMatchPage() && listRows().length) return true;
    for (let attempt = 0; attempt < 2 && !W.stop; attempt++) {
      if (onMatchPage()) history.back();
      if (await waitFor(() => !onMatchPage() && listRows().length > 0, 12000, 150)) { await sleep(500); return true; }
      if (!onMatchPage()) {          // back on the list page, the rows are only slow to come: wait for them
        log('Back on the list: waiting for the matches to load');
        if (await waitFor(() => listRows().length > 0, W.loadWait, 250)) { await sleep(500); return true; }
        return 'noList';
      }
    }
    if (W.stop) return false;
    log('Back did not leave the match page: reloading the list');
    location.href = cfg.listUrl;
    return false;      // the page reloads; the app starts the walk again from the list
  }

  // ---- collecting one match ----
  function currentMatchKey() { return location.href.split('?')[0]; }

  async function collectOdds() {
    resetDrop();
    const header = getHeader();
    const allTab = findOddsAllTab();
    if (allTab) { simulateClick(allTab); await sleep(900); }
    const container = findScrollContainer();
    scrollToTop(container);
    await sleep(300);
    let lastCount = 0, stagnant = 0;
    for (let i = 0; i < 60 && !W.stop; i++) {
      await dropClosed();
      const total = mergeIntoStore(header, scrapeMarkets(true));
      if (total === lastCount) { stagnant++; if (stagnant >= 4) break; } else { stagnant = 0; }
      lastCount = total;
      scrollStep(container);
      await sleep(550);
    }
    return header;
  }

  const statKeys = () => { const e = getStatsStore().find(x => x.matchKey === currentMatchKey()); return Object.keys((e && e.stats) || {}); };

  // Real football needs the league table (Table tab) and the last matches of both teams (H2H tabs).
  async function footballStats() {
    const notFound = new Set();
    const statsTab = findLeafByText('Stats');
    if (!statsTab) return;
    const seq = gismoSeq;
    simulateClick(statsTab);
    await waitStatsQuiet(true, seq);
    for (const label of ['H2H(New)', 'H2H', 'Table']) {
      if (W.stop) return;
      await openStatsTab(label, notFound);
    }
    // anything that did not arrive: leave the tab, open it again (two rounds)
    const tabsFor = { 'Table': ['Table'], 'Last matches': ['H2H', 'H2H(New)'] };
    for (let round = 0; round < 2 && !W.stop; round++) {
      const need = missingStatsData().filter(n => n !== 'H2H');
      if (!need.length) break;
      for (const label of new Set(need.flatMap(n => tabsFor[n]))) {
        if (W.stop) return;
        await openStatsTab('Lineups', notFound);
        await openStatsTab(label, notFound);
      }
    }
  }

  async function collectReal(sport) {
    setStore([]); setStatsStore([]);
    const header = await collectOdds();
    if (sport === 'basketball') await autoNavigateBasketballStats(); else await footballStats();
    const key = currentMatchKey();
    const oe = getStore().find(e => e.matchKey === key) || { matchKey: key, header, markets: [] };
    const se = getStatsStore().find(e => e.matchKey === key);
    const entry = { matchKey: key, header: oe.header || header, markets: oe.markets, stats: se ? se.stats : {} };
    return exportMatch(entry);
  }

  async function collectVirtual() {
    resetDrop();
    const h = vfHeader();
    const markets = await vfCollectMarkets();
    const extra = await vfCollectStatsAndLeague();
    const net = (extra.net || []).map(n => {
      if (n.truncated || !n.body) return { phase: n.phase, url: n.url, truncated: true };
      let data = null;
      try { data = JSON.parse(n.body); } catch (e) { data = null; }
      return { phase: n.phase, url: n.url, data };
    });
    return {
      gameId: h.gameId, league: h.league, homeTeam: h.home, awayTeam: h.away, date: h.date, time: h.time,
      markets, stats: extra.stats, leagueInfo: extra.leagueInfo, net
    };
  }

  // BABAYAGA: SWS. Only the odds of the match on screen are read: no stats tabs, no league, no simulation.
  async function collectOddsOnly(sport) {
    if (sport === 'vfootball') {
      resetDrop();
      const h = vfHeader();
      const markets = await vfCollectMarkets();
      return { gameId: h.gameId, league: h.league, homeTeam: h.home, awayTeam: h.away, date: h.date, time: h.time,
        markets, stats: {}, leagueInfo: null, net: [] };
    }
    setStore([]);
    const header = await collectOdds();
    const key = currentMatchKey();
    const oe = getStore().find(e => e.matchKey === key) || { matchKey: key, header, markets: [] };
    return exportMatch({ matchKey: key, header: oe.header || header, markets: oe.markets, stats: {} });
  }

  // ---- putting the pick on the slip ----
  // Every selection cell of one market block with the label and line the scraper exports for it
  // (the same reading as parseLadder / parseSimple above, but keeping the cell).
  function marketCells(block) {
    const out = [];
    const content = block.querySelector('.m-table.market-content');
    if (!content) return out;
    if (isLadder(content)) {
      const rows = content.querySelectorAll('.m-table-row');
      if (!rows.length) return out;
      const columnLabels = [];
      rows[0].querySelectorAll('.m-outcome-combo-title, .m-outcome-row-specifier-combo-title').forEach(c => {
        const t = squash(c.textContent);
        if (t) columnLabels.push(t);
      });
      for (let i = 1; i < rows.length; i++) {
        const lineEl = rows[i].querySelector('.m-specifier-colum-title em, .m-specifier-colum-title');
        if (!lineEl) continue;
        const line = lineEl.textContent.trim();
        rows[i].querySelectorAll('.m-table-cell.m-outcome').forEach((cell, idx) => {
          out.push({ label: columnLabels[idx] || visibleTextWithoutOdds(cell) || '', line, cell });
        });
      }
      return out;
    }
    const heads = headerTitles(content);
    content.querySelectorAll('.m-table-cell.m-outcome, .m-table-cell.m-outcome-combo').forEach(cell => {
      const label = visibleTextWithoutOdds(cell);
      if (!label) return;
      let side = null;
      if (LINE_RE.test(label) && heads.length) {
        const row = cell.closest('.m-table-row');
        if (row) {
          const outs = [...row.querySelectorAll('.m-table-cell.m-outcome, .m-table-cell.m-outcome-combo')];
          const pos = outs.indexOf(cell);
          if (pos >= 0 && outs.length === heads.length) side = heads[pos];
        }
      }
      out.push(side ? { label: side, line: label, cell } : { label, line: '', cell });
    });
    return out;
  }
  const NUM_RE = /^[+-]?\d+(\.\d+)?$/;
  function sameLine(a, b) {
    a = clean(a); b = clean(b);
    if (a === b) return true;
    return NUM_RE.test(a) && NUM_RE.test(b) && parseFloat(a) === parseFloat(b);
  }
  // The cell of one pick: market name, selection label, line (all as the match data shows them).
  function pickCell(sport, p) {
    const want = squash(p.market || '').toLowerCase();
    const side = clean(p.side).toLowerCase();
    const line = clean(p.line);
    let hdr = null;
    try { hdr = getHeader(); } catch (e) { hdr = null; }
    for (const block of document.querySelectorAll('.m-market')) {
      const titleEl = block.querySelector('.m-market-title .text');
      if (!titleEl) continue;
      // the page shows club names ("Eibar Over/Under"); the match data calls them "Home Team" / "Away Team"
      const rawTitle = squash(titleEl.innerText);
      const normTitle = hdr ? squash(normalizeMarketName(rawTitle, hdr)) : rawTitle;
      if (rawTitle.toLowerCase() !== want && normTitle.toLowerCase() !== want) continue;
      for (const e of marketCells(block)) {
        if (clean(e.label).toLowerCase() !== side) continue;
        if (!sameLine(e.line, line)) continue;
        return e.cell;
      }
    }
    return null;
  }
  // After the Stats tabs the page shows statistics, not odds: go back to Markets > All before looking for the cell.
  // true when the match page shows its Markets tab (the nav item is marked active); unknown layout counts as yes
  function onMarketsTab() {
    const mk = findLeafByText('Markets');
    const li = mk && mk.closest('.m-nav-item');
    return !li || li.classList.contains('active');
  }
  async function backToMarkets() {
    const have = () => !!document.querySelector('.m-market');
    let allTab = findOddsAllTab();
    if (!onMarketsTab() || !allTab || !have()) {
      const mk = findLeafByText('Markets');
      if (mk) {
        simulateClick(mk);
        await waitFor(() => onMarketsTab() && have(), 6000, 150);
        await sleep(500);
        allTab = findOddsAllTab();
      }
    }
    if (allTab) { simulateClick(allTab); await sleep(900); }
    resetDrop();
  }
  async function findPickCell(sport, p) {
    if (!onMarketsTab() || !findOddsAllTab() || !document.querySelector('.m-market')) await backToMarkets();
    let cell = pickCell(sport, p);
    if (cell) return cell;
    const container = findScrollContainer();
    scrollToTop(container);
    await sleep(300);
    for (let i = 0; i < 40 && !cell; i++) {
      await dropClosed();
      cell = pickCell(sport, p);
      if (cell) break;
      scrollStep(container);
      await sleep(500);
    }
    return cell;
  }
  async function addPick(sport, p) {
    const cell = await findPickCell(sport, p);
    if (!cell) return { status: 'missing' };
    cell.scrollIntoView({ block: 'center' });
    await sleep(200);
    const oddsEl = cell.querySelector('.m-odds-value');
    const odds = oddsEl ? parseFloat(oddsEl.textContent.trim()) : NaN;
    if (cell.querySelector('.m-icon-lock') || cell.classList.contains('m-outcome--disabled') || isNaN(odds)) return { status: 'locked' };
    if (Math.abs(odds - p.odds) > 0.02) return { status: 'odds moved', odds };
    const before = getSlipCount();
    cell.click();
    if (before !== null) {
      let ok = await waitFor(() => getSlipCount() !== before, 1500, 80);
      if (!ok) { fireClick(cell); ok = await waitFor(() => getSlipCount() !== before, 1500, 80); }
      const after = getSlipCount();
      if (after === before + 1) return { status: 'added', odds };
      if (after === before - 1) {          // it was already on the slip and the tap took it off: put it back
        cell.click();
        await waitFor(() => getSlipCount() === before, 1500, 80);
        return { status: getSlipCount() === before ? 'added' : 'failed', odds };
      }
      return { status: 'failed', odds };
    }
    return { status: 'failed', odds };
  }

  // ---- the walk ----
  function askPick(id, match) {
    return new Promise(resolve => {
      W.pending[id] = resolve;
      try { BYJ.match(id, JSON.stringify(match)); } catch (e) { delete W.pending[id]; resolve({ ok: false, reason: 'no bridge: ' + e }); return; }
      setTimeout(() => { if (W.pending[id]) { delete W.pending[id]; resolve({ ok: false, reason: 'simulator did not answer in time' }); } }, 240000);
    });
  }

  // True when the last walk stopped at an arrangement total and the page is still where it left off:
  // a match page or the list, with the slip closed.
  function canResume(sport) {
    return !!(W.resume && W.resume.sport === sport && !W.running && rVisibleRows().length === 0
      && (onMatchPage() || listRows().length > 0));
  }

  async function walk(cfg) {
    if (W.running) { log('A walk is already running'); return; }
    W.running = true; W.stop = false; W.cfg = cfg;
    if (cfg.handled) cfg.handled.forEach(id => W.handled.add(String(id)));   // the app remembers them across page reloads
    let end = '', navFail = 0, saved = 0, skipped = 0;
    if (cfg.progressTs) W.progressTs = Math.max(W.progressTs || 0, cfg.progressTs);
    // Continue after a total stop: the page is still where the walk left it, so go on from the last match
    // (Back to the list, no Daily / Sort again, no scan from the top). Anything else takes the full start below.
    const inPlace = !!(cfg.resume && canResume(cfg.sport));
    W.resume = null;
    try {
      const days = dayPlan(cfg);
      if (!days.length) { end = 'the time frame is outside the days the site offers'; throw 'x'; }
      let di = Math.min(Math.max(cfg.startDay || 0, 0), days.length - 1);
      // Opens the list of day i (Daily, then Sort = Time); an empty day is passed over. Null = the walk is over.
      const gotoDay = async (i) => {
        for (; i < days.length && !W.stop; i++) {
          const r = await selectDay(days[i]);
          if (r === 'ok') { di = i; W.fromTop = true; return true; }
          if (r === 'fail') { end = 'could not set Daily to ' + days[i].label; return null; }
          log('No matches on ' + days[i].label);
        }
        if (!end) end = W.stop ? 'stopped' : 'end of the list';
        return null;
      };
      if (onMatchPage() && (await backToList(cfg)) === 'noList') { end = 'the match list did not load'; throw 'x'; }
      if (!(await listReady())) { end = 'the match list did not load'; throw 'x'; }
      if (inPlace) { W.fromTop = false; log('Continuing from the last match'); }
      else if (!(await gotoDay(di))) throw 'x';
      for (let guard = 0; guard < 500 && !W.stop; guard++) {
        await ensureListState(days[di]);
        const t = await findNext(cfg);
        if (t.end) {
          if (t.end === 'end of the list' && di + 1 < days.length) {      // this day is done: the next day of the frame, same steps
            log('Next day: ' + days[di + 1].label);
            if (!(await gotoDay(di + 1))) throw 'x';
            continue;
          }
          end = t.end; break;
        }
        const info = t.info;
        log(`Match ${info.date} ${info.time}  ${info.home} v ${info.away}`);
        W.handled.add(info.id);
        W.progressTs = Math.max(W.progressTs || 0, info.ts);
        post({ t: 'handled', id: info.id, ts: info.ts, day: di });
        if (!(await openRow(t.el, info))) {
          if (++navFail >= 4) { end = 'could not open matches from the list'; break; }
          if ((await backToList(cfg)) === 'noList') { end = 'the match list did not load'; break; }
          continue;
        }
        navFail = 0;
        let match = null;
        if (!cfg.dry) {
          await waitFor(() => document.querySelector('.m-market') || document.querySelector('.m-event-market-default'), 12000, 150);
          await sleep(300);
          try { match = cfg.oddsOnly ? await collectOddsOnly(cfg.sport) : (cfg.sport === 'vfootball' ? await collectVirtual() : await collectReal(cfg.sport)); }
          catch (e) { log('Could not read the match: ' + (e && e.message || e)); }
        }
        if (match) {
          const pid = 'm' + (++W.seq);
          log(cfg.oddsOnly ? 'Choosing at random from the range…' : 'Simulating…');
          const p = await askPick(pid, match);
          if (p && p.ok) {
            log(`Pick: ${p.market} ${p.side} ${p.line} @${p.odds}${cfg.oddsOnly ? '' : '  ' + Math.round(p.pct) + '%'}`);
            const r = await addPick(cfg.sport, p);
            if (r.status === 'added') { saved++; post({ t: 'added', home: p.home || info.home, away: p.away || info.away, odds: p.odds, side: p.side, line: p.line, market: p.market, group: p.group == null ? -1 : p.group, pct: p.pct, count: slipCount() }); log(`Added ${p.market} ${p.side} ${p.line} @${p.odds}  (${slipCount()} on the slip)`); }
            else { skipped++; log(`Not added (${r.status}): ${p.market} ${p.side} ${p.line} @${p.odds}`); }
          } else { skipped++; log('Skipped: ' + ((p && p.reason) || 'no pick')); }
        }
        if (W.stop) break;
        // the slip reached one of the arrangement totals: stop here (Continue goes on)
        if (cfg.pauseAt && cfg.pauseAt.indexOf(slipCount()) >= 0 && saved > 0) { end = 'total ' + slipCount(); W.resume = { sport: cfg.sport }; break; }
        if ((await backToList(cfg)) === 'noList') { end = 'the match list did not load'; break; }
        await waitFor(() => listRows().length > 0, 8000, 200);
      }
    } catch (e) { if (e !== 'x') { end = 'error: ' + (e && e.message || e); console.error(e); } }
    W.running = false;
    post({ t: 'walkDone', end: end || (W.stop ? 'stopped' : 'finished'), count: slipCount(), added: saved, skipped });
  }

  // ---- the Default Stake ----
  async function setDefaultStake(amount) {
    const digits = String(amount).replace(/[^0-9]/g, '');
    if (!digits) { post({ t: 'stakeDone', ok: false, msg: 'no amount' }); return; }
    try {
      if (!document.querySelector('[data-op="input_default_stake"]')) {
        if (!(await waitFor(() => document.querySelector('[data-op="me_setting_myStakes"]'), 15000, 200))) throw 'Settings page not open';
        simulateClick(document.querySelector('[data-op="me_setting_myStakes"]'));
        if (!(await waitFor(() => document.querySelector('[data-op="input_default_stake"]'), 10000, 200))) throw 'My Stakes did not open';
      }
      const tab = document.querySelector('[data-op="default_stake"]');
      if (tab && !tab.classList.contains('active')) { simulateClick(tab); await sleep(500); }
      const box = document.querySelector('[data-op="input_default_stake"]');
      simulateClick(box.closest('.m-input-keyboard-wrapper') || box);
      await waitFor(() => { const k = document.querySelector('.m-keyboard'); return !!k && getComputedStyle(k).display !== 'none'; }, 3000, 100);
      const key = (k) => document.querySelector('.m-keyboard-key[data-key="' + k + '"]');
      for (let i = 0; i < 12; i++) { const d = key('delete'); if (d) { fireClick(d); await sleep(60); } }
      for (const ch of digits) { const k = key(ch); if (!k) throw 'key ' + ch + ' missing'; fireClick(k); await sleep(90); }
      const shown = clean(box.textContent).replace(/[^0-9]/g, '');
      if (shown !== String(parseInt(digits, 10))) throw 'the box shows ' + shown + ' not ' + digits;
      const ap = document.querySelector('[data-op="my_stakes_default_apply"]');
      if (!ap) throw 'Apply not found';
      simulateClick(ap);
      await sleep(1500);
      post({ t: 'stakeDone', ok: true, msg: 'Default Stake ' + digits });
    } catch (e) { post({ t: 'stakeDone', ok: false, msg: String(e && e.message || e) }); }
  }

  // ---- the slip: open it, read the names, clear it ----
  async function openSlip() {
    if (rVisibleRows().length > 0) return true;
    const c = document.querySelector('.betslip-theme-icon__count, [data-op="betslip-multi-count"]');
    if (c) (c.closest('[class*="betslip"], button') || c).click();
    const ok = await waitFor(() => rVisibleRows().length > 0, 7000, 100);
    if (ok) await sleep(700);
    return ok;
  }
  async function readSlip() {
    try {
      await openSlip();
      post({ t: 'slipNames', names: rVisibleRows().map(r => r.name) });
    } catch (e) { post({ t: 'slipNames', names: [], err: String(e && e.message || e) }); }
  }
  async function clearSlip() {
    W.resume = null;
    try {
      await openSlip();
      let guard = 0;
      while (rVisibleRows().length && guard++ < 150) {
        const hit = rVisibleRows()[0];
        if (!(await removeSlipRow(hit.row, hit.name))) break;
      }
    } catch (e) { log('Clear slip: ' + (e && e.message || e)); }
    post({ t: 'slipCleared', count: slipCount() });
  }

  // ---- R: place the bets of an arrangement ----
  function rStart(state) {
    W.resume = null;
    setRState(state);
    rStop = false;
    rRunSession(false);   // posts rDone itself when the session ends
  }

  window.BY = {
    v: '1.0.0',
    walk, stop() { W.stop = true; },
    pickResult(id, p) { const r = W.pending[id]; if (r) { delete W.pending[id]; r(p); } },
    balance: readBalance, slipCount, slipNames, slipCountRaw() { const n = getSlipCount(); return n === null ? -1 : n; },
    setDefaultStake, clearSlip, readSlip, running() { return W.running; }, canResume(sport) { return canResume(sport); },
    rStart, rStop() { rStop = true; }, rLeft() { return rRemaining(getRState()); },
    reset() { W.handled = new Set(); },
    // for tests
    _rGroupNames: rGroupNames, _rKept: rKept,
    _rowInfo: rowInfo, _listRows: listRows, _setSortTime: setSortTime, _pickCell: pickCell, _marketCells: marketCells, _findPickCell: findPickCell, _findNext: findNext, _W: W, _dayPlan: dayPlan, _dayView: dayView, _setDay: setDay, _selectDay: selectDay, _ensureListState: ensureListState, _walk: walk,
    _scrape: () => scrapeMarkets(true), _header: getHeader, _export: () => exportMatch({ matchKey: currentMatchKey(), header: getHeader(), markets: scrapeMarkets(true), stats: {} })
  };

  // R was in the middle of a session when this page loaded (Load Code opens a new page): carry on by itself.
  rWatchResume();
})();
