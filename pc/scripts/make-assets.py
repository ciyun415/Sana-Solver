#!/usr/bin/env python3
"""產生 src/assets/icon.png（程式圖示）與 src/assets/selftest.png（OCR 自我測試圖）。
只需在改圖時重跑：python3 scripts/make-assets.py（需要 Pillow 與 Noto Sans CJK 字型）
"""
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "assets")
os.makedirs(ROOT, exist_ok=True)
CJK = "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"


def font(size):
    return ImageFont.truetype(CJK, size)


# --- icon.png：粉色圓角底 + 白雲朵 + 1A2B ---
icon = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
d = ImageDraw.Draw(icon)
d.rounded_rectangle([8, 8, 504, 504], radius=96, fill=(247, 168, 196, 255))
# 雲朵（幾個圓 + 底矩形）
for (x, y, r) in [(170, 210, 78), (256, 165, 98), (342, 210, 78)]:
    d.ellipse([x - r, y - r, x + r, y + r], fill=(255, 255, 255, 255))
d.rounded_rectangle([110, 200, 402, 292], radius=46, fill=(255, 255, 255, 255))
# 眼睛與嘴
d.ellipse([218, 215, 238, 245], fill=(90, 60, 90, 255))
d.ellipse([274, 215, 294, 245], fill=(90, 60, 90, 255))
d.arc([238, 232, 274, 262], start=15, end=165, fill=(90, 60, 90, 255), width=7)
# 腮紅
d.ellipse([168, 238, 208, 262], fill=(252, 196, 214, 255))
d.ellipse([304, 238, 344, 262], fill=(252, 196, 214, 255))
text = "1A2B"
f = font(104)
box = d.textbbox((0, 0), text, font=f)
d.text(((512 - (box[2] - box[0])) / 2 - box[0], 330), text, font=f, fill=(255, 255, 255, 255))
icon.save(os.path.join(ROOT, "icon.png"))

# --- selftest.png：模擬第五人格破譯記錄表格 + xAyB + 干擾文字 ---
img = Image.new("RGB", (900, 760), (24, 24, 32))
d = ImageDraw.Draw(img)
title_f = font(52)
row_f = font(56)
small_f = font(40)
d.text((60, 40), "破譯記錄", font=title_f, fill=(240, 240, 245))
d.text((430, 40), "○", font=title_f, fill=(240, 240, 245))
d.text((560, 40), "△", font=title_f, fill=(240, 240, 245))
rows = [("1", "012", "1", "0"), ("2", "345", "0", "1"),
        ("3", "678", "0", "1"), ("4", "651", "0", "2")]
for i, (seq, guess, a, b) in enumerate(rows):
    y = 140 + i * 100
    d.text((60, y), seq, font=row_f, fill=(200, 200, 210))
    d.text((170, y), guess, font=row_f, fill=(255, 255, 255))
    d.text((440, y), a, font=row_f, fill=(255, 255, 255))
    d.text((570, y), b, font=row_f, fill=(255, 255, 255))
d.text((60, 560), "123 → 0A1B", font=row_f, fill=(255, 255, 255))
d.text((60, 660), "02:31   6/10", font=small_f, fill=(160, 160, 170))
img.save(os.path.join(ROOT, "selftest.png"))
print("assets written to", ROOT)
