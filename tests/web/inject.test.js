// node tests/web/inject.test.js  – prüft inject.js und phone.js in echtem Chromium
const { chromium } = require('playwright');
const http = require('http'), fs = require('fs'), path = require('path'), assert = require('assert');
const assets = path.join(__dirname, '../../app/src/main/assets');
const pages = {};
const html = (b) => `<!doctype html><body style="margin:0;height:3000px">${b}</body>`;
const synth = `<script>
async function make(el, secs){ // MediaSource-freies WAV: das Videoelement spielt Audio mit exakter Dauer
  const sr=8000,n=Math.floor(sr*secs),b=new ArrayBuffer(44+n),d=new DataView(b),w=(o,s)=>[...s].forEach((c,i)=>d.setUint8(o+i,c.charCodeAt(0)));
  w(0,'RIFF');d.setUint32(4,36+n,true);w(8,'WAVEfmt ');d.setUint32(16,16,true);d.setUint16(20,1,true);d.setUint16(22,1,true);
  d.setUint32(24,sr,true);d.setUint32(28,sr,true);d.setUint16(32,1,true);d.setUint16(34,8,true);w(36,'data');d.setUint32(40,n,true);
  new Uint8Array(b,44).fill(128);el.src=URL.createObjectURL(new Blob([b],{type:'audio/wav'}));}
</script>`;
pages['/iframe'] = html(`${synth}<div id=ad style="position:fixed;bottom:0;z-index:2147483647;width:100%;height:80px;background:red">AD</div>
<video id=side muted loop autoplay width=160 height=90></video><script>make(side,12)</script>
<div style="transform:translateX(40px);overflow:hidden;width:640px;height:360px;contain:paint"><iframe id=f allow=autoplay src="http://localhost:PORT/player" width=640 height=360 style="border:0"></iframe></div>`);
pages['/player'] = html(`${synth}<div style="transform:scale(1);position:relative"><video id=main width=640 height=360></video><div id=over style="position:absolute;inset:0;background:lime">x</div></div><script>make(main,600)</script>`);
pages['/preroll'] = html(`${synth}<video id=v width=640 height=360></video><script>make(v,20);window.content=()=>make(v,600)</script>`);
pages['/lazy'] = html(`${synth}<div id=p style="width:640px;height:360px"><button class="vjs-big-play-button" style="width:90px;height:90px">▶</button></div>
<script>document.querySelector('button').onclick=()=>{const v=document.createElement('video');v.width=640;v.height=360;p.replaceChildren(v);make(v,600).then(()=>v.play())}</script>`);
pages['/shadow'] = html(`${synth}<x-p></x-p><script>customElements.define('x-p',class extends HTMLElement{constructor(){super();const r=this.attachShadow({mode:'closed'});r.innerHTML='<div style="filter:blur(0px)"><video width=640 height=360></video></div>';make(r.querySelector('video'),300)}})</script>`);

