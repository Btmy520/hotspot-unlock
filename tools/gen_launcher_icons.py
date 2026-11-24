#!/usr/bin/env python3
"""Generate the launcher icon asset set for hotspot unlock.

The icon is split into the three layers Android/ColorOS actually ask for:

  background  -> drawable/ic_launcher_background.xml  (full bleed, extends on 1x2/2x1/2x2)
  foreground  -> mipmap-*/ic_launcher_foreground.png  (108dp canvas, subject centred, transparent)
  monochrome  -> mipmap-*/ic_launcher_monochrome.png   (flat silhouette, Android 13+ themed icons)

Layout rules (Android adaptive icon spec):
  canvas      108dp
  viewport     72dp   -> what the launcher mask keeps; everything outside is cropped
  safe circle  66dp   -> guaranteed visible for every mask shape

ColorOS 16 「灵感桌面」 can stretch an icon to 1x2 / 2x1 / 2x2 tiles.  System apps ship
per-ratio ART+ assets (recfg_1x2.png, recbg_2x2.png, ... in /data/oplus/uxicons/<pkg>/)
where the *background* is re-rendered for the wider aspect ratio while the *subject*
stays the size it is on the 1x1 tile.  A plain APK cannot ship those files, so the
launcher falls back to this adaptive icon: keep the subject centred and inside the
viewport, and keep the background free of baked corners/gradients that would tear.

Usage:
  tools/gen_launcher_icons.py                 # rewrite app/src/main/res assets
  tools/gen_launcher_icons.py --preview       # also render build/icon-preview/ratios.png
  tools/gen_launcher_icons.py --artplus       # also emit an ART+ pack for rooted devices
"""
from __future__ import annotations

import argparse
import os
import sys

try:
    from PIL import Image, ImageChops, ImageDraw, ImageFilter
except ImportError:  # pragma: no cover
    sys.exit("Pillow is required: pip install pillow")

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")
SRC = os.path.join(ROOT, "tools", "icon-src", "ic_launcher_art.png")
PREVIEW_DIR = os.path.join(ROOT, "build", "icon-preview")
ARTPLUS_DIR = os.path.join(ROOT, "build", "artplus")

DENSITIES = {
    "mdpi": 1.0,
    "hdpi": 1.5,
    "xhdpi": 2.0,
    "xxhdpi": 3.0,
    "xxxhdpi": 4.0,
}

CANVAS_DP = 108       # adaptive icon canvas
LEGACY_DP = 48        # pre-API-26 launcher icon
SUBJECT_DP = 76       # how wide the mascot is drawn on the 108dp canvas
FADE = 0.24           # fraction of the subject radius spent dissolving into the background

BG_TOP = (20, 33, 56)
BG_BOTTOM = (5, 8, 14)


def load_subject(path: str) -> Image.Image:
    """Key out the flat #050505 backdrop of the source art (luminance matte)."""
    im = Image.open(path).convert("RGB")
    w, h = im.size
    px = im.load()
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    op = out.load()
    floor = 0.02
    for y in range(h):
        for x in range(w):
            r, g, b = px[x, y]
            v = max(r, g, b) / 255.0
            if v <= floor:
                continue
            alpha = min(1.0, (v - floor) / (1.0 - floor))
            op[x, y] = (min(255, int(r / v)), min(255, int(g / v)), min(255, int(b / v)), int(alpha * 255))
    return out


def fit(subject: Image.Image, box_px: int) -> Image.Image:
    sw, sh = subject.size
    k = box_px / max(sw, sh)
    return subject.resize((max(1, round(sw * k)), max(1, round(sh * k))), Image.LANCZOS)


def fade_edges(layer: Image.Image, feather: float = FADE) -> Image.Image:
    """Elliptical alpha falloff: no hard photo edge survives any launcher mask."""
    w, h = layer.size
    mask = Image.new("L", (w, h), 0)
    d = ImageDraw.Draw(mask)
    inner = 1.0 - feather
    steps = 96
    for i in range(steps):                      # outer ring first, solid centre last
        r = 1.0 - i / (steps - 1)
        alpha = 255 if r <= inner else int(255 * (1 - (r - inner) / feather) ** 1.2)
        ew, eh = w * r, h * r
        d.ellipse([w / 2 - ew / 2, h / 2 - eh / 2, w / 2 + ew / 2, h / 2 + eh / 2], fill=alpha)
    mask = mask.filter(ImageFilter.GaussianBlur(max(1, w * 0.008)))
    layer.putalpha(ImageChops.multiply(layer.getchannel("A"), mask))
    return layer


