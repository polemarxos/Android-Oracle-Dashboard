/* What an add-on page gets from Oracle Server Dashboard for Android. Runs before the scripts of the add-on. Guide: docs/ADDONS.md */
(() => {
  'use strict';
  const state = window.__dashInit; delete window.__dashInit;
  const port = window.dashHost; let n = 0;
  const wait = new Map(), listeners = [];
  const dec = s => new TextDecoder().decode(bytes(s));
  const bytes = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));
  const b64 = v => { const u = typeof v === 'string' ? new TextEncoder().encode(v) : new Uint8Array(v); let s = ''; for (let i = 0; i < u.length; i += 8192) s += String.fromCharCode.apply(null, u.subarray(i, i + 8192)); return btoa(s); };
  const call = (op, args, on) => new Promise((ok, no) => { const id = ++n; wait.set(id, { ok, no, on: on || {}, d: {} }); port.postMessage(JSON.stringify(Object.assign({ op, id }, args || {}))); });
  port.onmessage = e => {
    const m = JSON.parse(e.data);
    if (m.ev === 'state') { state.connected = m.connected; state.server = m.server; listeners.forEach(f => { try { f(state); } catch (x) { } }); return; }
    const w = wait.get(m.id); if (!w) return;
    if (m.ev === 'done') { wait.delete(m.id); w.ok(m.r); }
    else if (m.ev === 'fail') { wait.delete(m.id); w.no(new Error(m.error)); }
    else if (w.on[m.ev]) {
      /* a character can be cut in two between two pieces */
      if (m.ev === 'progress') w.on.progress(m.done, m.total);
      else { const d = w.d[m.ev] || (w.d[m.ev] = new TextDecoder()); const t = d.decode(bytes(m.d), { stream: true }); if (t) w.on[m.ev](t); }
    }
  };
  port.postMessage('{"op":"hello"}');
  window.dash = {
    state, bytes, b64, text: dec,
    onChange: f => listeners.push(f),
    quote: s => "'" + String(s).replace(/'/g, "'\\''") + "'",
    run: (cmd, o) => { o = o || {}; return call('run', { cmd, stdin: o.stdin == null ? null : b64(o.stdin), timeout: o.timeout || 120 }, { out: o.onOutput, err: o.onError }).then(r => ({ code: r.code, out: dec(r.out), err: dec(r.err), outB64: r.out })); },
    http: (method, url, o) => call('http', { method, url, headers: (o && o.headers) || {}, body: o && o.body != null ? String(o.body) : null }).then(r => ({ status: r.status, text: dec(r.body) })),
    tcp: (host, p, data, count) => call('tcp', { host, port: p, data: b64(data), count }).then(r => bytes(r.data)),
    openFile: () => call('open'),
    saveFile: (name, data) => call('save', { name, data: b64(data) }),
    download: (remote, name, progress) => call('download', { remote, name }, { progress }),
    upload: (remote, progress) => call('upload', { remote }, { progress }),
    set: (k, v) => { state.settings[k] = String(v); return call('set', { k: String(k), v: String(v) }); },
    setSecret: (k, v) => { if (v) state.secrets[k] = String(v); else delete state.secrets[k]; return call('secret', { k: String(k), v: v ? String(v) : null }); }
  };
})();