pages['/yt'] = html(`${synth}<div id=movie_player><video id=v width=640 height=360></video></div><script>make(v,600);
movie_player.getAvailableQualityLevels=()=>['hd2160','hd1440','hd1080','hd720','large','medium','auto'];movie_player.setPlaybackQualityRange=(a)=>{window.q=a}</script>`);
pages['/menu'] = html(`${synth}<div><video id=v width=640 height=360></video><a href="/download">1080p</a><ul><li><span>1080p</span></li><li>720p HD</li><li>360p</li></ul></div><script>make(v,600);
document.querySelectorAll('li').forEach(l=>l.onclick=()=>{window.q=l.textContent;make(v,600)})</script>`);
pages['/master.m3u8'] = `#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",URI="a.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=640x360
360.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=2,RESOLUTION=1280x720
720.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=3,RESOLUTION=1920x1080
1080.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=4,RESOLUTION=3840x2160
2160.m3u8
`;
pages['/gate'] = html(`${synth}<div class="mgp_wrap" style="position:relative;width:640px;height:360px;margin-top:900px"><video id=v width=640 height=360></video><div class="mgp_big" style="position:absolute;inset:0">▶</div></div>
<div id=age style="position:fixed;inset:0;background:#000d;z-index:99"><button id=yes style="position:absolute;left:40%;top:45%;width:20%;height:10%">Ich bin 18</button></div>
<script>yes.onclick=()=>{window.confirmed=1;age.remove()};document.querySelector('.mgp_big').onpointerup=e=>{if(e.isTrusted||window.synthOk)make(v,600).then(()=>v.play())}</script>`);
pages['/ad'] = html(`${synth}<video id=ad width=640 height=360 autoplay></video><video id=v width=600 height=340></video><script>make(ad,30);v.onpointerup=v.onclick=()=>make(v,600)</script>`);
pages['/embed'] = html(`<div style="height:6000px">Text</div><iframe loading=lazy allow=autoplay src="http://localhost:PORT/tapme" width=640 height=360 style="border:0"></iframe>`);
pages['/tapme'] = html(`${synth}<div id=b style="width:640px;height:360px;background:#333">▶</div><script>b.onclick=e=>{if(!e.isTrusted)return;const v=document.createElement('video');v.width=640;v.height=360;b.replaceWith(v);make(v,600).then(()=>v.play())}</script>`);
pages['/previews'] = html(`${synth}<video id=v width=640 height=360></video><a href=/x><video id=p width=320 height=180></video></a><script>make(v,600);make(p,20)</script>`);
pages['/sources'] = html(`${synth}<video id=v width=640 height=360></video><script>
const f=async(title,secs)=>{const e={};await make(e,secs);const s=document.createElement('source');s.title=title;s.src=e.src;s.type='audio/wav';v.append(s);return e.src};
(async()=>{await f('720p',600);window.good=await f('1080p',600);await f('4K',600);const s=document.createElement('source');s.title='360p';s.src='/fehlt.wav';v.append(s);v.load()})()</script>`);
pages['/human'] = `<!doctype html><title>Nur einen Moment…</title><div class="mainPlayer" style="width:640px;height:360px">Prüfung</div><a id=ok href=/video>ok</a>`;
const srv = http.createServer((q, r) => { const p = pages[q.url.split('?')[0]]; r.writeHead(p ? 200 : 404, { 'content-type': 'text/html;charset=utf-8' }); r.end((p || '').replace(/PORT/g, srv.address().port)); });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function open(browser, url) {
  const ctx = await browser.newContext({ viewport: { width: 960, height: 540 }, screen: { width: 960, height: 540 } });
  const log = [], frames = {};
  await ctx.exposeBinding('__native', ({ frame }, s) => { const m = JSON.parse(s); frames[m.frame] = frame; log.push(m); });
  await ctx.addInitScript(`window.tvBridge={postMessage:s=>window.__native(s),onmessage:null};`);
  await ctx.addInitScript(fs.readFileSync(assets + '/inject.js', 'utf8'));
  const page = await ctx.newPage();
  await page.goto(url);
  const cmd = (id, c) => frames[id].evaluate((s) => window.tvBridge.onmessage({ data: s }), JSON.stringify(c));
  const find = async (pred, what) => { for (let i = 0; i < 60; i++) { for (const m of log.slice().reverse()) { const h = pred(m); if (h) return h; } await sleep(100); } throw new Error('nicht gefunden: ' + what); };
  const video = (min) => find((m) => m.type === 'videos' && m.videos.filter((v) => v.duration >= min).map((v) => ({ ...v, frame: m.frame }))[0], 'Video >= ' + min);
  const state = (pred) => find((m) => m.type === 'state' && pred(m) && m, 'state');
  return { ctx, page, log, frames, cmd, video, state };
}
const box = (f, sel) => f.evaluate((s) => { const r = document.querySelector(s).getBoundingClientRect(); return [r.x, r.y, r.width, r.height].map(Math.round); }, sel);

