'use strict';
const zlib = require('node:zlib');
const { drawText } = require('./font');

const CRC = new Int32Array(256).map((_, n) => {
  for (let k = 0; k < 8; k++) n = n & 1 ? 0xedb88320 ^ (n >>> 1) : n >>> 1;
  return n;
});

function chunk(type, data) {
  const body = Buffer.concat([Buffer.from(type), data]);
  let crc = -1;
  for (const byte of body) crc = CRC[(crc ^ byte) & 0xff] ^ (crc >>> 8);
  const out = Buffer.alloc(body.length + 8);
  out.writeUInt32BE(data.length, 0);
  body.copy(out, 4);
  out.writeUInt32BE((crc ^ -1) >>> 0, out.length - 4);
  return out;
}

const SIZES = { logo: [200, 120], poster: [300, 450], backdrop: [1280, 720], still: [400, 225] };
const cache = new Map();

/** PNG mit Farbverlauf und der Nummer in der Mitte. */
function image(kind, id) {
  const key = `${kind}/${id}`;
  if (cache.has(key)) return cache.get(key);
  const [width, height] = SIZES[kind];
  const stride = width * 3 + 1;
  const raw = Buffer.alloc(stride * height);
  const base = [(id * 67) % 160 + 30, (id * 131) % 160 + 30, (id * 197) % 160 + 30];
  for (let y = 0; y < height; y++) {
    const shade = 1 - (y / height) * 0.6;
    for (let x = 0; x < width; x++) {
      const stripe = ((x + y) >> 5) & 1 ? 14 : 0;
      for (let c = 0; c < 3; c++) raw[y * stride + 1 + x * 3 + c] = base[c] * shade + stripe;
    }
  }
  const text = String(id);
  const scale = Math.max(2, Math.min(Math.floor(width / (text.length * 6 + 4)), Math.floor(height / 11)));
  drawText(text, Math.floor((width - (text.length * 6 - 1) * scale) / 2), Math.floor((height - 7 * scale) / 2), scale,
    (x, y) => raw.fill(255, y * stride + 1 + x * 3, y * stride + 4 + x * 3));
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header.set([8, 2, 0, 0, 0], 8);
  const png = Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk('IHDR', header), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0)),
  ]);
  if (cache.size >= 200) cache.delete(cache.keys().next().value);
  cache.set(key, png);
  return png;
}

module.exports = { image, SIZES };
