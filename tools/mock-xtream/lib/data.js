'use strict';
// Alle Inhalte entstehen aus dem Index, nichts wird gespeichert. Namen sind erfunden.

const SCALES = {
  small: { live: 60, liveCategories: 6, movies: 120, movieCategories: 6, series: 25, seriesCategories: 5, programmeMinutes: [30, 45, 60, 90, 120] },
  large: { live: 10000, liveCategories: 40, movies: 50000, movieCategories: 40, series: 8000, seriesCategories: 30, programmeMinutes: [120, 150, 180, 210, 240] },
};

const COUNTRIES = ['DE', 'AT', 'CH'];
const GENRES = ['Vollprogramm', 'Sport', 'Kino', 'Doku', 'Kinder', 'Musik', 'Nachrichten', 'Regional', 'Natur', 'Krimi', 'Komödie', 'Reise', 'Wissen', 'Kultur'];
const PLACES = ['Alpen', 'Küsten', 'Donau', 'Rhein', 'Nordlicht', 'Südwind', 'Heide', 'Gipfel', 'Mühlen', 'Löwen', 'Falken', 'Sternen', 'Havel', 'Eifel', 'Bodensee', 'Harz'];
const ADJECTIVES = ['Stille', 'Verlorene', 'Letzte', 'Goldene', 'Dunkle', 'Kühne', 'Ferne', 'Wilde', 'Gläserne', 'Späte', 'Rote', 'Heimliche', 'Schöne', 'Zweite'];
const NOUNS = ['Brücke', 'Reise', 'Spur', 'Insel', 'Nacht', 'Quelle', 'Stadt', 'Jagd', 'Melodie', 'Grenze', 'Bühne', 'Wende', 'Lüge', 'Heimkehr'];
const PEOPLE = ['Jürgen Bäcker', 'Anke Sörensen', 'Murat Özdemir', 'Lena Groß', 'Tobias Kühn', 'Mira Falkner', 'Paul Weißhaupt', 'Ida Brühl'];

const BASE_TIME = 1780000000;
// Kanaltest mit 5.1-Ton. Weit hinter allen erzeugten Nummern, damit sich nichts verschiebt.
const SURROUND_ID = 90001;
const SURROUND_NAME = 'Kanaltest 5.1';

function hash(...values) {
  let h = 2166136261;
  for (const v of values) {
    h = Math.imul(h ^ v, 16777619);
    h ^= h >>> 13;
    h = Math.imul(h, 0x5bd1e995);
  }
  return (h ^ (h >>> 15)) >>> 0;
}

const pick = (list, ...seed) => list[hash(...seed) % list.length];

function categories(count, offset) {
  return Array.from({ length: count }, (_, i) => {
    const country = COUNTRIES[i % COUNTRIES.length];
    const genre = GENRES[(i + 1) % GENRES.length];
    const round = Math.floor(i / GENRES.length);
    return { category_id: String(offset + i), category_name: `${country} | ${genre}${round ? ` ${round + 1}` : ''}`, parent_id: 0 };
  });
}

