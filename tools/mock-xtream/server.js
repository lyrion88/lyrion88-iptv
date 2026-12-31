'use strict';
// Nachgebauter Xtream-Server zum Testen der App. Adressen werden nie protokolliert.
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { spawn } = require('node:child_process');
const { Readable, pipeline } = require('node:stream');
const { parseArgs } = require('node:util');
const media = require('./lib/media');
const { createData, SCALES } = require('./lib/data');
const { xmltv, shortEpg } = require('./lib/epg');
const { image, SIZES } = require('./lib/images');

const SCENARIOS = ['ok', 'wrong-password', 'expired', 'html-error', 'http-500', 'slow', 'drop-stream', 'empty', 'offline-epg'];
const USER = 'demo';
const PASSWORD = 'demo';
// HLS hat kein Ende der Verbindung: eine Sitzung zählt, bis so lange nichts mehr abgerufen wurde.
const HLS_IDLE_MS = 6000;
const DROP_MS = 10000;

const { values: options } = parseArgs({
  options: {
    port: { type: 'string', default: '8090' },
    scale: { type: 'string', default: 'small' },
    'max-connections': { type: 'string', default: '2' },
    scenario: { type: 'string', default: 'ok' },
  },
});
if (!SCALES[options.scale]) throw new Error(`--scale: ${Object.keys(SCALES).join(' | ')}`);
if (!SCENARIOS.includes(options.scenario)) throw new Error(`--scenario: ${SCENARIOS.join(' | ')}`);

const data = createData(options.scale);
const maxConnections = Number(options['max-connections']);
let scenario = options.scenario;

const log = (message) => console.log(`${new Date().toISOString()} ${message}`);

// Offene Streams: Schlüssel -> { label, requests, timer, since }
const open = new Map();
let nextKey = 0;
const children = new Set();
let shortEpgRequests = 0;

// Gezielte Störungen je Sender: laufende Antworten zum Abreißen und feste Fehlercodes.
const liveResponses = new Map();
const channelFailures = new Map();
// Nur HLS: Live-Adressen auf .ts werden abgelehnt wie bei Anbietern mit allowed_output_formats ["m3u8"].
let hlsOnly = false;
const requests = [];

/** Belegt einen Platz oder liefert null. Gleicher Schlüssel zählt nur einmal. */
function acquire(key, label) {
  let entry = open.get(key);
  if (!entry) {
    if (open.size >= maxConnections) {
      log(`abgelehnt ${label} (${open.size}/${maxConnections})`);
      return null;
    }
    entry = { label, requests: 0, since: Date.now() };
    open.set(key, entry);
    log(`offen ${label} (${open.size}/${maxConnections})`);
  }
  clearTimeout(entry.timer);
  entry.requests++;
  return entry;
}

function release(key, idleMs = 0) {
  const entry = open.get(key);
  if (!entry || --entry.requests > 0) return;
  const close = () => {
    open.delete(key);
    log(`geschlossen ${entry.label} (${open.size}/${maxConnections})`);
  };
  if (idleMs) entry.timer = setTimeout(close, idleMs).unref();
  else close();
}

function send(res, status, type, body, headers = {}) {
  res.writeHead(status, { 'Content-Type': type, 'Content-Length': Buffer.byteLength(body), ...headers });
  res.end(body);
}
const json = (res, value, status = 200) => send(res, status, 'application/json', JSON.stringify(value));
const fail = (res, status) => send(res, status, 'text/plain', `${status}\n`);

function stream(res, type, chunks, gzip = false) {
  res.writeHead(200, { 'Content-Type': type, ...(gzip ? { 'Content-Encoding': 'gzip' } : {}) });
  const parts = [Readable.from(chunks, { objectMode: false })];
  if (gzip) parts.push(zlib.createGzip({ level: 4 }));
  pipeline(...parts, res, () => {});
}

function* jsonArray(items) {
  let buffer = '[';
  let separator = '';
  for (const item of items) {
    buffer += separator + JSON.stringify(item);
    separator = ',';
    if (buffer.length > 65536) { yield buffer; buffer = ''; }
  }
  yield `${buffer}]`;
}

