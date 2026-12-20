"""Renders the UI font as a LibGDX BMFont (ui.fnt + ui.png) from Roboto (SIL OFL, see OFL.txt).

    python tools/fonts/generate_font.py

The glyphs are drawn at SIZE px and scaled down by the client (mip-mapped), so text stays sharp at any UI size.
Keep SIZE in sync with UiFont.UNIT (15 / SIZE) in ui/UiFont.kt.
"""
import os
from PIL import Image, ImageDraw, ImageFont

SIZE = 64
PAD = 3
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.normpath(os.path.join(HERE, '..', '..', 'game', 'android', 'src', 'main', 'assets', 'fonts'))
os.makedirs(OUT, exist_ok=True)

font = ImageFont.truetype(os.path.join(HERE, 'Roboto.ttf'), SIZE)
font.set_variation_by_axes([700, 100])          # axes are (Weight, Width): bold, normal width
chars = [chr(c) for c in range(32, 127)]
ascent, descent = font.getmetrics()
line_h = ascent + descent

W, H = 1024, 1024
atlas = Image.new('RGBA', (W, H), (255, 255, 255, 0))
x = y = PAD
row_h = 0
entries = []
for ch in chars:
    l, t, r, b = font.getbbox(ch, anchor='ls')           # relative to the baseline origin
    gw, gh = max(r - l, 0), max(b - t, 0)
    if x + gw + PAD > W:
        x, y, row_h = PAD, y + row_h + PAD, 0
    if gw and gh:
        mask = Image.new('L', (gw, gh), 0)
        ImageDraw.Draw(mask).text((-l, -t), ch, font=font, fill=255, anchor='ls')
        atlas.paste((255, 255, 255, 255), (x, y), mask)
    adv = round(font.getlength(ch))
    entries.append((ord(ch), x, y, gw, gh, l, ascent + t, adv))
    x += gw + PAD
    row_h = max(row_h, gh)

atlas.save(os.path.join(OUT, 'ui.png'))
with open(os.path.join(OUT, 'ui.fnt'), 'w', newline='\n') as f:
    f.write(f'info face="Roboto" size={SIZE} bold=1 italic=0 charset="" unicode=1 stretchH=100 smooth=1 aa=1 padding=0,0,0,0 spacing=0,0\n')
    f.write(f'common lineHeight={line_h} base={ascent} scaleW={W} scaleH={H} pages=1 packed=0\n')
    f.write('page id=0 file="ui.png"\n')
    f.write(f'chars count={len(entries)}\n')
    for cid, cx, cy, cw, chh, xo, yo, adv in entries:
        f.write(f'char id={cid} x={cx} y={cy} width={cw} height={chh} xoffset={xo} yoffset={yo} xadvance={adv} page=0 chnl=15\n')
print('wrote', OUT, len(entries), 'glyphs')
