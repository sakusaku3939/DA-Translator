// Checks that DeepL accepts every language offered in its selectors when the
// app's start URL format (translator#source/target/text) is used.
//   node check-languages.mjs list <out.json>
//   node check-languages.mjs check <shard> <shardCount> <in.json>
import { spawn } from 'node:child_process';
import fs from 'node:fs';

const [mode, ...args] = process.argv.slice(2);
const shard = mode === 'check' ? Number(args[0]) : 0;
const port = 9360 + shard;
const UA = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const chrome = spawn(process.env.CHROME || 'google-chrome', [
  '--headless=new', '--no-sandbox', '--disable-dev-shm-usage', '--disable-gpu',
  `--remote-debugging-port=${port}`, `--user-data-dir=/tmp/language-check-profile-${shard}`,
  `--user-agent=${UA}`, '--lang=de-DE', '--window-size=412,915', 'about:blank',
], { stdio: 'ignore' });

let targets;
for (let i = 0; i < 60 && !targets; i++) {
  try { targets = await (await fetch(`http://127.0.0.1:${port}/json`)).json(); } catch { await sleep(500); }
}
const ws = new WebSocket(targets.find((t) => t.type === 'page').webSocketDebuggerUrl);
await new Promise((r) => (ws.onopen = r));
let id = 0;
const pending = new Map();
ws.onmessage = (m) => {
  const d = JSON.parse(m.data);
  if (d.id && pending.has(d.id)) { pending.get(d.id)(d.result); pending.delete(d.id); }
};
// A command that gets no answer resolves to undefined so one stuck page cannot hang the job.
const send = (method, params = {}) => new Promise((r) => {
  const i = ++id;
  const timer = setTimeout(() => { pending.delete(i); r(undefined); }, 20000);
  pending.set(i, (v) => { clearTimeout(timer); r(v); });
  ws.send(JSON.stringify({ id: i, method, params }));
});
const ev = async (expression) => (await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true }))?.result?.value;
const open = async (url) => { await send('Page.navigate', { url: 'about:blank' }); await send('Page.navigate', { url }); };
await send('Page.enable');

const selected = (side) => `document.querySelector('[data-testid="translator-${side}-lang"]')?.getAttribute('dl-selected-lang')`;

async function listOptions(side) {
  await open('https://www.deepl.com/de/translator#en/de/');
  await sleep(9000);
  await ev(`document.querySelector('[data-testid="translator-${side}-lang-btn"]')?.click()`);
  await sleep(1500);
  const ids = await ev(`[...document.querySelectorAll('[data-testid^="translator-lang-option-"]')].map(e => e.dataset.testid.replace('translator-lang-option-', '')).join(' ')`);
  return ids.split(' ').filter((c) => c && c !== 'auto' && !c.endsWith('-pin'));
}

let exitCode = 0;
if (mode === 'list') {
  const target = await listOptions('target');
  const source = await listOptions('source');
  if (!target.length || !source.length) { console.error('No language options found'); exitCode = 1; }
  fs.writeFileSync(args[0], JSON.stringify({ target, source }));
  console.log(`target=${target.length} source=${source.length}`);
} else {
  const { target, source } = JSON.parse(fs.readFileSync(args[2]));
  const count = Number(args[1]);
  const cases = [
    ...target.map((c) => ({ hash: `en/${c}/`, expectTarget: c })),
    ...source.map((c) => ({ hash: `${c}/en-US/`, expectSource: c })),
  ].filter((_, i) => i % count === shard);
  const text = 'Hello world';
  const attempt = async (c) => {
    await open(`https://www.deepl.com/de/translator#${c.hash}${encodeURIComponent(text)}`);
    let state = '';
    for (let i = 0; i < 24; i++) {
      await sleep(500);
      const src = await ev(selected('source'));
      const tgt = await ev(selected('target'));
      const input = await ev(`(document.querySelector('[data-testid="translator-source-input"]')?.innerText || '').trim()`);
      state = `source=${src} target=${tgt} text=${JSON.stringify(input)}`;
      if (input === text && (!c.expectTarget || tgt === c.expectTarget) && (!c.expectSource || src === c.expectSource)) return { ok: true };
    }
    return { ok: false, state };
  };
  for (const c of cases) {
    // One retry: a slow or stuck page load is not a language DeepL rejects.
    const result = (await attempt(c)).ok ? { ok: true } : await attempt(c);
    if (!result.ok) { exitCode = 1; console.log(`FAIL #${c.hash} ${result.state}`); }
  }
  console.log(`shard ${shard}: checked ${cases.length}, ${exitCode ? 'FAILED' : 'ok'}`);
}
chrome.kill();
process.exit(exitCode);