function accountInfo(host) {
  const now = Math.floor(Date.now() / 1000);
  const expired = scenario === 'expired';
  const url = new URL(`http://${host}`);
  return {
    user_info: {
      username: USER,
      password: PASSWORD,
      message: '',
      auth: 1,
      status: expired ? 'Expired' : 'Active',
      exp_date: String(expired ? now - 86400 * 30 : now + 86400 * 365),
      is_trial: '0',
      active_cons: String(open.size),
      created_at: '1700000000',
      max_connections: String(maxConnections),
      allowed_output_formats: hlsOnly ? ['m3u8'] : ['m3u8', 'ts'],
    },
    server_info: {
      url: url.hostname,
      port: url.port || '80',
      https_port: '443',
      server_protocol: 'http',
      rtmp_port: '25462',
      timezone: 'Europe/Berlin',
      timestamp_now: now,
      time_now: new Date((now + 3600) * 1000).toISOString().replace('T', ' ').slice(0, 19),
    },
  };
}

function playerApi(res, query, host) {
  if (query.get('username') !== USER || query.get('password') !== PASSWORD || scenario === 'wrong-password') {
    return json(res, { user_info: { auth: 0 } });
  }
  const action = query.get('action');
  if (!action) return json(res, accountInfo(host));
  const base = `http://${host}`;
  const category = query.get('category_id');
  const empty = scenario === 'empty';
  const list = (items) => stream(res, 'application/json', jsonArray(empty ? [] : items()));
  switch (action) {
    case 'get_live_categories': return list(() => data.liveCategories);
    case 'get_vod_categories': return list(() => data.movieCategories);
    case 'get_series_categories': return list(() => data.seriesCategories);
    case 'get_live_streams': return list(() => data.liveStreams(category, base));
    case 'get_vod_streams': return list(() => data.vodStreams(category, base));
    case 'get_series': return list(() => data.series(category, base));
    case 'get_vod_info':
      return json(res, empty ? { info: [], movie_data: [] } : data.vodInfo(Number(query.get('vod_id')), base, media.VOD_SECONDS, media.SURROUND_SECONDS));
    case 'get_series_info':
      return json(res, empty ? { seasons: [], info: [], episodes: [] } : data.seriesInfo(Number(query.get('series_id')), base, media.VOD_SECONDS));
    case 'get_short_epg':
      shortEpgRequests++;
      return json(res, empty ? { epg_listings: [] }
        : shortEpg(data, Number(query.get('stream_id')), Number(query.get('limit')) || 4, Date.now()));
    default: return json(res, []);
  }
}

function liveTs(req, res, variant, label, id) {
  const headers = { 'Content-Type': 'video/mp2t', 'Cache-Control': 'no-store', Connection: 'close' };
  if (req.method === 'HEAD') return res.writeHead(200, headers).end();
  const key = `ts${nextKey++}`;
  if (!acquire(key, label)) return fail(res, 403);
  liveResponses.set(res, id);
  res.on('close', () => liveResponses.delete(res));
  res.writeHead(200, headers);
  const child = spawn(media.FFMPEG, ['-hide_banner', '-loglevel', 'error', '-re', '-stream_loop', '-1',
    '-i', path.join(media.DIR, `${variant}.ts`), '-map', '0', '-c', 'copy', '-f', 'mpegts', 'pipe:1'],
  { stdio: ['ignore', 'pipe', 'ignore'] });
  children.add(child);
  child.on('error', () => { log('ffmpeg nicht startbar'); res.destroy(); });
  child.on('close', () => { children.delete(child); res.end(); });
  child.stdout.pipe(res);
  const drop = scenario === 'drop-stream' ? setTimeout(() => res.destroy(), DROP_MS) : null;
  res.on('close', () => {
    clearTimeout(drop);
    child.kill();
    release(key);
  });
}

/** Gleitendes Fenster über die vorab zerlegten Abschnitte, berechnet aus der Uhrzeit. */
function playlist(channelId) {
  const count = media.LIVE_SECONDS / media.SEGMENT_SECONDS;
  const newest = Math.floor(Date.now() / (media.SEGMENT_SECONDS * 1000));
  const first = newest - 3;
  let text = `#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:${media.SEGMENT_SECONDS}\n`
    + `#EXT-X-MEDIA-SEQUENCE:${first}\n#EXT-X-DISCONTINUITY-SEQUENCE:${Math.floor((first - 1) / count)}\n`;
  for (let sequence = first; sequence <= newest; sequence++) {
    if (sequence % count === 0) text += '#EXT-X-DISCONTINUITY\n';
    text += `#EXTINF:${media.SEGMENT_SECONDS}.0,\n${channelId}/${sequence % count}.ts\n`;
  }
  return text;
}

