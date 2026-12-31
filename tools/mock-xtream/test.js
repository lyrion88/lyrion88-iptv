'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const zlib = require('node:zlib');
const path = require('node:path');
const { spawn, spawnSync } = require('node:child_process');

let child;
let base;
let output = '';

test.before(async () => {
  child = spawn(process.execPath, [path.join(__dirname, 'server.js'), '--port', '0']);
  await new Promise((resolve, reject) => {
    child.stdout.on('data', (data) => {
      output += data;
      const match = /bereit auf (http:\S+)/.exec(output);
      if (match) { base = match[1]; resolve(); }
    });
    child.on('exit', (code) => reject(new Error(`Server beendet (${code})`)));
  });
}, { timeout: 90000 });

test.after(() => child.kill());

/** [hold] lässt die Antwort offen, sobald die ersten Daten da sind. */
function request(url, { headers = {}, method = 'GET', hold = false } = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request(base + url, { headers, method, agent: false }, (res) => {
      const result = { status: res.statusCode, headers: res.headers, close: () => req.destroy() };
      const chunks = [];
      res.on('data', (chunk) => {
        chunks.push(chunk);
        if (hold) resolve({ ...result, body: Buffer.concat(chunks) });
      });
      res.on('error', () => {});
      res.on('end', () => resolve({ ...result, body: Buffer.concat(chunks) }));
    });
    req.on('error', reject);
    req.end();
  });
}

const login = 'username=demo&password=demo';
const api = async (query = '') => JSON.parse((await request(`/player_api.php?${login}${query}`)).body);
const scenario = (name) => request(`/_control?scenario=${name}`);
const status = async () => JSON.parse((await request('/_control/status')).body);
const settle = () => new Promise((resolve) => setTimeout(resolve, 300));

test('Konto', async () => {
  const account = await api();
  assert.equal(account.user_info.auth, 1);
  assert.equal(account.user_info.max_connections, '2');
  assert.equal(typeof account.user_info.exp_date, 'string');
  assert.ok(account.server_info.port);
});

test('Falsche Zugangsdaten', async () => {
  const answer = JSON.parse((await request('/player_api.php?username=demo&password=falsch')).body);
  assert.deepEqual(answer, { user_info: { auth: 0 } });
  assert.equal((await request('/live/demo/falsch/1.ts')).status, 401);
  assert.equal((await request('/xmltv.php?username=x&password=y')).status, 401);
});

test('Listen und Details', async () => {
  for (const [categories, items, total] of [['live', 'get_live_streams', 61], ['vod', 'get_vod_streams', 121], ['series', 'get_series', 25]]) {
    const groups = await api(`&action=get_${categories}_categories`);
    assert.ok(groups.length >= 5);
    assert.match(groups[0].category_name, /^DE \| /);
    const all = await api(`&action=${items}`);
    assert.equal(all.length, total + 2, 'zwei absichtlich kaputte Einträge, bei Sendern und Filmen dazu der 5.1-Test');
    const filtered = await api(`&action=${items}&category_id=${groups[1].category_id}`);
    assert.ok(filtered.length > 0 && filtered.every((e) => e.category_id === groups[1].category_id));
    assert.ok(all.some((e) => e.category_id === null));
  }
  const movie = await api('&action=get_vod_info&vod_id=100001');
  assert.equal(movie.movie_data.container_extension, 'mp4');
  assert.ok(movie.info.duration_secs);
  const series = await api('&action=get_series_info&series_id=1');
  assert.ok(Array.isArray(series.episodes['1']));
  const { id, container_extension: extension } = series.episodes['1'][0];
  assert.equal((await request(`/series/demo/demo/${id}.${extension}`, { method: 'HEAD' })).status, 200);
  const epg = await api('&action=get_short_epg&stream_id=5');
  assert.equal(epg.epg_listings.length, 4);
  assert.ok(Buffer.from(epg.epg_listings[0].title, 'base64').toString().length > 3);
  // Sender 2 hat eine Kennung ohne XMLTV-Eintrag, Sender 1 gar kein EPG.
  assert.equal((await api('&action=get_short_epg&stream_id=2')).epg_listings.length, 4);
  assert.equal((await api('&action=get_short_epg&stream_id=1')).epg_listings.length, 0);
});

test('Kanaltest 5.1', async () => {
  const channels = await api('&action=get_live_streams');
  const movies = await api('&action=get_vod_streams');
  assert.equal(channels.at(-1).stream_id, 90001);
  assert.equal(movies.at(-1).stream_id, 90001);
  assert.equal((await api('&action=get_vod_info&vod_id=90001')).movie_data.container_extension, 'mp4');
  assert.deepEqual((await api('&action=get_short_epg&stream_id=90001')).epg_listings, []);

  const ffmpeg = process.env.FFMPEG || 'ffmpeg';
  /** Spitze je Kanal in dB, in der Reihenfolge FL FR FC LFE BL BR. */
  const peaks = (file) => {
    const log = spawnSync(ffmpeg, ['-hide_banner', '-i', path.join(__dirname, 'media', file), '-t', '2', '-map', '0:a:0',
      '-af', 'astats=measure_overall=none:measure_perchannel=Peak_level', '-f', 'null', '-'], { encoding: 'utf8' }).stderr;
    assert.match(log, /aac.*48000 Hz, 5\.1/);
    return [...log.matchAll(/Peak level dB: (-?[\d.]+)/g)].map((m) => Number(m[1]));
  };
  for (const file of ['h264-aac51.ts', 'film-51.mp4']) {
    const levels = peaks(file);
    assert.equal(levels.length, 6);
    assert.ok(levels.every((level) => level > -35), 'jeder Kanal trägt Ton');
    assert.ok(levels[0] - levels[2] > 10, 'Center deutlich leiser');
  }

  const stream = await request('/live/demo/demo/90001.ts', { hold: true });
  assert.equal(stream.status, 200);
  stream.close();
  assert.equal((await request('/movie/demo/demo/90001.mp4', { method: 'HEAD' })).status, 200);
  await settle();
});

