# Matrix Rain (cmatrix in the browser)

A cmatrix-style digital rain with real depth: four layers of falling glyphs. The far layers are small, slow and soft-focused; the near ones are large, fast and sharp. White-hot heads bloom, and the trails flicker and glitch. It is one self-contained HTML file (`cmatrix.html`, about 30 KB) using WebGL2, with no network or build step.

## Run

```bash
./cmatrix               # 1280x720 minimal Chrome app window, resizable
./cmatrix 1920x400      # any size
./cmatrix --kiosk       # true borderless fullscreen (quit with q / Cmd-Q)
./cmatrix --fullscreen  # fullscreen
```

The launcher opens Chrome with `--app=file://…/cmatrix.html` and its own profile (`~/.cmatrix-chrome`), so the window size applies and your main profile stays untouched. Opening the file directly in any WebGL2 browser also works. Chrome `--app` windows keep a thin title bar; only `--kiosk` is frameless.

### Windows

```bat
cmatrix.cmd                   :: 1280x720 app window (Chrome, or Edge if Chrome is missing)
cmatrix.cmd 1920x400         :: custom size
cmatrix.cmd --kiosk           :: borderless fullscreen (quit with q / Alt+F4)
```

Double-click `cmatrix.cmd` in Explorer, or run it from cmd/PowerShell. It finds Chrome or Edge on its own and uses its own profile (`%LOCALAPPDATA%\cmatrix-browser`). Double-clicking `cmatrix.html` opens it in your default browser instead.

Note: this `./cmatrix` is a local launcher script. It does not replace the terminal `cmatrix` binary if you have one installed.

## Controls

| Key | Action |
|---|---|
| `p` / space | pause |
| `0`–`9` | speed (0 slowest), as in cmatrix |
| `!` `@` `#` `$` `%` `^` `&` | red, green, yellow, blue, magenta, cyan, white (cmatrix colour keys) |
| `*` | rainbow |
| `+` / `-` | density |
| `d` | 3D depth ⇄ flat single layer |
| `g` | glyph set: mirrored half-width katakana → Latin → binary → mixed |
| `b` | glow on/off |
| `r` | restart the rain |
| `o` | settings panel (also the ⚙ button shown on mouse move) |
| `h` / `?` | key help |
| `q` | quit (closes the app window) |
| click | rain burst in that column |
| double-click | fullscreen |

The settings panel also adjusts glyph size, glow strength, glitch rate and an FPS meter. Settings are saved in localStorage.

## How it works

- **Glyph atlas:** katakana (mirrored, as in the film), digits, symbols and Latin letters are drawn once into a 64 px-per-glyph canvas texture with mipmaps.
- **Streams:** each layer is a character grid. Every column carries asynchronous streams with their own speed and length. The head writes a new random glyph into each cell it enters, and the trail fades behind it. Background cells mutate at random, and some trail cells briefly flare.
- **Rendering:** all visible glyphs (~8–15k) are drawn in one instanced WebGL2 call with additive blending. Depth of field comes from a texture mip bias, so far layers sample blurrier mip levels and are slightly desaturated.
- **Post-processing:** two-level bloom (a half-resolution tight glow and an eighth-resolution wide glow), soft tone mapping, vignette, faint scanlines and film grain.

Inspired by [cmatrix](https://github.com/abishekvashok/cmatrix). No code from it is used.
