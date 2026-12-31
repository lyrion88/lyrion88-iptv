package app.iptvplayer.tv.ui.photo

/**
 * Die Seite am Handy, ohne externe Dateien und ohne alles, was HTTPS verlangt. Die Leinwand ist zugleich Vorschau
 * und Ergebnis. Das img-Element dreht nach EXIF und liest am iPhone auch HEIC.
 */
internal val PHONE_PAGE = """
<!DOCTYPE html>
<html lang="de">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="dark">
<link rel="icon" href="data:,">
<title>Lyrion88 IPTV</title>
<style>
* { box-sizing: border-box; }
body { margin: 0; background: #0b0b12; color: #f3f1f7; font: 16px/1.4 system-ui, -apple-system, sans-serif; }
main { max-width: 420px; margin: 0 auto; padding: 20px 16px 32px; }
h1 { font-size: 22px; margin: 0 0 4px; }
h1 b { color: #2f8cff; }
p { margin: 0 0 16px; color: #b9b5c6; }
.button { display: block; width: 100%; margin: 0 0 10px; padding: 14px; border: 0; border-radius: 10px;
  background: #232331; color: #f3f1f7; font: inherit; font-weight: 600; text-align: center; cursor: pointer; }
.button.main { background: #2f8cff; color: #fff; }
.button:disabled { opacity: .5; }
input[type=file] { position: absolute; width: 1px; height: 1px; opacity: 0; }
input[type=file]:focus-visible + .button { outline: 2px solid #2f8cff; }
canvas { display: block; width: 100%; aspect-ratio: 1; margin: 0 0 12px; border-radius: 14px; background: #14141e;
  touch-action: none; cursor: move; }
input[type=range] { width: 100%; margin: 0 0 18px; accent-color: #2f8cff; }
#status { min-height: 24px; margin: 8px 0 0; text-align: center; font-weight: 600; color: #f3f1f7; }
#status.good { color: #5fd38a; }
#status.bad { color: #ff8a80; }
[hidden] { display: none !important; }
</style>
</head>
<body>
<main>
<h1><b>Lyrion88</b> IPTV</h1>
<p>Wähle ein Foto für dein Profil.</p>
<div id="editor" hidden>
<canvas id="canvas" width="512" height="512" aria-label="Vorschau des Ausschnitts"></canvas>
<p>Mit dem Finger verschieben, mit zwei Fingern zoomen.</p>
<input id="zoom" type="range" min="1" max="6" step="0.01" value="1" aria-label="Zoom">
<button id="send" class="button main" type="button">An den Fernseher senden</button>
</div>
<input id="pick" type="file" accept="image/*">
<label id="pickLabel" class="button main" for="pick">Foto wählen</label>
<input id="shoot" type="file" accept="image/*" capture="environment">
<label class="button" for="shoot">Foto aufnehmen</label>
<div id="status" role="status"></div>
</main>
<script>
"use strict";
const SIZE = 512;
const byId = id => document.getElementById(id);
const canvas = byId("canvas"), context = canvas.getContext("2d");
const zoom = byId("zoom"), send = byId("send"), status = byId("status");
let source = null, scale = 1, x = 0, y = 0;
const pointers = new Map();

function say(text, kind) { status.textContent = text; status.className = kind || ""; }

function draw() {
  if (!source) return;
  const base = SIZE / Math.min(source.width, source.height);
  const width = source.width * base * scale, height = source.height * base * scale;
  x = Math.min(0, Math.max(SIZE - width, x));
  y = Math.min(0, Math.max(SIZE - height, y));
  context.fillStyle = "#000";
  context.fillRect(0, 0, SIZE, SIZE);
  context.imageSmoothingQuality = "high";
  context.drawImage(source, x, y, width, height);
}

function zoomTo(next, centerX, centerY) {
  next = Math.min(6, Math.max(1, next));
  x = centerX - (centerX - x) * next / scale;
  y = centerY - (centerY - y) * next / scale;
  scale = next;
  zoom.value = next;
  draw();
}

function use(image) {
  // Riesige Fotos vorab verkleinern, sonst ruckelt das Verschieben.
  const shrink = Math.min(1, 2048 / Math.max(image.naturalWidth, image.naturalHeight));
  source = document.createElement("canvas");
  source.width = Math.max(1, Math.round(image.naturalWidth * shrink));
  source.height = Math.max(1, Math.round(image.naturalHeight * shrink));
  const small = source.getContext("2d");
  small.imageSmoothingQuality = "high";
  small.drawImage(image, 0, 0, source.width, source.height);
  const base = SIZE / Math.min(source.width, source.height);
  scale = 1;
  zoom.value = 1;
  x = (SIZE - source.width * base) / 2;
  y = (SIZE - source.height * base) / 2;
  byId("editor").hidden = false;
  byId("pickLabel").textContent = "Anderes Foto wählen";
  byId("pickLabel").classList.remove("main");
  draw();
}

function load(event) {
  const file = event.target.files[0];
  event.target.value = "";
  if (!file) return;
  say("Foto wird geladen …");
  const url = URL.createObjectURL(file), image = new Image();
  image.onload = () => { use(image); URL.revokeObjectURL(url); say(""); };
  image.onerror = () => {
    URL.revokeObjectURL(url);
    say("Dieses Foto kann der Browser nicht öffnen. Bitte ein anderes wählen.", "bad");
  };
  image.src = url;
}
byId("pick").addEventListener("change", load);
byId("shoot").addEventListener("change", load);

function local(event) {
  const box = canvas.getBoundingClientRect();
  return { x: (event.clientX - box.left) * SIZE / box.width, y: (event.clientY - box.top) * SIZE / box.height };
}
canvas.addEventListener("pointerdown", event => {
  canvas.setPointerCapture(event.pointerId);
  pointers.set(event.pointerId, local(event));
});
canvas.addEventListener("pointermove", event => {
  const before = pointers.get(event.pointerId);
  if (!before) return;
  const now = local(event);
  const other = [...pointers].find(entry => entry[0] !== event.pointerId);
  pointers.set(event.pointerId, now);
  if (!other) {
    x += now.x - before.x;
    y += now.y - before.y;
    draw();
    return;
  }
  const fixed = other[1];
  const was = Math.hypot(before.x - fixed.x, before.y - fixed.y);
  const is = Math.hypot(now.x - fixed.x, now.y - fixed.y);
  x += (now.x - before.x) / 2;
  y += (now.y - before.y) / 2;
  zoomTo(was > 0 ? scale * is / was : scale, (now.x + fixed.x) / 2, (now.y + fixed.y) / 2);
});
for (const type of ["pointerup", "pointercancel"]) {
  canvas.addEventListener(type, event => pointers.delete(event.pointerId));
}
canvas.addEventListener("wheel", event => {
  event.preventDefault();
  const at = local(event);
  zoomTo(scale * (event.deltaY < 0 ? 1.1 : 1 / 1.1), at.x, at.y);
}, { passive: false });
zoom.addEventListener("input", () => zoomTo(Number(zoom.value), SIZE / 2, SIZE / 2));

const LOST = "Keine Verbindung zum Fernseher. Ist der Bildschirm dort noch offen? Dann den QR-Code neu scannen.";
send.addEventListener("click", () => {
  send.disabled = true;
  say("Wird gesendet …");
  const failed = text => { send.disabled = false; say(text, "bad"); };
  canvas.toBlob(blob => {
    if (!blob) return failed("Das Foto ließ sich nicht vorbereiten.");
    const request = new XMLHttpRequest();
    request.open("POST", location.pathname);
    request.setRequestHeader("Content-Type", "image/jpeg");
    request.timeout = 30000;
    request.onload = () => {
      if (request.status !== 200) return failed(request.responseText || LOST);
      send.disabled = false;
      say(request.responseText, "good");
    };
    request.onerror = request.ontimeout = () => failed(LOST);
    request.send(blob);
  }, "image/jpeg", 0.9);
});
</script>
</body>
</html>
""".trimIndent().toByteArray(Charsets.UTF_8)