const tests = {
  async 'fremdes iframe füllt den Bildschirm, Rest ist still und unsichtbar'(b, base) {
    const t = await open(b, base + '/iframe');
    const v = await t.video(590);
    await t.cmd(v.frame, { cmd: 'select', id: v.id, position: 100, duration: 600 });
    for (const id in t.frames) if (id !== v.frame) await t.cmd(id, { cmd: 'quiet' });
    const s = await t.state((m) => !m.paused && m.position >= 100);
    assert(s.position < 110);
    await sleep(900);
    assert.deepEqual(await box(t.page, '#f'), [0, 0, 960, 540]);
    assert.deepEqual(await box(t.frames[v.frame], '#main'), [0, 0, 960, 540]);
    assert.equal(await t.page.evaluate(() => document.querySelector('#side').paused), true);
    const png = await t.page.screenshot();
    const hex = await t.page.evaluate(async (u) => { const i = new Image(); i.src = u; await i.decode(); const c = document.createElement('canvas'); c.width = 960; c.height = 540; const x = c.getContext('2d'); x.drawImage(i, 0, 0); return [[100, 520], [480, 270], [80, 45]].map(([a, d]) => [...x.getImageData(a, d, 1, 1).data].slice(0, 3)); }, 'data:image/png;base64,' + png.toString('base64'));
    hex.forEach((c) => assert.deepEqual(c, [0, 0, 0], 'Werbung oder Überlagerung sichtbar: ' + c));
    await t.cmd(v.frame, { cmd: 'release' });
    await sleep(900);
    assert.deepEqual((await box(t.page, '#f')).slice(2), [640, 360]);
    await t.ctx.close();
  },
  async 'Position erst nach der Werbung im selben Player'(b, base) {
    const t = await open(b, base + '/preroll');
    const v = await t.video(15);
    await t.cmd(v.frame, { cmd: 'select', id: v.id, position: 200, duration: 600 });
    assert((await t.state((m) => !m.paused)).position < 5);
    await t.page.evaluate(() => window.content().then(() => document.querySelector('video').play()));
    await t.state((m) => m.position >= 200 && m.duration > 590);
    await t.ctx.close();
  },
  async 'Startknopf lädt das Video nach'(b, base) {
    const t = await open(b, base + '/lazy');
    await sleep(500);
    await t.cmd(Object.keys(t.frames)[0], { cmd: 'clickPlay' });
    assert.equal((await t.video(590)).playing, true);
    await t.ctx.close();
  },
  async 'Video in geschlossenem Shadow DOM, Spulen und Pause'(b, base) {
    const t = await open(b, base + '/shadow');
    const v = await t.video(290);
    await t.cmd(v.frame, { cmd: 'select', id: v.id, position: 0, duration: 0 });
    await t.cmd(v.frame, { cmd: 'seek', to: 200 });
    await t.state((m) => m.position >= 200 && m.position < 215);
    await t.cmd(v.frame, { cmd: 'seek', by: 30 });
    await t.state((m) => m.position >= 230);
    await t.cmd(v.frame, { cmd: 'toggle' });
    await t.state((m) => m.paused && m.position >= 230);
    await t.ctx.close();
  },
  async 'YouTube bekommt 1080p auf einem 1080p-Bildschirm'(b, base) {
    const t = await open(b, base + '/yt');
    const v = await t.video(590);
    await t.cmd(v.frame, { cmd: 'select', id: v.id, position: 0, duration: 0 });
    await t.page.waitForFunction(() => window.q, null, { timeout: 8000 });
    assert.equal(await t.page.evaluate(() => window.q), 'hd1080');
    assert.deepEqual((await t.state((m) => m.levels.length)).levels, [2160, 1440, 1080, 720, 480, 360]);
    await t.cmd(v.frame, { cmd: 'quality', height: 2160 });
    await sleep(1600);
    assert.equal(await t.page.evaluate(() => window.q), 'hd2160', 'Wahl des Nutzers muss bleiben');
    await t.ctx.close();
  },
  async 'Qualitätsmenü: beste Stufe, kein Download-Link, Position bleibt'(b, base) {
    const t = await open(b, base + '/menu');
    const v = await t.video(590);
    await t.cmd(v.frame, { cmd: 'select', id: v.id, position: 100, duration: 600 });
    await t.page.waitForFunction(() => window.q, null, { timeout: 8000 });
    assert.equal(await t.page.evaluate(() => window.q), '1080p');
    assert.equal(new URL(t.page.url()).pathname, '/menu');
    await t.page.waitForFunction(() => { const v = document.querySelector('video'); return v.currentTime >= 100 && !v.paused; }, null, { timeout: 8000 });
    await sleep(3500);
    assert(await t.page.evaluate(() => document.querySelector('video').currentTime >= 100));
    await t.cmd(v.frame, { cmd: 'quality', height: 360 });
    await sleep(300);
    assert.equal(await t.page.evaluate(() => window.q), '360p');
    await t.ctx.close();
  },
  async 'HLS-Übersicht ohne kleine und zu große Stufen'(b, base) {
    const t = await open(b, base + '/yt');
    const out = await t.page.evaluate(async () => {
      const x = new XMLHttpRequest(); x.open('GET', '/master.m3u8');
      await new Promise((r) => { x.onload = r; x.send(); });
      return [x.responseText, x.response, await (await fetch('/master.m3u8')).text()];
    });
    out.forEach((s) => assert.deepEqual(s.match(/^\w+\.m3u8$/gm), ['720.m3u8', '1080.m3u8']));
    assert(out[0].includes('TYPE=AUDIO'));
    await t.ctx.close();
  },
  async 'Altersabfrage wird gemeldet, nie selbst bestätigt, danach startet ein Antippen das Video'(b, base) {
    const t = await open(b, base + '/gate');
    const gate = async (on) => { for (let i = 0; i < 50; i++) { const g = t.log.filter((m) => m.type === 'gate').pop(); if (g && g.on === on) return g.frame; await sleep(100); } throw new Error('gate ' + on); };
    const id = await gate(true);
    await t.cmd(id, { cmd: 'clickPlay' });
    await t.cmd(id, { cmd: 'diag' });
    assert(t.log.some((m) => m.type === 'diag' && m.text.includes('Quelle:keine') && m.text.includes('Abfrage: ja')));
    assert(!t.log.some((m) => m.type === 'tap'), 'darf nicht auf die Abfrage tippen');
    await t.page.evaluate(() => scrollTo(0, 0));
    await t.page.click('#yes');
    await gate(false);
    await t.cmd(id, { cmd: 'clickPlay' });
    await sleep(200);
    const tap = t.log.find((m) => m.type === 'tap');
    await t.page.mouse.click(tap.x * 960, tap.y * 540);
    assert.equal((await t.video(590)).playing, true);
    await t.ctx.close();
  },
  async 'Bei laufender Werbung gilt das Antippen dem noch leeren Hauptvideo'(b, base) {
    const t = await open(b, base + '/ad');
    const ad = await t.video(29);
    await t.cmd(ad.frame, { cmd: 'clickPlay' });
    await sleep(200);
    const tap = t.log.find((m) => m.type === 'tap');
    await t.page.mouse.click(tap.x * 960, tap.y * 540);
    await t.video(590);
    const js = fs.readFileSync(assets + '/phone.js', 'utf8').replace('{{TVS}}', '[["TV","http://tv:8099","k"]]');
    const out = await t.page.evaluate((s) => new Promise((r) => { window.completion = r; (0, eval)(s); }), js);
    const sent = JSON.parse(new URL(out).searchParams.get('d'));
    assert.equal(Math.round(sent.l), 600);
    assert(sent.a.includes('Mozilla'));
    await t.ctx.close();
  },
  async 'Eingebetteter Player weit unten wird geladen und echt angetippt'(b, base) {
    const t = await open(b, base + '/embed');
    const idOf = (part) => Object.keys(t.frames).filter((id) => t.frames[id].url().endsWith(part)).pop();
    for (let i = 0; i < 50 && !idOf('/tapme'); i++) await sleep(100);
    assert(idOf('/tapme'), 'eingebetteter Player nicht geladen');
    await sleep(500);
    for (const id of [idOf('/embed'), idOf('/tapme')]) await t.cmd(id, { cmd: 'clickPlay' });
    await sleep(300);
    const taps = t.log.filter((m) => m.type === 'tap');
    assert.equal(taps.length, 1);
    await t.page.mouse.click(taps[0].x * 960, taps[0].y * 540);
    assert.equal((await t.video(590)).playing, true);
    await t.ctx.close();
  },
  async 'Prüfseite „Ich bin ein Mensch“ wird gemeldet und nie angetippt'(b, base) {
    const t = await open(b, base + '/human');
    let g;
    for (let i = 0; i < 50 && !(g && g.on); i++) { g = t.log.filter((m) => m.type === 'gate').pop(); await sleep(100); }
    assert(g && g.on && g.human);
    await t.cmd(g.frame, { cmd: 'clickPlay' });
    await t.cmd(g.frame, { cmd: 'clickPlay', buttons: true });
    await sleep(200);
    assert(!t.log.some((m) => m.type === 'tap'));
    await t.ctx.close();
  },
  async 'Stufen als eigene Dateien: beste passende, Position bleibt, Rückfall bei Fehler'(b, base) {
    const t = await open(b, base + '/sources');
    const v = await t.video(590);
    await t.cmd(v.frame, { cmd: 'select', id: v.id, position: 100, duration: 600 });
    const on = () => t.page.waitForFunction(() => { const v = document.querySelector('video'); return v.currentSrc === window.good && v.currentTime >= 100 && !v.paused; }, null, { timeout: 9000 });
    await on();
    const state = t.log.filter((m) => m.type === 'state' && m.levels.length).pop();
    assert.deepEqual(state.levels, [2160, 1080, 720, 360]);
    await t.cmd(v.frame, { cmd: 'quality', height: 360 });
    await sleep(800);
    await on();
    await t.ctx.close();
  },
  async 'Videos in Links gelten als Vorschau'(b, base) {
    const t = await open(b, base + '/previews');
    const main = await t.video(590);
    await sleep(600);
    const list = t.log.filter((m) => m.type === 'videos').pop().videos;
    assert.deepEqual(list.map((v) => [Math.round(v.duration), v.linked]).sort(), [[20, true], [600, false]].sort());
    await t.ctx.close();
  },
  async 'Kurzbefehl-Skript meldet das laufende Video'(b, base) {
    const page = await b.newPage();
    await page.goto(base + '/iframe?a=1&b=2');
    await page.waitForFunction(() => document.querySelector('#side').readyState > 0);
    const js = fs.readFileSync(assets + '/phone.js', 'utf8').replace('{{TVS}}', '[["TV","http://tv:8099","k"]]');
    const out = await page.evaluate((s) => new Promise((r) => { window.completion = r; (0, eval)(s); }), js);
    const u = new URL(out), d = JSON.parse(u.searchParams.get('d'));
    assert.equal(u.searchParams.get('k'), 'k');
    assert.equal(d.u, base + '/iframe?a=1&b=2');
    assert.equal(Math.round(d.l), 12);
    assert.equal(d.f, base.replace('127.0.0.1', 'localhost') + '/player');
    const two = js.replace('[["TV"', '[["Fire TV","http://fire:8099","f"],["TV"');
    const both = await page.evaluate((s) => new Promise((r) => { window.completion = r; (0, eval)(s); }), two);
    assert.deepEqual(Object.keys(both), ['Fire TV', 'TV']);
    assert.equal(both.TV, out);
    assert(both['Fire TV'].startsWith('http://fire:8099/play?k=f&d='));
    // Einrichtungsseite reicht den ersten Fernseher an den zweiten weiter
    const setup = fs.readFileSync(assets + '/setup.html', 'utf8').replace(/{{MODE}}/, 'one').replace(/{{TVS}}/, '[[&quot;TV&quot;,&quot;http://tv:8099&quot;,&quot;k&quot;]]');
    pages['/setup'] = setup;
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(base + '/setup');
    await page.fill('#addr', '10,0,0,7'); await page.fill('#code', '123 456');
    const [req] = await Promise.all([page.waitForRequest(/10\.0\.0\.7/), page.click('#more button')]);
    const target = new URL(req.url());
    assert.equal(target.host, '10.0.0.7:8099');
    assert.deepEqual(JSON.parse(target.searchParams.get('add')), [['TV', 'http://tv:8099', 'k']]);
    await page.close();
  },
};
(async () => {
  await new Promise((r) => srv.listen(0, r));
  const base = 'http://127.0.0.1:' + srv.address().port;
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required', '--site-per-process'] });
  let failed = 0;
  await Promise.all(Object.entries(tests).map(async ([n, f]) => { try { await f(b, base); console.log('ok   ' + n); } catch (e) { failed++; console.log('FAIL ' + n + '\n     ' + e.message); } }));
  await b.close(); srv.close(); process.exit(failed ? 1 : 0);
})();