def gradient(width: int, height: int) -> Image.Image:
    strip = Image.new("RGB", (1, max(1, height)), BG_TOP)
    d = ImageDraw.Draw(strip)
    for y in range(max(1, height)):
        t = y / max(1, height - 1)
        d.point((0, y), tuple(round(BG_TOP[i] + (BG_BOTTOM[i] - BG_TOP[i]) * t) for i in range(3)))
    return strip.resize((width, height), Image.BILINEAR)


def canvas(size: int, background: Image.Image | None = None) -> Image.Image:
    if background is None:
        return Image.new("RGBA", (size, size), (0, 0, 0, 0))
    return background.convert("RGBA")


def foreground_layer(size: int, subject: Image.Image) -> Image.Image:
    layer = canvas(size)
    art = fade_edges(fit(subject, round(SUBJECT_DP / CANVAS_DP * size)))
    layer.alpha_composite(art, ((size - art.size[0]) // 2, (size - art.size[1]) // 2))
    return layer


def monochrome_layer(size: int, subject: Image.Image) -> Image.Image:
    """Flat white silhouette (the launcher re-tints it); hard edges, no fade."""
    art = fit(subject, round(66 / CANVAS_DP * size))
    alpha = art.getchannel("A").point(lambda v: 255 if v > 96 else 0)
    alpha = alpha.filter(ImageFilter.MaxFilter(3))       # keep thin parts from vanishing
    layer = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    flat = Image.new("RGBA", art.size, (255, 255, 255, 255))
    flat.putalpha(alpha)
    layer.alpha_composite(flat, ((size - art.size[0]) // 2, (size - art.size[1]) // 2))
    return layer


def legacy_icon(size: int, subject: Image.Image, round_mask: bool) -> Image.Image:
    art = canvas(size, gradient(size, size))
    art.alpha_composite(foreground_layer(size, subject))
    if round_mask:
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size, size], fill=255)
        art.putalpha(mask)
    return art


def save(image: Image.Image, *parts: str) -> str:
    path = os.path.join(*parts)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    image.save(path)
    return path


def write_res(subject: Image.Image) -> None:
    for density, scale in DENSITIES.items():
        bg = f"mipmap-{density}"
        save(foreground_layer(round(CANVAS_DP * scale), subject), RES, bg, "ic_launcher_foreground.png")
        save(monochrome_layer(round(CANVAS_DP * scale), subject), RES, bg, "ic_launcher_monochrome.png")
        save(legacy_icon(round(LEGACY_DP * scale), subject, False), RES, bg, "ic_launcher.png")
        save(legacy_icon(round(LEGACY_DP * scale), subject, True), RES, bg, "ic_launcher_round.png")
    print(f"wrote res assets under {os.path.relpath(RES, ROOT)}")


# --- ART+ (root only): /data/oplus/uxicons/<pkg>/ ---------------------------------
ART_PLUS_SIZES = {
    "": (240, 240),            # 1x1
    "_1x2": (240, 820),        # tall tile
    "_2x1": (820, 240),        # wide tile
    "_2x2": (704, 704),        # 2x2 tile
}


def write_artplus(subject: Image.Image, package: str) -> None:
    out = os.path.join(ARTPLUS_DIR, package)
    os.makedirs(out, exist_ok=True)
    base_fg = foreground_layer(240, subject)
    mono = monochrome_layer(240, subject)
    for suffix, (w, h) in ART_PLUS_SIZES.items():
        # background: re-rendered for the tile aspect ratio (this is what grows)
        save(gradient(w, h), out, f"recbg{suffix}.png")
        # foreground + night + monochrome: subject keeps its 1x1 size, only re-centred
        fg = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        fg.alpha_composite(base_fg, ((w - 240) // 2, (h - 240) // 2))
        save(fg, out, f"recfg{suffix}.png")
        save(fg, out, f"rec_night{suffix}.png")
        m = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        m.alpha_composite(mono, ((w - 240) // 2, (h - 240) // 2))
        save(m, out, f"monochrome{suffix}.png")
    print(f"wrote ART+ package for {package} -> {os.path.relpath(out, ROOT)}")
    print("install on a rooted device:")
    print(f"  adb push {os.path.relpath(out, ROOT)} /data/local/tmp/artplus-{package}")
    print(f"  adb shell su -c 'mkdir -p /data/oplus/uxicons/{package} && "
          f"cp -f /data/local/tmp/artplus-{package}/*.png /data/oplus/uxicons/{package}/ && "
          f"chmod 0644 /data/oplus/uxicons/{package}/*.png && restorecon -RF /data/oplus/uxicons/{package}'")


# --- preview ----------------------------------------------------------------------
def squircle_mask(size: int, n: float = 4.0) -> Image.Image:
    import math
    mask = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(mask)
    pad = size * 0.02
    r, c = (size - 2 * pad) / 2, size / 2
    pts = []
    for i in range(720):
        t = 2 * math.pi * i / 720
        ct, st = math.cos(t), math.sin(t)
        pts.append((c + r * math.copysign(abs(ct) ** (2 / n), ct),
                    c + r * math.copysign(abs(st) ** (2 / n), st)))
    d.polygon(pts, fill=255)
    return mask


def render_preview(subject: Image.Image) -> str:
    cell = 300
    ratios = [("1x1", 1, 1), ("1x2", 1, 2), ("2x1", 2, 1), ("2x2", 2, 2)]
    fg = foreground_layer(108 * 3, subject)
    fg_cell = fg.resize((cell, cell), Image.LANCZOS)
    sheet_w = sum(cell * c + 16 for _, c, _ in ratios) + 16
    sheet_h = cell * 3 + 40
    sheet = Image.new("RGB", (sheet_w, sheet_h), (18, 18, 22))
    x = 16
    for name, cols, rows in ratios:
        w, h = cell * cols, cell * rows
        tile = gradient(w, h).convert("RGBA")
        tile.alpha_composite(fg_cell, ((w - cell) // 2, (h - cell) // 2))
        mask = Image.new("L", (w, h), 0)
        ImageDraw.Draw(mask).rounded_rectangle([4, 4, w - 5, h - 5], radius=cell * 0.22, fill=255)
        tile.putalpha(mask)
        board = Image.new("RGBA", (w + 16, h + 16), (26, 28, 34, 255))
        board.alpha_composite(tile, (8, 8))
        sheet.paste(board.convert("RGB"), (x, 8 + (cell * 2 - h) // 2))
        x += w + 16
    # 1x1 under the three mask shapes ColorOS offers
    y = cell * 2 + 32
    x = 16
    for name, mask in (("circle", None), ("squircle", squircle_mask(cell * 2)), ("roundrect", None)):
        tile = gradient(cell, cell).convert("RGBA")
        tile.alpha_composite(fg_cell, (0, 0))
        if name == "circle":
            m = Image.new("L", (cell, cell), 0)
            ImageDraw.Draw(m).ellipse([2, 2, cell - 3, cell - 3], fill=255)
        elif name == "roundrect":
            m = Image.new("L", (cell, cell), 0)
            ImageDraw.Draw(m).rounded_rectangle([2, 2, cell - 3, cell - 3], radius=cell * 0.22, fill=255)
        else:
            m = mask.resize((cell, cell), Image.LANCZOS)
        tile.putalpha(m)
        board = Image.new("RGBA", (cell + 16, cell + 16), (26, 28, 34, 255))
        board.alpha_composite(tile, (8, 8))
        sheet.paste(board.convert("RGB"), (x, y))
        x += cell + 16
    path = save(sheet, PREVIEW_DIR, "ratios.png")
    print(f"preview -> {os.path.relpath(path, ROOT)}")
    return path


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--preview", action="store_true", help="render the 1x1/1x2/2x1/2x2 mock-up")
    ap.add_argument("--artplus", action="store_true", help="emit an ART+ pack for rooted devices")
    ap.add_argument("--package", default="com.btmy.wifi7hotspot", help="package name for --artplus")
    ap.add_argument("--source", default=SRC, help="source artwork")
    args = ap.parse_args()

    if not os.path.isfile(args.source):
        sys.exit(f"source artwork missing: {args.source}")
    subject = load_subject(args.source)
    write_res(subject)
    if args.preview:
        render_preview(subject)
    if args.artplus:
        write_artplus(subject, args.package)


if __name__ == "__main__":
    main()
