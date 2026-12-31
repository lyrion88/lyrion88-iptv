'use strict';
const { execFile } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const { drawText } = require('./font');

const FFMPEG = process.env.FFMPEG || 'ffmpeg';
const DIR = path.join(__dirname, '..', 'media');
const LIVE_SECONDS = 12;
const SEGMENT_SECONDS = 2;
const VOD_SECONDS = 720;
const SURROUND_SECONDS = 120;

function run(args) {
  return new Promise((resolve, reject) => {
    execFile(FFMPEG, ['-hide_banner', '-loglevel', 'error', '-y', ...args], { maxBuffer: 1 << 24 }, (error, _out, err) =>
      error ? reject(new Error(`ffmpeg fehlgeschlagen: ${err || error.message}`)) : resolve());
  });
}

const video = (source, size, rate, seconds) => ['-f', 'lavfi', '-i', `${source}=size=${size}:rate=${rate}:duration=${seconds}`];
const tone = (hz, seconds) => ['-f', 'lavfi', '-i', `sine=frequency=${hz}:sample_rate=48000:duration=${seconds}`];
const X264 = ['-c:v', 'libx264', '-preset', 'veryfast', '-bf', '0', '-pix_fmt', 'yuv420p', '-g', '50', '-keyint_min', '50', '-sc_threshold', '0'];
const AAC = ['-c:a', 'aac', '-b:a', '96k', '-ac', '2'];

/** Reihenfolge bestimmt, welcher Sender welches Bild bekommt: (stream_id - 1) % 6. */
const VARIANTS = [
  { name: 'h264-aac', args: (s) => [...video('testsrc2', '1280x720', 25, s), ...tone(440, s), ...X264, '-crf', '30', ...AAC] },
  { name: 'h264-zweiton', args: (s) => [...video('smptehdbars', '1280x720', 25, s), ...tone(440, s), ...tone(880, s),
    '-map', '0:v', '-map', '1:a', '-map', '2:a', ...X264, '-crf', '30', ...AAC,
    '-metadata:s:a:0', 'language=deu', '-metadata:s:a:1', 'language=eng'] },
  { name: 'h264-mp2-1080i', args: (s) => [...video('testsrc', '1920x1080', 50, s), ...tone(550, s),
    '-vf', 'interlace=scan=tff', '-r', '25', ...X264, '-crf', '32', '-flags', '+ildct+ilme', '-c:a', 'mp2', '-b:a', '192k', '-ac', '2'] },
  { name: 'h264-ac3', args: (s) => [...video('rgbtestsrc', '1280x720', 25, s), ...tone(660, s), ...X264, '-crf', '28',
    '-c:a', 'ac3', '-b:a', '192k', '-ac', '2'] },
  { name: 'hevc-aac', args: (s) => [...video('testsrc2', '1280x720', 25, s), ...tone(770, s), '-vf', 'negate',
    '-c:v', 'libx265', '-preset', 'veryfast', '-pix_fmt', 'yuv420p', '-crf', '32',
    '-x265-params', 'keyint=50:min-keyint=50:scenecut=0:bframes=0:log-level=error', ...AAC] },
  { name: 'h264-dvbsub', subtitles: true, args: (s, sup) => [...video('yuvtestsrc', '1280x720', 25, s), ...tone(330, s),
    '-f', 'sup', '-i', sup, '-map', '0:v', '-map', '1:a', '-map', '2:s', ...X264, '-crf', '30', ...AAC,
    '-c:s', 'dvbsub', '-metadata:s:s:0', 'language=deu'] },
];

/*
 * Echtes 5.1 in AAC, jeder Kanal mit eigener Tonhöhe in der Reihenfolge FL FR FC LFE BL BR.
 * Der Center ist rund 16 dB leiser als vorne links und rechts, wie zu leiser Dialog.
 */
const SURROUND_TONES = [[0.25, 300], [0.25, 500], [0.04, 800], [0.2, 60], [0.2, 1100], [0.2, 1500]];
const surround = (seconds) => ['-f', 'lavfi', '-i',
  `aevalsrc=${SURROUND_TONES.map(([level, hz]) => `${level}*sin(2*PI*${hz}*t)`).join('|')}:channel_layout=5.1:sample_rate=48000:duration=${seconds}`];
const AAC_SURROUND = ['-c:a', 'aac', '-b:a', '384k'];

/** Liegt neben [VARIANTS], damit sich kein bestehender Sender ändert. */
const SURROUND = {
  name: 'h264-aac51',
  args: (s) => [...video('testsrc2', '1280x720', 25, s), ...surround(s), ...X264, '-crf', '30', ...AAC_SURROUND],
};

