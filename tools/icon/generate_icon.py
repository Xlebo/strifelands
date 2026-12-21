"""Strifelands app icon: a stone castle with two cannons behind a stack of gold coins, on a dusk-blue field.
Writes the Android adaptive icon (res/mipmap-*), a 512 px store logo (tools/icon/logo_512.png) and the desktop window icons.
Run: python tools/icon/generate_icon.py   (needs Pillow)"""
import os, math
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.join(os.path.dirname(__file__), '..', '..')
RES = os.path.join(ROOT, 'game', 'android', 'src', 'main', 'res')
S = 1024                                   # working size (the adaptive icon canvas is 108 dp; the safe zone is the middle 66 dp)

def lerp(a, b, t): return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))

def background():
    img = Image.new('RGB', (S, S))
    px = img.load()
    top, bot, glow = (38, 52, 112), (14, 20, 52), (96, 84, 170)
    for y in range(S):
        for x in range(S):
            c = lerp(top, bot, y / S)
            d = math.hypot(x - S * 0.5, y - S * 0.62) / (S * 0.55)
            c = lerp(c, glow, max(0.0, 1 - d) ** 2 * 0.55)
            px[x, y] = c
    return img

def foreground():
    k = 4                                  # supersampling
    W = S * k
    img = Image.new('RGBA', (W, W), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    def r(x0, y0, x1, y1): return [x0 * k, y0 * k, x1 * k, y1 * k]
    stone, stone_d, stone_l, roof = (176, 180, 196), (120, 126, 150), (212, 216, 228), (70, 92, 190)
    gold, gold_d, gold_l = (255, 204, 40), (186, 128, 14), (255, 240, 150)

    # soft shadow under everything
    sh = Image.new('RGBA', (W, W), (0, 0, 0, 0)); sd = ImageDraw.Draw(sh)
    sd.ellipse(r(300, 700, 724, 770), fill=(0, 0, 0, 120))
    img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(14 * k)))

    # keep: centre tower with three crenellations, a banner, two side towers
    def tower(x0, x1, top, bottom):
        d.rectangle(r(x0, top, x1, bottom), fill=stone)
        d.rectangle(r(x0, top, x0 + (x1 - x0) * 0.22, bottom), fill=stone_l)          # lit edge
        d.rectangle(r(x1 - (x1 - x0) * 0.24, top, x1, bottom), fill=stone_d)          # shaded edge
        w = (x1 - x0) / 5
        for i in (0, 2, 4):
            d.rectangle(r(x0 + i * w, top - 34, x0 + (i + 1) * w, top + 2), fill=stone)
        d.rectangle(r(x0 - 8, top + 24, x1 + 8, top + 40), fill=stone_d)                # ledge
    tower(330, 430, 440, 700)                                                          # left tower
    tower(594, 694, 440, 700)                                                          # right tower
    tower(420, 604, 330, 700)                                                          # keep
    # arched gate and slit windows
    d.rectangle(r(472, 560, 552, 700), fill=(48, 40, 72))
    d.ellipse(r(472, 520, 552, 600), fill=(48, 40, 72))
    for x in (360, 624): d.rectangle(r(x + 20, 500, x + 34, 560), fill=(48, 40, 72))
    d.rectangle(r(498, 396, 526, 440), fill=(48, 40, 72))
    # banner on the keep
    d.rectangle(r(509, 232, 515, 336), fill=stone_d)
    d.polygon([(515 * k, 238 * k), (606 * k, 262 * k), (515 * k, 290 * k)], fill=roof)
    d.ellipse(r(503, 222, 521, 240), fill=gold)

    # stack of gold coins in front (three coins, the top one with an embossed ring)
    def coin(cx, cy, rx, ry, thick):
        for i in range(thick, 0, -3):
            d.ellipse(r(cx - rx, cy - ry + i, cx + rx, cy + ry + i), fill=gold_d)
        d.ellipse(r(cx - rx, cy - ry, cx + rx, cy + ry), fill=gold)
        d.ellipse(r(cx - rx * 0.78, cy - ry * 0.78, cx + rx * 0.78, cy + ry * 0.78), outline=gold_d, width=int(6 * k))
        d.ellipse(r(cx - rx * 0.52, cy - ry * 0.62, cx + rx * 0.2, cy - ry * 0.12), fill=gold_l)
    coin(380, 770, 118, 38, 26)
    coin(644, 780, 118, 38, 26)
    coin(512, 742, 146, 46, 40)
    coin(512, 700, 146, 46, 40)
    return img.resize((S, S), Image.LANCZOS)

def save_all():
    bg, fg = background(), foreground()
    dens = {'mdpi': 108, 'hdpi': 162, 'xhdpi': 216, 'xxhdpi': 324, 'xxxhdpi': 432}
    for name, px in dens.items():
        d = os.path.join(RES, 'mipmap-' + name); os.makedirs(d, exist_ok=True)
        fg.resize((px, px), Image.LANCZOS).save(os.path.join(d, 'ic_launcher_foreground.png'))
        bg.resize((px, px), Image.LANCZOS).save(os.path.join(d, 'ic_launcher_background.png'))
    any_dir = os.path.join(RES, 'mipmap-anydpi-v26'); os.makedirs(any_dir, exist_ok=True)
    xml = ('<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
           '    <background android:drawable="@mipmap/ic_launcher_background"/>\n'
           '    <foreground android:drawable="@mipmap/ic_launcher_foreground"/>\n</adaptive-icon>\n')
    for n in ('ic_launcher.xml', 'ic_launcher_round.xml'):
        open(os.path.join(any_dir, n), 'w', newline='\n').write(xml)
    # store logo / preview: the same picture on a rounded square (the foreground is already inside the safe zone, so scale it up)
    logo = bg.convert('RGBA'); fgs = fg.resize((int(S * 1.45), int(S * 1.45)), Image.LANCZOS)
    logo.alpha_composite(fgs, ((S - fgs.width) // 2, (S - fgs.height) // 2 - 10))
    mask = Image.new('L', (S, S), 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.22), fill=255)
    out = Image.new('RGBA', (S, S), (0, 0, 0, 0)); out.paste(logo, (0, 0), mask)
    out.resize((512, 512), Image.LANCZOS).save(os.path.join(os.path.dirname(__file__), 'logo_512.png'))
    # desktop window icons (classpath resources of :game:desktop)
    ico = os.path.join(ROOT, 'game', 'desktop', 'src', 'main', 'resources', 'icons'); os.makedirs(ico, exist_ok=True)
    for px in (16, 32, 64, 128):
        out.resize((px, px), Image.LANCZOS).save(os.path.join(ico, 'icon_%d.png' % px))

if __name__ == '__main__':
    save_all()
    print('icon written to', RES)
