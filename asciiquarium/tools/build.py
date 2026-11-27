#!/usr/bin/env python3
"""Inline src/assets/*.webp + credits.json into src/template.html -> photoquarium.html (single file)."""
import base64, json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "src")
ASSETS = os.path.join(SRC, "assets")


def main():
    tpl = open(os.path.join(SRC, "template.html"), encoding="utf-8").read()
    credits = json.load(open(os.path.join(ASSETS, "credits.json"), encoding="utf-8"))
    sprites = {}
    for fn in sorted(os.listdir(ASSETS)):
        if fn.endswith(".webp"):
            key = fn[:-5]
            b64 = base64.b64encode(open(os.path.join(ASSETS, fn), "rb").read()).decode()
            sprites[key] = "data:image/webp;base64," + b64
    credits = {k: v for k, v in credits.items() if k in sprites}
    comment = "\n".join(f"  {k}: \"{c['title']}\" by {c['author'] or 'unknown'} ({c['license']}) {c['url']}"
                        for k, c in credits.items()).replace("--", "- -")
    sprite_js = "{\n" + ",\n".join(f'  "{k}": "{v}"' for k, v in sprites.items()) + "\n}"
    out = (tpl.replace("@@CREDITS_COMMENT@@", comment)
              .replace("/*@@SPRITES@@*/{}", sprite_js)
              .replace("/*@@CREDITS@@*/{}", json.dumps(credits, ensure_ascii=False, indent=1)))
    dst = os.path.join(ROOT, "photoquarium.html")
    open(dst, "w", encoding="utf-8").write(out)
    print(f"wrote {dst}: {len(sprites)} sprites, {os.path.getsize(dst) / 1e6:.2f} MB")


if __name__ == "__main__":
    sys.exit(main())
