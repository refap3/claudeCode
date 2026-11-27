"""Search Wikimedia Commons for candidate photos, download thumbs, build contact sheets.
usage: search.py <outdir> <key> "<query>" [limit]
"""
import sys, json, os, re, io, requests
from PIL import Image, ImageDraw

API = "https://commons.wikimedia.org/w/api.php"
UA = {"User-Agent": "photoquarium-builder/0.1 (personal project)"}
OK_LIC = re.compile(r"^(cc0|public domain|pd|cc by(-sa)? [0-9.]+|cc-by(-sa)?-[0-9.]+|cc by(-sa)?)", re.I)

def strip(h):
    return re.sub(r"<[^>]+>", "", h or "").strip()

def main():
    out, key, q = sys.argv[1], sys.argv[2], sys.argv[3]
    limit = int(sys.argv[4]) if len(sys.argv) > 4 else 12
    d = os.path.join(out, key); os.makedirs(d, exist_ok=True)
    import time
    for attempt in range(5):
        rq = requests.get(API, headers=UA, params=dict(
        action="query", format="json", generator="search", gsrnamespace=6,
        gsrsearch=q + " filetype:bitmap", gsrlimit=limit, prop="imageinfo",
        iiprop="url|size|extmetadata|mime", iiurlwidth=800))
        if rq.status_code == 200 and rq.text.startswith("{"): break
        time.sleep(3 + attempt * 3)
    r = rq.json()
    pages = sorted(r.get("query", {}).get("pages", {}).values(), key=lambda p: p.get("index", 0))
    meta = []
    for p in pages:
        ii = p["imageinfo"][0]; em = ii.get("extmetadata", {})
        lic = strip(em.get("LicenseShortName", {}).get("value"))
        if not OK_LIC.match(lic) or ii["mime"] not in ("image/jpeg", "image/png", "image/webp"):
            continue
        meta.append(dict(title=p["title"], lic=lic, artist=strip(em.get("Artist", {}).get("value"))[:80],
                         page=ii["descriptionurl"], thumb=ii["thumburl"], w=ii["width"], h=ii["height"]))
    tiles = []
    for i, m in enumerate(meta):
        fn = os.path.join(d, f"{i:02d}.jpg")
        if not os.path.exists(fn):
            try:
                import time
                for attempt in range(6):
                    rr = requests.get(m["thumb"], headers=UA, timeout=30)
                    if rr.status_code == 200: break
                    time.sleep(2 + attempt * 3)
                Image.open(io.BytesIO(rr.content)).convert("RGB").save(fn, quality=88)
                time.sleep(1.5)
            except Exception as e:
                print("fail", m["title"], e); continue
        m["file"] = fn
        im = Image.open(fn); im.thumbnail((300, 220))
        t = Image.new("RGB", (300, 240), "white"); t.paste(im, (0, 0))
        ImageDraw.Draw(t).text((4, 224), f"{i:02d} {m['lic'][:14]} {m['w']}x{m['h']}", fill="black")
        tiles.append(t)
    json.dump(meta, open(os.path.join(d, "meta.json"), "w"), indent=1)
    if tiles:
        cols = 6; rows = (len(tiles) + cols - 1) // cols
        sheet = Image.new("RGB", (cols * 300, rows * 240), "gray")
        for i, t in enumerate(tiles):
            sheet.paste(t, ((i % cols) * 300, (i // cols) * 240))
        sheet.save(os.path.join(out, f"sheet_{key}.jpg"), quality=80)
    print(key, len(meta))

main()
