// The terminal page in Chromium with a real shell behind it. Run: node tests/terminal.mjs [folder for the picture]
import { createRequire } from 'module';
import { spawn } from 'child_process';
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';
const require = createRequire(import.meta.url);
let playwright;
try { playwright = require('playwright'); } catch (e) { playwright = require(path.join(process.execPath, '..', '..', 'lib', 'node_modules', 'playwright')); }
const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '../app/src/main/assets/term'), pics = process.argv[2];
let failed = 0; const check = (ok, what) => { console.log((ok ? 'ok   ' : 'FAIL ') + what); if (!ok) failed++; };
const browser = await playwright.chromium.launch();
const page = await browser.newPage({ viewport: { width: 393, height: 560 }, isMobile: true, hasTouch: true, deviceScaleFactor: 2.75 });
const errors = []; page.on('pageerror', e => errors.push(String(e))); page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
await page.route('**/*', r => { const f = path.join(root, new URL(r.request().url()).pathname); r.fulfill(fs.existsSync(f) ? { status: 200, contentType: { html: 'text/html', js: 'text/javascript', css: 'text/css' }[f.split('.').pop()], body: fs.readFileSync(f) } : { status: 404, body: '' }); });
let sh = null, got = '', size = null, mods = null;
const write = b => page.evaluate(s => T.write(s), b.toString('base64')).catch(() => { });
await page.exposeFunction('__host', t => {
  const m = JSON.parse(t);
  if (m.op === 'in') { got += Buffer.from(m.d, 'base64').toString('latin1'); if (sh) sh.stdin.write(Buffer.from(m.d, 'base64')); }
  if (m.op === 'size') size = m; if (m.op === 'mods') mods = m;
});
await page.addInitScript(() => { window.host = { postMessage: t => window.__host(t) }; });
await page.goto('https://terminal.addon.example/index.html'); await page.waitForTimeout(500);
check(size && size.cols > 35 && size.rows > 20, 'knows its size ' + JSON.stringify(size));
sh = spawn('python3', ['-c', 'import pty,os;os.environ["TERM"]="xterm-256color";os.environ["PS1"]="$ ";pty.spawn(["sh"])']);
sh.stdout.on('data', write); await page.waitForTimeout(500);
const text = async () => Buffer.from(await page.evaluate(() => T.all()), 'base64').toString();
await page.tap('#t'); await page.keyboard.type('echo $((40+2)) Αθήνα'); await page.keyboard.press('Enter'); await page.waitForTimeout(400);
check(/\n42 Αθήνα/.test(await text()), 'types and shows, Greek too');
got = ''; await page.evaluate(() => { T.key('up'); }); await page.waitForTimeout(200); check(got === '\x1b[A', 'arrow'); await page.evaluate(() => T.key('\x03'));
await page.waitForTimeout(100); got = ''; await page.evaluate(() => T.mod('ctrl')); check(mods.ctrl, 'Ctrl is held'); await page.keyboard.type('c'); await page.waitForTimeout(200); check(got === '\x03' && !mods.ctrl, 'Ctrl counts for one letter');
got = ''; await page.evaluate(() => { T.mod('ctrl'); T.key('right'); }); await page.waitForTimeout(100); check(got === '\x1b[1;5C', 'Ctrl with an arrow');
got = ''; await page.evaluate(() => T.replay(btoa('\x1b[c\x1b[6n'))); await page.waitForTimeout(200); check(got === '', 'old output is not answered again');
await page.keyboard.type('x'); await page.waitForTimeout(100); check(got === 'x', 'and typing works after it');
const before = size.cols; await page.evaluate(() => T.font(20)); await page.waitForTimeout(300); check(size.cols < before, 'larger text, fewer columns'); await page.evaluate(() => T.font(13));
sh.stdin.write('\x15for i in $(seq 1 100); do echo line $i; done\n'); await page.waitForTimeout(500);
await page.setViewportSize({ width: 393, height: 300 }); await page.waitForTimeout(300); check(size.rows < 20, 'shrinks for the keyboard'); await page.setViewportSize({ width: 393, height: 560 });
check(errors.length === 0, 'no errors ' + errors.join(' | '));
if (pics) {
  sh.kill(); await page.waitForTimeout(200); await page.evaluate(() => { document.activeElement.blur(); T.reset(); }); await page.waitForTimeout(100);
  const g = '\x1b[1;32mubuntu@my-server\x1b[0m:\x1b[1;34m~\x1b[0m$ ', b = (n, c, p) => ' ' + n + '\x1b[1m[\x1b[0m\x1b[32m' + '|'.repeat(c) + '\x1b[0m' + ' '.repeat(24 - c) + p.padStart(6) + '\x1b[1m]\x1b[0m\r\n';
  await write(Buffer.from(g + 'uptime\r\n 09:41:07 up 23 days, load: 0.42 0.31\r\n' + g + 'systemctl is-active nginx\r\nactive\r\n' + g + 'ls /srv\r\n\x1b[1;34mbackups\x1b[0m  \x1b[1;34mmy-app\x1b[0m  notes.txt\r\n' + g + 'df -h /data\r\nFilesystem  Size  Used Avail Use%\r\n/dev/sdb    100G   64G   36G  64%\r\n' + g + 'journalctl -u my-app -n 3\r\nmy-app[812]: ready on port 8080\r\nmy-app[812]: \x1b[33m2 old sessions closed\x1b[0m\r\nmy-app[812]: backup finished\r\n' + g));
  await page.waitForTimeout(300); await page.screenshot({ path: path.join(pics, 'terminal.png') });
}
await browser.close(); sh.kill(); console.log(failed ? failed + ' failed' : 'all checks passed'); process.exit(failed ? 1 : 0);
