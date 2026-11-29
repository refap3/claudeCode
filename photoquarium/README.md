# Photoquarium

A photoreal take on [asciiquarium](https://robobunny.com/projects/asciiquarium/html/): the same cast of fish, sharks, whales, ships, ducks and sea monsters, but drawn with real photographs cut out of Wikimedia Commons images and animated on WebGL.

Everything lives in **one self-contained HTML file** (`photoquarium.html`, about 1.1 MB with 29 photo sprites): no network, no server, no build needed to run it.

## Run

```bash
./photoquarium               # 1280x720 minimal Chrome app window, resizable
./photoquarium 1800x500      # any size, e.g. a wide strip under a monitor
./photoquarium --kiosk       # true borderless fullscreen (quit with q / Cmd-Q)
./photoquarium --fullscreen  # fullscreen, Esc/double-click to leave
```

The launcher starts Chrome with `--app=file://…/photoquarium.html` and its own profile (`~/.photoquarium-chrome`). The separate profile lets the window size apply, lets sound start without a click, and keeps your main profile untouched. A plain `file://` open in any WebGL2 browser works too.

### Windows

```bat
photoquarium.cmd                   :: 1280x720 app window (Chrome, or Edge if Chrome is missing)
photoquarium.cmd 1800x500         :: custom size
photoquarium.cmd --kiosk           :: borderless fullscreen (quit with q / Alt+F4)
```

Double-click `photoquarium.cmd` in Explorer, or run it from cmd/PowerShell. It finds Chrome or Edge on its own and uses its own profile (`%LOCALAPPDATA%\photoquarium-browser`). Double-clicking `photoquarium.html` opens it in your default browser instead.

**Why there is still a thin title bar:** Chrome cannot open a truly frameless window from a local HTML file. `--app` gives the most minimal window you can get; `--kiosk` is frameless but fullscreen only.

### iPad / iPhone

`ipad.html` is the same tank with touch controls: tap to drop food, tap to show ⚙, and the settings panel gets buttons for every visitor plus Pause and Fullscreen. With GitHub Pages enabled on this repo, open `https://refap3.github.io/claudeCode/photoquarium/ipad.html` in Safari and use **Share → Add to Home Screen**; launched from the icon it runs fullscreen without browser bars. Regenerate it after a rebuild with `python3 tools/ipad_patch.py photoquarium.html ipad.html`.

## Controls

| Input | Action |
|---|---|
| click | drop food; nearby fish swim over and eat it |
| double-click | toggle fullscreen |
| `p` / space | pause |
| `r` | redraw the tank |
| `m` | switch scene: **classic** (ocean: ship, ducks, swan, whale, sub, sea monster, castle, kelp) ⇄ **reef** (corals, anemone, turtle, manta, moray, more jellies) |
| `t` | time of day: auto (follows your clock) → day → dusk → night |
| `a` | sound on/off (synthesized water hum, bubbles, gulps, whale spouts) |
| `o` | settings panel (also the ⚙ button that appears when you move the mouse) |
| `c` | photo credits |
| `h` / `?` | key help |
| `q` | quit (closes the app window) |
| `f` | add fish |
| `s` `w` `b` `u` `d` `n` `k` | shark, whale, ship (boat), submarine, ducks, swan, sea monster |
| `j` `e` `y` `g` | jellyfish, moray eel, manta ray, sea turtle |

Settings (scene, time of day, fish count, speed, how often visitors appear, sound, volume, quality, FPS meter) are saved in the browser's localStorage.

## What it does

- **Swimming:** each photo is drawn on a subdivided mesh. A vertex shader sends a body wave toward the tail and foreshortens the tail fin, so fish flex instead of sliding like cardboard. Mantas flap, jellyfish pulse their bells and trail tentacles, and kelp, sea fans and anemones sway from their base.
- **Behaviour:** small species school (boids); larger fish wander alone; clownfish stay near their anemone. Fish turn around with a squash-flip, chase food, and scatter from sharks. The shark hunts the nearest fish ahead and gulps it in a bubble burst (no gore); lost fish are replaced from the edges.
- **Water:** procedural depth gradient, god rays, animated caustics on the water, the sand and the creatures, colour absorption with depth, depth-of-field blur and fog for distant fish, marine snow, and a moving surface line with sky above it.
- **Day/night:** lighting follows the local clock. Dusk turns the sky orange; at night the water goes dark, the moon and stars appear, more jellyfish arrive and glow, and fast fish leave bioluminescent sparks.
- **Surface traffic:** the ship, ducks and swan bob and roll on the surface, with their underwater parts tinted by the water. The whale blows spouts.

## Rebuilding

The single file is generated from sources:

```
src/template.html     engine (HTML/CSS/JS/GLSL) with @@ placeholders
src/assets/*.webp     cut-out sprites, all facing right
src/assets/credits.json
tools/build.py        inlines sprites + credits -> photoquarium.html
tools/search.py       Wikimedia Commons search -> contact sheets for picking photos
tools/process.py      background removal (rembg / BiRefNet) or luminance key -> trimmed WebP
tools/picks.json      which candidate photo became which sprite, plus cut-out settings
```

```bash
python3 tools/build.py                     # after editing template.html or assets
```

To replace a sprite: run `search.py` to get a contact sheet, choose a candidate, add it to `picks.json`, and run `process.py` (needs a venv with `rembg[cpu] pillow requests`; Python 3.12 works, while the 3.10 scipy wheel is broken on current macOS). Then copy the WebP and `credits.json` into `src/assets/` and rebuild. Wikimedia rate-limits image downloads hard (HTTP 429 with a 10-minute Retry-After), so fetch slowly.

## Credits

All photos come from Wikimedia Commons under CC0, public domain, CC BY or CC BY-SA. The full list, with authors, licences and source links, is in the app (`c`), in an HTML comment at the top of `photoquarium.html`, and in `src/assets/credits.json`. The cut-outs of CC BY-SA photos are shared under the same licence.

Inspired by asciiquarium by Kirk Baucom (GPL). No code or art from it is used.
