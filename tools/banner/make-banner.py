# Draws the Android TV banner in the app icon's style: python3 make-banner.py 320 180 app/src/main/res/drawable-xhdpi/banner.png
# (and 1280 720 fastlane/metadata/android/en-US/images/tvBanner.png). Needs Pillow and the Inter font.
import sys, math
from PIL import Image, ImageDraw, ImageFont, ImageFilter
def banner(W, H, out):
    S = 4
    w, h = W*S, H*S
    img = Image.new("RGB", (w, h))
    px = img.load()
    # Diagonal gradient between the icon's red and the app's deeper accent
    c1, c2 = (0xC6,0x28,0x28), (0x8E,0x24,0x20)
    d = ImageDraw.Draw(img)
    for x in range(w):
        t = x / (w-1)
        col = tuple(int(c1[i]+(c2[i]-c1[i])*t) for i in range(3))
        d.line([(x,0),(x,h)], fill=col)
    # Soft maroon waves along the bottom, like ripples spreading from the epicentre
    over = Image.new("RGBA", (w, h), (0,0,0,0))
    od = ImageDraw.Draw(over)
    for k, (amp, base, alpha) in enumerate([(0.06, 0.80, 60), (0.05, 0.88, 80), (0.04, 0.95, 100)]):
        pts = [(x, h*base + h*amp*math.sin(2*math.pi*(x/w*1.3 + k*0.23))) for x in range(0, w+8, 8)]
        od.polygon(pts + [(w, h), (0, h)], fill=(0x5A,0x10,0x10,alpha))
    img = Image.alpha_composite(img.convert("RGBA"), over)
    d = ImageDraw.Draw(img)
    # The seismograph glyph from the launcher icon (24-unit path), scaled
    poly = [(1,13),(5,13),(7,7),(10,19),(13,3),(16,17),(18,13),(23,13),(23,15),(19.2,15),(15.8,21.8),(13,9.2),(10,23),(7,11.4),(6.4,15),(1,15)]
    g = h*0.56/20   # glyph about 56% of the height (rows 3..23)
    gx, gy = w*0.075, h/2 - 13*g
    d.polygon([(gx+x*g, gy+y*g) for x,y in poly], fill=(255,255,255,255))
    font = ImageFont.truetype("/usr/share/fonts/opentype/inter/Inter-Bold.otf", int(h*0.25))
    text = "EarthPing"
    tx = gx + 24*g + w*0.04
    bbox = d.textbbox((0,0), text, font=font)
    maxw = w - tx - w*0.06
    if bbox[2]-bbox[0] > maxw:
        font = ImageFont.truetype("/usr/share/fonts/opentype/inter/Inter-Bold.otf", int(h*0.25*maxw/(bbox[2]-bbox[0])))
        bbox = d.textbbox((0,0), text, font=font)
    ty = h/2 - (bbox[1]+bbox[3])/2
    d.text((tx, ty), text, font=font, fill=(255,255,255,255))
    img = img.convert("RGB").resize((W, H), Image.LANCZOS)
    img.save(out, optimize=True)
banner(int(sys.argv[1]), int(sys.argv[2]), sys.argv[3])