test('Range und HEAD', async () => {
  const url = '/movie/demo/demo/100001.mp4';
  const head = await request(url, { method: 'HEAD' });
  assert.equal(head.status, 200);
  assert.equal(head.headers['accept-ranges'], 'bytes');
  const size = Number(head.headers['content-length']);
  const part = await request(url, { headers: { range: 'bytes=4-7' } });
  assert.equal(part.status, 206);
  assert.equal(part.body.toString(), 'ftyp');
  assert.equal(part.headers['content-range'], `bytes 4-7/${size}`);
  assert.equal((await request(url, { headers: { range: 'bytes=-10' } })).body.length, 10);
  assert.equal((await request(url, { headers: { range: `bytes=${size}-` } })).status, 416);
  assert.equal((await request('/movie/demo/demo/100001.mkv')).status, 404);
});

test('Verbindungsgrenze', async () => {
  const first = await request('/live/demo/demo/1.ts', { hold: true });
  const second = await request('/live/demo/demo/2.ts', { hold: true });
  assert.equal(first.status, 200);
  assert.equal(first.body[0], 0x47);
  assert.equal(second.status, 200);
  assert.equal((await request('/live/demo/demo/3.ts')).status, 403);
  assert.equal((await status()).openStreams, 2);
  first.close();
  second.close();
  await settle();
  assert.equal((await status()).openStreams, 0);
  assert.ok(!output.includes('demo/demo') && !output.includes('password'));
});

test('HLS', async () => {
  const playlist = (await request('/live/demo/demo/6.m3u8')).body.toString();
  assert.match(playlist, /^#EXTM3U/);
  const segment = playlist.split('\n').find((line) => line.endsWith('.ts'));
  const data = await request(`/live/demo/demo/${segment}`);
  assert.equal(data.status, 200);
  assert.equal(data.body[0], 0x47);
  assert.equal((await status()).openStreams, 1);
});

/** Prüft Schachtelung, Attribute und Entitäten; reicht für das selbst erzeugte Dokument. */
function assertWellFormed(xml) {
  const stack = [];
  const token = /<\?[^?]*\?>|<!DOCTYPE[^>]*>|<(\/?)([\w-]+)((?:\s+[\w-]+="[^"<&]*")*)\s*(\/?)>|([^<]+)/y;
  while (token.lastIndex < xml.length) {
    const at = token.lastIndex;
    const match = token.exec(xml);
    assert.ok(match, `ungültig bei Zeichen ${at}`);
    const [, closing, name, , selfClosing, text] = match;
    if (text) assert.doesNotMatch(text.replace(/&(amp|lt|gt|quot|apos);/g, ''), /[&>]/);
    if (!name || selfClosing) continue;
    if (closing) assert.equal(stack.pop(), name);
    else stack.push(name);
  }
  assert.equal(stack.length, 0);
}

test('XMLTV', async () => {
  const answer = await request(`/xmltv.php?${login}`, { headers: { 'accept-encoding': 'gzip' } });
  assert.equal(answer.headers['content-encoding'], 'gzip');
  const xml = zlib.gunzipSync(answer.body).toString();
  assertWellFormed(xml);
  assert.match(xml, / \+0100"/);
  assert.match(xml, / \+0000"/);
  assert.match(xml, /&amp;/);
  const ids = new Set([...xml.matchAll(/<channel id="([^"]+)"/g)].map((m) => m[1]));
  const streams = await api('&action=get_live_streams');
  assert.ok(streams.filter((s) => ids.has(s.epg_channel_id)).length > 40);
  assert.ok([...ids].some((id) => id.startsWith('xmltv-')));
});

test('Bilder', async () => {
  const logo = await request('/img/logo/1.png');
  assert.equal(logo.body.subarray(1, 4).toString(), 'PNG');
  assert.equal((await request('/img/logo/5.png')).status, 404);
});

test('Szenarien', async (t) => {
  t.after(() => scenario('ok'));
  await scenario('wrong-password');
  assert.equal((await api()).user_info.auth, 0);
  await scenario('expired');
  assert.equal((await api()).user_info.status, 'Expired');
  await scenario('html-error');
  assert.match((await request(`/player_api.php?${login}`)).headers['content-type'], /html/);
  await scenario('http-500');
  assert.equal((await request(`/player_api.php?${login}`)).status, 500);
  await scenario('empty');
  assert.deepEqual(await api('&action=get_live_streams'), []);
  await scenario('offline-epg');
  assert.equal((await request(`/xmltv.php?${login}`)).status, 404);
  await scenario('slow');
  const started = Date.now();
  await api();
  assert.ok(Date.now() - started >= 2900);
  await scenario('drop-stream');
  const dropped = Date.now();
  await new Promise((resolve) => http.get(`${base}/live/demo/demo/4.ts`, (res) => res.resume().on('error', () => {}).on('close', resolve)));
  assert.ok(Date.now() - dropped >= 9000 && Date.now() - dropped < 15000);
  assert.equal((await scenario('unsinn')).status, 400);
});