function hls(req, res, channelId, segment, variant) {
  const key = `hls${channelId}`;
  if (req.method === 'GET') {
    const entry = acquire(key, `hls ${channelId}`);
    if (!entry) return fail(res, 403);
    res.on('close', () => release(key, HLS_IDLE_MS));
    if (scenario === 'drop-stream' && Date.now() - entry.since > DROP_MS) return res.destroy();
  }
  if (segment === null) return send(res, 200, 'application/vnd.apple.mpegurl', playlist(channelId), { 'Cache-Control': 'no-store' });
  serveFile(req, res, path.join(media.DIR, 'hls', variant, `${segment}.ts`), 'video/mp2t');
}

/** Datei mit HEAD und Range. [onStart] belegt erst bei gültiger Anfrage einen Platz. */
function serveFile(req, res, file, type, onStart) {
  let size;
  try { size = fs.statSync(file).size; } catch { return fail(res, 404); }
  let start = 0;
  let end = size - 1;
  let status = 200;
  const range = /^bytes=(\d*)-(\d*)$/.exec(req.headers.range || '');
  if (range && (range[1] || range[2])) {
    if (range[1]) {
      start = Number(range[1]);
      if (range[2]) end = Math.min(end, Number(range[2]));
    } else {
      start = Math.max(0, size - Number(range[2]));
    }
    if (start > end) {
      res.writeHead(416, { 'Content-Range': `bytes */${size}`, 'Content-Length': 0 });
      return res.end();
    }
    status = 206;
  }
  const headers = { 'Content-Type': type, 'Accept-Ranges': 'bytes', 'Content-Length': end - start + 1 };
  if (status === 206) headers['Content-Range'] = `bytes ${start}-${end}/${size}`;
  if (req.method === 'HEAD') return res.writeHead(status, headers).end();
  if (onStart && !onStart()) return fail(res, 403);
  res.writeHead(status, headers);
  pipeline(fs.createReadStream(file, { start, end }), res, () => {});
}

function serveStream(req, res, parts) {
  const [kind, user, password, ...rest] = parts;
  if (user !== USER || password !== PASSWORD || scenario === 'wrong-password') return fail(res, 401);
  if (scenario === 'expired') return fail(res, 403);
  if (kind === 'live') {
    const segment = rest.length === 2 ? /^(\d+)\.ts$/.exec(rest[1]) : null;
    const match = segment ? [null, rest[0], 'segment'] : rest.length === 1 ? /^(\d+)\.(ts|m3u8)$/.exec(rest[0]) : null;
    const id = match ? Number(match[1]) : NaN;
    if (!data.isChannel(id)) return fail(res, 404);
    requests.push({ at: new Date().toISOString(), id, type: match[2] });
    if (requests.length > 200) requests.shift();
    if (channelFailures.has(id)) return fail(res, channelFailures.get(id));
    if (hlsOnly && match[2] === 'ts' && !segment) return fail(res, 403);
    const variant = (id === data.SURROUND_ID ? media.SURROUND : media.VARIANTS[(id - 1) % media.VARIANTS.length]).name;
    if (match[2] === 'ts') return liveTs(req, res, variant, `live ${id}`, id);
    return hls(req, res, id, segment ? Number(segment[1]) : null, variant);
  }
  const match = rest.length === 1 ? /^(\d+)\.(mp4|mkv)$/.exec(rest[0]) : null;
  if (!match) return fail(res, 404);
  const [, id, extension] = match;
  const expected = kind === 'movie' ? data.movieExtension(Number(id)) : data.episodeExtension(Number(id));
  if (expected !== extension) return fail(res, 404);
  // Beim Spulen überlappen sich Anfragen auf dieselbe Datei, sie zählen als eine Verbindung.
  const key = `${kind}${id}`;
  const file = kind === 'movie' && Number(id) === data.SURROUND_ID ? 'film-51.mp4' : `film.${extension}`;
  serveFile(req, res, path.join(media.DIR, file), extension === 'mp4' ? 'video/mp4' : 'video/x-matroska', () => {
    if (!acquire(key, `${kind} ${id}`)) return false;
    res.on('close', () => release(key));
    return true;
  });
}