/** DVB-Untertitel sind Bilder; ffmpeg erzeugt sie nur aus Bilduntertiteln, hier ein selbst gebautes PGS. */
function pgs(seconds) {
  const segment = (time, type, body) => {
    const head = Buffer.alloc(13);
    head.write('PG');
    head.writeUInt32BE(Math.round(time * 90000), 2);
    head[10] = type;
    head.writeUInt16BE(body.length, 11);
    return Buffer.concat([head, body]);
  };
  const words = (...values) => Buffer.from(values.flatMap((v) => [v >> 8, v & 255]));
  const width = 640;
  const height = 80;
  const window = Buffer.concat([Buffer.from([1, 0]), words(320, 600, width, height)]);
  const parts = [];
  let number = 0;
  for (let start = 1; start < seconds - 2; start += 4) {
    const pixels = Buffer.alloc(width * height, 2);
    drawText(`UNTERTITEL ${number / 2 + 1}`, 60, 20, 6, (x, y) => { pixels[y * width + x] = 1; });
    const rle = [];
    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width;) {
        const color = pixels[y * width + x];
        let run = 1;
        while (x + run < width && pixels[y * width + x + run] === color) run++;
        rle.push(0, 0xc0 | (run >> 8), run & 255, color);
        x += run;
      }
      rle.push(0, 0);
    }
    const size = rle.length + 4;
    const composition = (objects) => Buffer.concat([words(1280, 720), Buffer.from([0x10]), words(number++),
      Buffer.from([0x80, 0, 0, objects]), objects ? Buffer.concat([words(0), Buffer.from([0, 0]), words(320, 600)]) : Buffer.alloc(0)]);
    parts.push(
      segment(start, 0x16, composition(1)),
      segment(start, 0x17, window),
      segment(start, 0x14, Buffer.from([0, 0, 1, 235, 128, 128, 255, 2, 16, 128, 128, 200])),
      segment(start, 0x15, Buffer.concat([words(0), Buffer.from([0, 0xc0, 0, size >> 8, size & 255]), words(width, height), Buffer.from(rle)])),
      segment(start, 0x80, Buffer.alloc(0)),
      segment(start + 2, 0x16, composition(0)),
      segment(start + 2, 0x17, window),
      segment(start + 2, 0x80, Buffer.alloc(0)),
    );
  }
  return Buffer.concat(parts);
}

function srt(seconds) {
  const time = (s) => `00:${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')},000`;
  let out = '';
  for (let i = 0, s = 2; s + 3 < seconds; i++, s += 6) {
    out += `${i + 1}\n${time(s)} --> ${time(s + 3)}\nUntertitel ${i + 1}: Grüße aus Überlingen bei Sekunde ${s}.\n\n`;
  }
  return out;
}

/** Erzeugt in ein temporäres Verzeichnis, damit ein Abbruch keine halben Dateien hinterlässt. */
async function generate(log) {
  // Der Name ändert sich mit dem Inhalt, damit ein alter Ordner neu erzeugt wird.
  if (fs.existsSync(path.join(DIR, 'fertig-2'))) return;
  const started = Date.now();
  log('Erzeuge Testmedien (nur beim ersten Start) ...');
  fs.rmSync(DIR, { recursive: true, force: true });
  fs.mkdirSync(DIR, { recursive: true });
  const sup = path.join(DIR, 'untertitel.sup');
  fs.writeFileSync(sup, pgs(LIVE_SECONDS));
  for (const variant of [...VARIANTS, SURROUND]) {
    const clip = path.join(DIR, `${variant.name}.ts`);
    await run([...variant.args(LIVE_SECONDS, sup), '-t', String(LIVE_SECONDS), '-f', 'mpegts', clip]);
    const segments = path.join(DIR, 'hls', variant.name);
    fs.mkdirSync(segments, { recursive: true });
    await run(['-i', clip, '-map', '0', '-c', 'copy', '-f', 'segment', '-segment_time', String(SEGMENT_SECONDS),
      '-segment_format', 'mpegts', path.join(segments, '%d.ts')]);
  }
  const subtitles = path.join(DIR, 'film.srt');
  fs.writeFileSync(subtitles, srt(VOD_SECONDS));
  const mp4 = path.join(DIR, 'film.mp4');
  await run([...video('testsrc2', '1280x720', 25, VOD_SECONDS), ...tone(330, VOD_SECONDS), ...tone(550, VOD_SECONDS), '-i', subtitles,
    '-map', '0:v', '-map', '1:a', '-map', '2:a', '-map', '3:s', ...X264, '-crf', '34', '-c:a', 'aac', '-b:a', '64k', '-c:s', 'mov_text',
    '-metadata:s:a:0', 'language=deu', '-metadata:s:a:1', 'language=eng', '-metadata:s:s:0', 'language=deu',
    '-movflags', '+faststart', mp4]);
  await run(['-i', mp4, '-map', '0', '-c', 'copy', '-c:s', 'srt', path.join(DIR, 'film.mkv')]);
  await run([...video('testsrc2', '1280x720', 25, SURROUND_SECONDS), ...surround(SURROUND_SECONDS), ...X264, '-crf', '34',
    ...AAC_SURROUND, '-metadata:s:a:0', 'language=deu', '-movflags', '+faststart', path.join(DIR, 'film-51.mp4')]);
  fs.writeFileSync(path.join(DIR, 'fertig-2'), '');
  log(`Testmedien fertig nach ${((Date.now() - started) / 1000).toFixed(1)} s`);
}

module.exports = { FFMPEG, DIR, VARIANTS, SURROUND, LIVE_SECONDS, SEGMENT_SECONDS, VOD_SECONDS, SURROUND_SECONDS, generate };
