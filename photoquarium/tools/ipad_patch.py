"""Make ipad.html: photoquarium.html plus touch controls (visitor buttons, pause,
fullscreen, tap shows the gear) and home-screen web-app meta tags.

Usage: python3 tools/ipad_patch.py photoquarium.html ipad.html
"""
import sys, pathlib

src, dst = map(pathlib.Path, sys.argv[1:3])
h = src.read_text(encoding="utf-8")

def sub(old, new):
    global h
    assert h.count(old) == 1, old
    h = h.replace(old, new)

# Home-screen / fullscreen friendliness
sub('<meta name="viewport" content="width=device-width,initial-scale=1">',
    '<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">\n'
    '<meta name="apple-mobile-web-app-capable" content="yes">\n'
    '<meta name="mobile-web-app-capable" content="yes">\n'
    '<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">\n'
    '<meta name="apple-mobile-web-app-title" content="Photoquarium">')

sub('</style>',
    '  html, body { touch-action: manipulation; -webkit-user-select: none; user-select: none; -webkit-tap-highlight-color: transparent; }\n'
    '  .ipad-add { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 10px; }\n'
    '  .ipad-add button { flex: 1 0 auto; background: rgba(255,255,255,.06); border: 1px solid var(--line); color: var(--panel-fg); border-radius: 7px; padding: 7px 10px; font: inherit; cursor: pointer; }\n'
    '</style>')

# Touch-friendly buttons: visitors, pause, fullscreen
keys = [("f", "Fish"), ("s", "Shark"), ("w", "Whale"), ("b", "Ship"), ("u", "Sub"), ("d", "Ducks"),
        ("n", "Swan"), ("k", "Monster"), ("j", "Jelly"), ("e", "Eel"), ("y", "Manta"), ("g", "Turtle")]
btns = "".join(f'<button data-k="{k}">{n}</button>' for k, n in keys)
sub('<div class="btns"><button id="b-redraw">',
    f'<div class="row"><label>Add</label></div><div class="ipad-add">{btns}</div>\n'
    '  <div class="ipad-add"><button data-k="p">Pause</button><button id="b-fs">Fullscreen</button></div>\n'
    '  <div class="btns"><button id="b-redraw">')

sub('</body>', '''<script>
(function () {
  function key(k) { window.dispatchEvent(new KeyboardEvent("keydown", { key: k })); }
  document.querySelectorAll("[data-k]").forEach(function (b) {
    b.addEventListener("click", function (ev) { ev.stopPropagation(); key(b.dataset.k); });
  });
  function fs() {
    var d = document, el = d.documentElement;
    if (d.fullscreenElement || d.webkitFullscreenElement) (d.exitFullscreen || d.webkitExitFullscreen).call(d);
    else { var r = el.requestFullscreen || el.webkitRequestFullscreen; if (r) { var p = r.call(el); if (p && p.catch) p.catch(function () {}); } }
  }
  var fb = document.getElementById("b-fs");
  if (fb) fb.addEventListener("click", function (ev) { ev.stopPropagation(); fs(); });
  // Taps show the gear button the same way mouse movement does
  window.addEventListener("touchstart", function () { window.dispatchEvent(new MouseEvent("mousemove")); }, { passive: true });
  window.dispatchEvent(new MouseEvent("mousemove"));
})();
</script>
</body>''')

dst.write_text(h, encoding="utf-8")
print("ok", len(h))
