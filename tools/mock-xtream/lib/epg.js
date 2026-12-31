'use strict';
const { hash, pick } = require('./data');

const DAY = 86400000;
const SHOWS = ['Frühstück am Fluss', 'Die Küchenprüfer', 'Tagesblick', 'Abenteuer Alpen', 'Rätsel & Rekorde', 'Kommissarin Löwe', 'Wetter für alle', 'Sport kompakt', 'Nachtkino', 'Zügig durch Europa', 'Gärten im Glück', 'Quizabend <Spezial>'];
const TEXTS = [
  'Neues aus der Region – mit Gästen & Überraschungen.',
  'Jörg und Änne prüfen, was „wirklich“ schmeckt.',
  'Ein Fall führt die Ermittler über die Grenze: Größe < 1,80 m, Spur > 3 Tage alt.',
  'Schöne Aussichten, kühle Bäche und ein Müller, der nie schläft.',
  'Wiederholung vom Vortag. Übertragung in HD.',
];
const OFFSETS = [1, 0];
// Zu keinem Sender passend: erst eine Zuordnung von Hand holt ihr Programm in die App.
const EXTRA = [{ id: 'zusatz-kultur.de', name: 'Zusatz Kultur' }, { id: 'zusatz-sport.de', name: 'Zusatz Sport' }];

/** Programm eines Senders an einem UTC-Tag. XMLTV und get_short_epg benutzen dasselbe. */
function programmes(channelIndex, day, minutes) {
  const list = [];
  const end = (day + 1) * DAY;
  let time = day * DAY;
  for (let n = 0; time < end; n++) {
    const stop = Math.min(end, time + pick(minutes, channelIndex, day, n) * 60000);
    // Lücken im Programm.
    if (hash(channelIndex, day, n, 1) % 16 !== 0) {
      const seed = hash(channelIndex, day, n, 2);
      list.push({
        start: time,
        stop,
        title: SHOWS[seed % SHOWS.length],
        description: `${TEXTS[(seed >>> 8) % TEXTS.length]} ${TEXTS[(seed >>> 16) % TEXTS.length]}`,
      });
    }
    time = stop;
  }
  return list;
}

const escape = (text) => text.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&apos;' })[c]);

function xmltvTime(ms, offsetHours) {
  return `${new Date(ms + offsetHours * 3600000).toISOString().replace(/[-T:]/g, '').slice(0, 14)} +0${offsetHours}00`;
}

/** Erzeugt das Dokument in Blöcken: gestern bis in sieben Tagen. */
function* xmltv(data, now, empty) {
  yield '<?xml version="1.0" encoding="UTF-8"?>\n<!DOCTYPE tv SYSTEM "xmltv.dtd">\n<tv generator-info-name="mock-xtream">\n';
  const total = empty ? 0 : data.scale.live;
  let buffer = '';
  for (let i = 0; i < total; i++) {
    const c = data.channel(i);
    if (c.xmltvId) buffer += `<channel id="${c.xmltvId}"><display-name lang="de">${escape(c.name)}</display-name></channel>\n`;
    if (buffer.length > 65536) { yield buffer; buffer = ''; }
  }
  for (const extra of total ? EXTRA : []) {
    buffer += `<channel id="${extra.id}"><display-name lang="de">${extra.name}</display-name></channel>\n`;
  }
  const today = Math.floor(now / DAY);
  for (const [i, extra] of (total ? EXTRA : []).entries()) {
    for (let day = today - 1; day <= today + 7; day++) {
      for (const p of programmes(total + i, day, data.scale.programmeMinutes)) {
        buffer += `<programme start="${xmltvTime(p.start, 0)}" stop="${xmltvTime(p.stop, 0)}" channel="${extra.id}">`
          + `<title lang="de">${escape(p.title)}</title></programme>\n`;
      }
    }
  }
  for (let i = 0; i < total; i++) {
    const c = data.channel(i);
    if (!c.xmltvId) continue;
    const offset = OFFSETS[i % OFFSETS.length];
    for (let day = today - 1; day <= today + 7; day++) {
      for (const p of programmes(i, day, data.scale.programmeMinutes)) {
        buffer += `<programme start="${xmltvTime(p.start, offset)}" stop="${xmltvTime(p.stop, offset)}" channel="${c.xmltvId}">`
          + `<title lang="de">${escape(p.title)}</title><desc lang="de">${escape(p.description)}</desc></programme>\n`;
      }
      if (buffer.length > 65536) { yield buffer; buffer = ''; }
    }
  }
  yield `${buffer}</tv>\n`;
}

function shortEpg(data, streamId, limit, now) {
  if (!data.isChannel(streamId)) return { epg_listings: [] };
  const c = data.channel(streamId - 1);
  // Kennung ohne XMLTV-Eintrag (1) hat hier trotzdem ein Programm, damit sich das Ersatzprogramm testen lässt.
  if (!c.epgId || (c.xmltvId && c.xmltvId !== c.epgId)) return { epg_listings: [] };
  const today = Math.floor(now / DAY);
  const local = (ms) => new Date(ms + 3600000).toISOString().replace('T', ' ').slice(0, 19);
  const listings = [today, today + 1]
    .flatMap((day) => programmes(c.index, day, data.scale.programmeMinutes))
    .filter((p) => p.stop > now)
    .slice(0, limit)
    .map((p) => ({
      id: String(Math.floor(p.start / 60000) * 100 + (streamId % 100)),
      epg_id: String(streamId),
      title: Buffer.from(p.title).toString('base64'),
      lang: 'de',
      start: local(p.start),
      end: local(p.stop),
      description: Buffer.from(p.description).toString('base64'),
      channel_id: c.epgId,
      start_timestamp: String(p.start / 1000),
      stop_timestamp: String(p.stop / 1000),
    }));
  return { epg_listings: listings };
}

module.exports = { xmltv, shortEpg };
