"""Cut out chosen candidate photos -> trimmed RGBA WebP sprites + credits.json.
usage: process.py <cand_dir> <out_dir> <picks.json> [only_key]
picks.json: {key: {"src": "clown/10", "method": "rembg|luma", "flip": bool,
                   "crop": [l,t,r,b] fractions (optional), "max": px, "model": "isnet-general-use"}}
"""
import sys, json, os, io, time, requests
import numpy as np
from PIL import Image, ImageFilter

UA = {"User-Agent": "photoquarium-builder/0.1 (personal project)"}
API = "https://commons.wikimedia.org/w/api.php"
_sessions = {}

def fetch_big(title, cache_dir, width=1280):
    fn = os.path.join(cache_dir, "big_" + "".join(ch if ch.isalnum() else "_" for ch in title)[:120] + ".jpg")
    if os.path.exists(fn):
        return Image.open(fn)
    for attempt in range(6):
        r = requests.get(API, headers=UA, params=dict(action="query", format="json", titles=title,
                         prop="imageinfo", iiprop="url", iiurlwidth=width))
        if r.status_code == 200 and r.text.startswith("{"):
            break
        time.sleep(3 + attempt * 3)
    page = next(iter(r.json()["query"]["pages"].values()))
    url = page["imageinfo"][0]["url"]
    for attempt in range(8):
        rr = requests.get(url, headers=UA, timeout=60)
        if rr.status_code == 200:
            break
        ra = int(rr.headers.get("retry-after", "0") or 0)
        print("  http", rr.status_code, "retry-after", ra, url[-50:], flush=True)
        time.sleep(max(ra + 5, 3 + attempt * 4))
    im = Image.open(io.BytesIO(rr.content)).convert("RGB")
    im.thumbnail((width, width), Image.LANCZOS)
    im.save(fn, quality=93)
    return im

def cut_rembg(im, model):
    from rembg import remove, new_session
    if model not in _sessions:
        _sessions[model] = new_session(model)
    out = remove(im, session=_sessions[model], post_process_mask=True)
    a = np.asarray(out).astype(np.float32)
    # tighten fringe: shrink alpha slightly, keep soft edge
    alpha = Image.fromarray(a[..., 3].astype(np.uint8)).filter(ImageFilter.MinFilter(3)).filter(ImageFilter.GaussianBlur(0.8))
    a[..., 3] = np.asarray(alpha).astype(np.float32)
    return a

def cut_luma(im, lo, hi):
    a = np.asarray(im).astype(np.float32)
    lum = a.max(axis=2)
    alpha = np.clip((lum - lo) / (hi - lo), 0, 1)
    rgb = a / np.maximum(alpha[..., None], 1e-3)  # un-composite from black
    rgb = np.clip(rgb, 0, 255)
    return np.dstack([rgb, alpha * 255])

def keep_main(a, frac=0.12):
    from scipy import ndimage
    m = a[..., 3] > 40
    lab, n = ndimage.label(m)
    if n <= 1:
        return a
    sizes = ndimage.sum(m, lab, range(1, n + 1))
    keep = np.isin(lab, [i + 1 for i, s in enumerate(sizes) if s >= sizes.max() * frac])
    keep = ndimage.binary_dilation(keep, iterations=3)
    a[..., 3] *= keep
    return a

def trim(a, pad=4):
    ys, xs = np.where(a[..., 3] > 8)
    y0, y1, x0, x1 = max(ys.min() - pad, 0), min(ys.max() + pad, a.shape[0]), max(xs.min() - pad, 0), min(xs.max() + pad, a.shape[1])
    return a[y0:y1, x0:x1]

def main():
    cand, out, picks = sys.argv[1], sys.argv[2], json.load(open(sys.argv[3]))
    only = sys.argv[4].split(",") if len(sys.argv) > 4 else None
    os.makedirs(out, exist_ok=True)
    credits_fn = os.path.join(out, "credits.json")
    credits = json.load(open(credits_fn)) if os.path.exists(credits_fn) else {}
    cache = os.path.join(cand, "_big"); os.makedirs(cache, exist_ok=True)
    for key, p in picks.items():
        if only and key not in only:
            continue
        d, idx = p["src"].split("/")
        meta = [m for m in json.load(open(os.path.join(cand, d, "meta.json"))) if m.get("file", "").endswith(f"/{idx}.jpg")][0]
        if p.get("local") or (p.get("max", 512) <= 480 and not p.get("big")):
            im = Image.open(meta["file"]).convert("RGB")
        else:
            im = fetch_big(meta["title"], cache, p.get("fetch", 1280))
            time.sleep(2)
        if "crop" in p:
            l, t, r, b = p["crop"]; W, H = im.size
            im = im.crop((int(l * W), int(t * H), int(r * W), int(b * H)))
        if p.get("method", "rembg") == "luma":
            a = cut_luma(im, p.get("lo", 18), p.get("hi", 120))
        else:
            a = cut_rembg(im, p.get("model", "isnet-general-use"))
        if not p.get("multi"):
            a = keep_main(a)
        a = trim(a)
        img = Image.fromarray(a.astype(np.uint8), "RGBA")
        if p.get("flip"):
            img = img.transpose(Image.FLIP_LEFT_RIGHT)
        if p.get("rot"):
            img = img.rotate(p["rot"], expand=True, resample=Image.BICUBIC)
        img.thumbnail((p.get("max", 512), p.get("max", 512)), Image.LANCZOS)
        fn = os.path.join(out, key + ".webp")
        img.save(fn, "WEBP", quality=p.get("q", 82), method=6)
        credits[key] = dict(title=meta["title"].replace("File:", ""), author=meta["artist"], license=meta["lic"], url=meta["page"])
        print(key, img.size, os.path.getsize(fn) // 1024, "KB")
    json.dump(credits, open(credits_fn, "w"), indent=1)
    # preview sheet on water-blue
    files = sorted(f for f in os.listdir(out) if f.endswith(".webp"))
    tiles = []
    for f in files:
        im = Image.open(os.path.join(out, f)); im.thumbnail((280, 200))
        t = Image.new("RGBA", (300, 220), (20, 70, 110, 255)); t.alpha_composite(im, ((300 - im.width) // 2, (220 - im.height) // 2))
        tiles.append((f, t))
    cols = 6; rows = (len(tiles) + cols - 1) // cols
    sheet = Image.new("RGBA", (cols * 300, rows * 220), (0, 0, 0, 255))
    from PIL import ImageDraw
    for i, (f, t) in enumerate(tiles):
        ImageDraw.Draw(t).text((4, 4), f, fill="white")
        sheet.paste(t, ((i % cols) * 300, (i // cols) * 220))
    sheet.convert("RGB").save(os.path.join(cand, "preview.jpg"), quality=85)

main()