function createData(scaleName) {
  const scale = SCALES[scaleName];
  const liveCategories = categories(scale.liveCategories, 1);
  const movieCategories = categories(scale.movieCategories, 101);
  const seriesCategories = categories(scale.seriesCategories, 201);

  // Im großen Katalog hat die erste Kategorie 3.000 Sender.
  const liveCategory = (i) => {
    if (scaleName !== 'large') return liveCategories[Math.floor(i * liveCategories.length / scale.live)];
    if (i < 3000) return liveCategories[0];
    return liveCategories[1 + Math.floor((i - 3000) * (liveCategories.length - 1) / (scale.live - 3000))];
  };
  const spread = (list, i, total) => list[Math.floor(i * list.length / total)];

  function channel(i) {
    const id = i + 1;
    if (id === SURROUND_ID) {
      return { index: i, id, name: SURROUND_NAME, categoryId: liveCategories[0].category_id, epgKind: 0, epgId: '', xmltvId: null };
    }
    const category = liveCategory(i);
    const country = category.category_name.slice(0, 2);
    const name = `${country}: ${pick(PLACES, i, 1)} ${category.category_name.slice(5)} ${id}${pick(['', ' HD', ' FHD', ' SD'], i, 2)}`;
    // 0: ohne EPG, 1: Kennung ohne XMLTV-Eintrag, 2 und 3: nur über den Anzeigenamen zuzuordnen.
    const epgKind = i % 20;
    const slug = `sender${id}.${country.toLowerCase()}`;
    return {
      index: i,
      id,
      name,
      // Die große Kategorie behält genau 3.000 Sender.
      categoryId: i % 47 === 11 && !(scaleName === 'large' && i < 3000) ? null : category.category_id,
      epgKind,
      epgId: epgKind === 0 || epgKind === 2 ? '' : slug,
      xmltvId: epgKind < 2 ? null : epgKind < 4 ? `xmltv-${hash(i, 3).toString(16)}` : slug,
    };
  }

  function liveEntry(i, base) {
    const c = channel(i);
    return {
      num: i % 9 === 4 ? String(c.id) : c.id,
      name: c.name,
      stream_type: 'live',
      stream_id: i % 13 === 7 ? String(c.id) : c.id,
      stream_icon: i % 17 === 9 ? '' : `${base}/img/logo/${c.id}.png`,
      epg_channel_id: i % 40 === 0 ? null : c.epgId,
      added: String(BASE_TIME + i * 60),
      is_adult: '0',
      category_id: c.categoryId,
      category_ids: c.categoryId ? [Number(c.categoryId)] : [],
      custom_sid: '',
      tv_archive: 0,
      direct_source: '',
      tv_archive_duration: 0,
    };
  }

  const title = (i, salt) => `${pick(['Der', 'Die', 'Das'], i, salt)} ${pick(ADJECTIVES, i, salt + 1)} ${pick(NOUNS, i, salt + 2)} ${i + 1}`;
  const year = (i) => 1975 + hash(i, 20) % 52;
  const rating = (i) => (30 + hash(i, 21) % 65) / 10;
  const plot = (i) => `${pick(PEOPLE, i, 30)} sucht die ${pick(ADJECTIVES, i, 31)} ${pick(NOUNS, i, 32)} – und findet weit mehr als erwartet. Eine Geschichte über Mut, Übermut & „späte“ Einsicht.`;
  const cast = (i) => `${pick(PEOPLE, i, 33)}, ${pick(PEOPLE, i, 34)}`;
  const backdrops = (i, base, id) => (i % 6 === 2 ? '' : i % 11 === 3 ? [] : [`${base}/img/backdrop/${id}.png`]);
  const duration = (seconds) => `00:${String(Math.floor(seconds / 60)).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`;

  const movieId = (i) => 100001 + i;
  const extension = (i) => (i % 3 === 1 ? 'mkv' : 'mp4');
  const movieCategory = (i) => (i % 53 === 17 ? null : spread(movieCategories, i, scale.movies).category_id);

  function movieEntry(i, base) {
    const r = rating(i);
    return {
      num: i + 1,
      name: i % 4 === 0 ? `${title(i, 10)} (${year(i)})` : title(i, 10),
      stream_type: 'movie',
      stream_id: movieId(i),
      stream_icon: i % 19 === 6 ? '' : `${base}/img/poster/${movieId(i)}.png`,
      year: i % 8 === 5 ? '' : String(year(i)),
      rating: i % 5 === 0 ? r : i % 23 === 3 ? '' : String(r),
      rating_5based: r / 2,
      added: String(BASE_TIME + (hash(i, 22) % 15000000)),
      category_id: movieCategory(i),
      container_extension: extension(i),
      custom_sid: '',
      direct_source: '',
    };
  }

  const surroundMovie = (base) => ({
    ...movieEntry(0, base),
    num: scale.movies + 1,
    name: SURROUND_NAME,
    stream_id: SURROUND_ID,
    stream_icon: `${base}/img/poster/${SURROUND_ID}.png`,
    category_id: movieCategories[0].category_id,
    container_extension: 'mp4',
  });

  function vodInfo(id, base, seconds, surroundSeconds) {
    if (id === SURROUND_ID) {
      const m = surroundMovie(base);
      return {
        info: {
          movie_image: m.stream_icon,
          name: m.name,
          plot: 'Jeder Kanal hat einen eigenen Ton: vorne links 300 Hz, vorne rechts 500 Hz, Center 800 Hz (leise), LFE 60 Hz, hinten links 1100 Hz, hinten rechts 1500 Hz.',
          duration_secs: surroundSeconds,
          duration: duration(surroundSeconds),
        },
        movie_data: {
          stream_id: m.stream_id, name: m.name, added: m.added, category_id: m.category_id,
          container_extension: m.container_extension, custom_sid: '', direct_source: '',
        },
      };
    }
    const i = id - 100001;
    if (!(i >= 0 && i < scale.movies)) return { info: [], movie_data: [] };
    const m = movieEntry(i, base);
    return {
      info: {
        movie_image: m.stream_icon,
        cover_big: m.stream_icon,
        name: title(i, 10),
        releasedate: `${year(i)}-0${1 + i % 9}-1${i % 9}`,
        plot: i % 14 === 9 ? '' : plot(i),
        cast: cast(i),
        director: pick(PEOPLE, i, 35),
        genre: `${pick(GENRES, i, 36)}, ${pick(GENRES, i, 37)}`,
        rating: m.rating,
        backdrop_path: backdrops(i, base, id),
        duration_secs: i % 10 === 7 ? String(seconds) : seconds,
        duration: duration(seconds),
      },
      movie_data: {
        stream_id: id, name: m.name, added: m.added, category_id: m.category_id,
        container_extension: m.container_extension, custom_sid: '', direct_source: '',
      },
    };
  }

  const seriesCategory = (i) => (i % 31 === 13 ? null : spread(seriesCategories, i, scale.series).category_id);

  function seriesEntry(i, base) {
    const id = i + 1;
    return {
      num: id,
      name: title(i, 40),
      series_id: i % 12 === 5 ? String(id) : id,
      cover: i % 15 === 8 ? '' : `${base}/img/poster/${200000 + id}.png`,
      plot: plot(i + 7),
      cast: cast(i + 7),
      director: i % 7 === 3 ? null : pick(PEOPLE, i, 41),
      genre: pick(GENRES, i, 42),
      releaseDate: i % 9 === 4 ? '' : `${year(i)}-03-15`,
      last_modified: String(BASE_TIME + (hash(i, 43) % 15000000)),
      rating: i % 6 === 0 ? String(Math.round(rating(i))) : rating(i),
      rating_5based: rating(i) / 2,
      backdrop_path: backdrops(i, base, 200000 + id),
      youtube_trailer: '',
      episode_run_time: '3',
      category_id: seriesCategory(i),
    };
  }

  const episodeId = (seriesIndex, season, number) => 1000000 + seriesIndex * 100 + (season - 1) * 20 + number - 1;

  function episodeExists(id) {
    const i = Math.floor((id - 1000000) / 100);
    const offset = (id - 1000000) % 100;
    return i >= 0 && i < scale.series && Math.floor(offset / 20) < 1 + i % 3 && offset % 20 < 4 + (i + Math.floor(offset / 20)) % 5;
  }

  function seriesInfo(id, base, seconds) {
    const i = id - 1;
    if (!(i >= 0 && i < scale.series)) return { seasons: [], info: [], episodes: [] };
    const seasons = [];
    const episodes = {};
    for (let season = 1; season <= 1 + i % 3; season++) {
      const count = 4 + (i + season - 1) % 5;
      seasons.push({ season_number: season, name: `Staffel ${season}`, episode_count: String(count), cover: `${base}/img/poster/${200000 + id}.png`, air_date: `${year(i)}-03-15`, id: id * 10 + season, overview: '' });
      episodes[String(season)] = Array.from({ length: count }, (_, e) => {
        const eid = episodeId(i, season, e + 1);
        return {
          id: String(eid),
          episode_num: e % 3 === 2 ? String(e + 1) : e + 1,
          title: `${title(i, 40)} - S0${season}E0${e + 1} - ${pick(NOUNS, eid, 44)}`,
          container_extension: extension(eid),
          info: e % 7 === 6 ? [] : {
            movie_image: `${base}/img/still/${eid}.png`,
            plot: plot(eid),
            duration_secs: seconds,
            duration: duration(seconds),
          },
          custom_sid: '',
          added: String(BASE_TIME + eid % 100000),
          season,
          direct_source: '',
        };
      });
    }
    // Manche Server liefern keine Staffelliste, obwohl es Folgen gibt.
    const { num, series_id, ...info } = seriesEntry(i, base);
    return { seasons: i % 4 === 3 ? [] : seasons, info, episodes };
  }

  const broken = (kind) => [
    { num: null, name: null, stream_type: kind, stream_id: '', category_id: null },
    { name: 'Defekter Eintrag ohne Kennung', category_id: '999999', rating: 'N/A', added: '' },
  ];

  /** Liefert die Einträge nacheinander, mit wenigen absichtlich kaputten dazwischen. */
  function* list(total, entry, categoryId, base, idKey) {
    for (let i = 0; i < total; i++) {
      const item = entry(i, base);
      if (categoryId && item.category_id !== categoryId) continue;
      yield item;
      if (i === 5 && !categoryId) {
        for (const bad of broken(idKey)) yield bad;
      }
    }
  }

  /** Der Testeintrag steht am Ende seiner Liste und damit auch seiner Kategorie. */
  function* withSurround(entries, extra, categoryId) {
    yield* entries;
    if (!categoryId || extra.category_id === categoryId) yield extra;
  }

  const surroundChannel = (base) => ({
    ...liveEntry(SURROUND_ID - 1, base),
    num: scale.live + 1,
    name: SURROUND_NAME,
    stream_id: SURROUND_ID,
    stream_icon: `${base}/img/logo/${SURROUND_ID}.png`,
    epg_channel_id: '',
    category_id: liveCategories[0].category_id,
    category_ids: [Number(liveCategories[0].category_id)],
  });

  return {
    SURROUND_ID,
    scale,
    liveCategories,
    movieCategories,
    seriesCategories,
    channel,
    liveStreams: (category, base) => withSurround(list(scale.live, liveEntry, category, base, 'live'), surroundChannel(base), category),
    vodStreams: (category, base) => withSurround(list(scale.movies, movieEntry, category, base, 'movie'), surroundMovie(base), category),
    series: (category, base) => list(scale.series, seriesEntry, category, base, 'series'),
    vodInfo,
    seriesInfo,
    isChannel: (id) => (id >= 1 && id <= scale.live) || id === SURROUND_ID,
    movieExtension: (id) => {
      if (id === SURROUND_ID) return 'mp4';
      return id - 100001 >= 0 && id - 100001 < scale.movies ? extension(id - 100001) : null;
    },
    episodeExtension: (id) => (episodeExists(id) ? extension(id) : null),
  };
}

module.exports = { createData, SCALES, hash, pick };