function control(res, url) {
  if (url.pathname === '/_control/status') {
    return json(res, {
      scenario,
      scale: options.scale,
      shortEpgRequests,
      maxConnections,
      openStreams: open.size,
      requests: url.searchParams.has('log') ? requests : requests.length,
      streams: [...open.values()].map((e) => ({ stream: e.label, since: new Date(e.since).toISOString() })),
    });
  }
  const params = url.searchParams;
  if (params.has('hlsOnly')) { hlsOnly = params.get('hlsOnly') === '1'; return json(res, { hlsOnly }); }
  if (params.has('failChannel')) {
    const [id, status] = params.get('failChannel').split(':').map(Number);
    if (!id) channelFailures.clear();
    else if (status) channelFailures.set(id, status);
    else channelFailures.delete(id);
    return json(res, { failures: [...channelFailures] });
  }
  if (params.has('drop')) {
    const id = Number(params.get('drop'));
    let dropped = 0;
    for (const [response, channel] of liveResponses) if (!id || channel === id) { response.destroy(); dropped++; }
    return json(res, { dropped });
  }
  const wanted = params.get('scenario');
  if (!SCENARIOS.includes(wanted)) return json(res, { error: 'unbekanntes Szenario', scenarios: SCENARIOS }, 400);
  scenario = wanted;
  log(`Szenario ${scenario}`);
  return json(res, { scenario });
}

function route(req, res, url) {
  const parts = url.pathname.split('/').slice(1);
  if (scenario === 'http-500') return fail(res, 500);
  if (scenario === 'html-error') {
    return send(res, 200, 'text/html; charset=utf-8', '<!DOCTYPE html><html><body><h1>Wartungsarbeiten</h1></body></html>');
  }
  const host = /^[\w.-]+(:\d+)?$/.test(req.headers.host || '') ? req.headers.host : `127.0.0.1:${server.address().port}`;
  if (url.pathname === '/player_api.php') return playerApi(res, url.searchParams, host);
  if (url.pathname === '/xmltv.php') {
    if (scenario === 'offline-epg') return fail(res, 404);
    if (url.searchParams.get('username') !== USER || url.searchParams.get('password') !== PASSWORD || scenario === 'wrong-password') return fail(res, 401);
    const gzip = /\bgzip\b/.test(req.headers['accept-encoding'] || '');
    return stream(res, 'application/xml; charset=utf-8', xmltv(data, Date.now(), scenario === 'empty'), gzip);
  }
  if (['live', 'movie', 'series'].includes(parts[0])) return serveStream(req, res, parts);
  if (parts[0] === 'img' && parts.length === 3) {
    const match = /^(\d+)\.png$/.exec(parts[2]);
    // Manche Bilder fehlen absichtlich.
    if (!match || !Object.hasOwn(SIZES, parts[1]) || Number(match[1]) % 11 === 5) return fail(res, 404);
    return send(res, 200, 'image/png', image(parts[1], Number(match[1])), { 'Cache-Control': 'max-age=3600' });
  }
  return fail(res, 404);
}

const server = http.createServer((req, res) => {
  try {
    if (req.method !== 'GET' && req.method !== 'HEAD') return fail(res, 405);
    const url = new URL(req.url, 'http://localhost');
    if (url.pathname === '/_control' || url.pathname === '/_control/status') return control(res, url);
    if (scenario !== 'slow') return route(req, res, url);
    setTimeout(() => { if (!res.destroyed) route(req, res, url); }, 3000);
  } catch (error) {
    // Ohne Meldung: sie könnte die Adresse enthalten.
    log(`Fehler: ${error.name}`);
    if (res.headersSent) res.destroy();
    else fail(res, 500);
  }
});

process.on('exit', () => children.forEach((child) => child.kill()));
for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => process.exit(0));

media.generate(log).then(() => {
  server.listen(Number(options.port), '127.0.0.1', () => {
    log(`bereit auf http://127.0.0.1:${server.address().port} (scale ${options.scale}, scenario ${scenario}, max ${maxConnections})`);
  });
}, (error) => {
  console.error(error.message);
  process.exit(1);
});
