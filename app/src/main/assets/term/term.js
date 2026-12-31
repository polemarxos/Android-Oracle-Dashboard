/* The terminal's screen. Bytes travel as base64 in both directions. */
(() => {
  'use strict';
  const post = (op, v) => window.host.postMessage(JSON.stringify(Object.assign({ op }, v || {})));
  const enc = new TextEncoder();
  const b64 = u => { let s = ''; for (let i = 0; i < u.length; i += 8192) s += String.fromCharCode.apply(null, u.subarray(i, i + 8192)); return btoa(s); };
  const bytes = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));
  const t = new Terminal({
    fontSize: 13, fontFamily: 'monospace', scrollback: 5000, cursorBlink: false, macOptionIsMeta: true, allowProposedApi: false,
    theme: { background: '#0d1524', foreground: '#e3e9f3', cursor: '#3fc1ff', cursorAccent: '#0d1524', selectionBackground: '#2f5b86',
      black: '#1c2840', red: '#ff8a80', green: '#3fd07f', yellow: '#ffc46b', blue: '#7ccbff', magenta: '#d7a6ff', cyan: '#6fe0e0', white: '#dce5f6',
      brightBlack: '#75839c', brightRed: '#ffb3ad', brightGreen: '#86e7ae', brightYellow: '#ffdc9f', brightBlue: '#b2e1ff', brightMagenta: '#e8ccff', brightCyan: '#a8f0f0', brightWhite: '#ffffff' }
  });
  const fit = new FitAddon.FitAddon();
  t.loadAddon(fit); t.open(document.getElementById('t'));
  let ctrl = false, alt = false;
  const mods = () => post('mods', { ctrl, alt });
  /* Ctrl and Alt of the key row count for the next character of the keyboard. */
  const withMods = d => {
    if (ctrl && d.length === 1) {
      const c = d.toUpperCase().charCodeAt(0);
      if (c >= 64 && c <= 95) d = String.fromCharCode(c & 31); else if (d === ' ') d = '\0'; else if (d === '?') d = '\x7f';
    }
    if (alt) d = '\x1b' + d;
    if (ctrl || alt) { ctrl = alt = false; mods(); }
    return d;
  };
  /* Old output shown again may hold questions that xterm would answer into the shell a second time. */
  let mute = false;
  t.onData(d => { if (!mute) post('in', { d: b64(enc.encode(withMods(d))) }); });
  t.onBinary(d => post('in', { d: btoa(d) }));
  let last = '';
  const size = () => { try { fit.fit(); } catch (e) { return; } const s = t.cols + 'x' + t.rows; if (s !== last) { last = s; post('size', { cols: t.cols, rows: t.rows }); } };
  new ResizeObserver(size).observe(document.body);
  const keys = { up: 'A', down: 'B', right: 'C', left: 'D', home: 'H', end: 'F' };
  /* Dragging with a finger scrolls; xterm itself only knows the wheel. */
  let y = null, rest = 0;
  const el = document.getElementById('t');
  el.addEventListener('touchstart', e => { y = e.touches.length === 1 ? e.touches[0].clientY : null; rest = 0; }, { passive: true });
  el.addEventListener('touchmove', e => {
    if (y === null) return;
    const h = el.clientHeight / t.rows; rest += y - e.touches[0].clientY; y = e.touches[0].clientY;
    const n = Math.trunc(rest / h); if (!n) return; rest -= n * h;
    if (t.buffer.active.type === 'alternate') { const k = (t.modes.applicationCursorKeysMode ? '\x1bO' : '\x1b[') + (n > 0 ? 'B' : 'A'); post('in', { d: b64(enc.encode(k.repeat(Math.abs(n)))) }); }
    else t.scrollLines(n);
  }, { passive: true });
  window.T = {
    write: s => t.write(bytes(s)),
    replay: s => { mute = true; t.write(bytes(s), () => { mute = false; }); },
    reset: () => { t.reset(); },
    paste: s => t.paste(new TextDecoder().decode(bytes(s))),
    font: n => { t.options.fontSize = n; size(); },
    mod: k => { if (k === 'ctrl') ctrl = !ctrl; else alt = !alt; mods(); },
    key: k => {
      const pre = (ctrl ? 5 : 1) + (alt ? 2 : 0);
      let d = keys[k] ? (pre > 1 ? '\x1b[1;' + pre + keys[k] : (t.modes.applicationCursorKeysMode ? '\x1bO' : '\x1b[') + keys[k]) : { esc: '\x1b', tab: '\t', pgup: '\x1b[5~', pgdn: '\x1b[6~' }[k];
      if (d === undefined) d = withMods(k); else if (ctrl || alt) { ctrl = alt = false; mods(); }
      t.scrollToBottom(); post('in', { d: b64(enc.encode(d)) });
    },
    all: () => { const b = t.buffer.active, o = []; for (let i = 0; i < b.length; i++) { const l = b.getLine(i); const s = l.translateToString(true); if (l.isWrapped && o.length) o[o.length - 1] += s; else o.push(s); } return b64(enc.encode(t.getSelection() || o.join('\n').trimEnd())); },
    focus: () => t.focus()
  };
  size(); post('ready');
})();
