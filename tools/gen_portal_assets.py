#!/usr/bin/env python3
"""生成 0.11 古一风橙金传送门动画贴图（16 帧，64x64 每帧，纵向拼成 64x1024）。"""
import json
import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "src/main/resources/assets/ai_items"
TEX = RES / "textures/item/portal_ring.png"
MCMETA = RES / "textures/item/portal_ring.png.mcmeta"

FRAMES = 16
SIZE = 64
SUPER = 4
W = SIZE * SUPER


def draw_frame(t):
    img = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    cx = cy = W / 2
    phase = 2 * math.pi * t / FRAMES

    # 中央微弱能量涡流
    for arm in range(3):
        pts = []
        for i in range(30):
            f = i / 29
            r = (0.18 + 0.85 * f) * (SIZE * 0.43) * SUPER
            a = phase * 2 + arm * 2.094 + f * 4.8
            pts.append((cx + math.cos(a) * r, cy + math.sin(a) * r))
        for i in range(len(pts) - 1):
            f = i / len(pts)
            alpha = int(max(0, min(170, 150 * (1 - f) ** 1.4)))
            color = (255, int(150 + 70 * (1 - f)), 30, alpha)
            d.line([pts[i], pts[i + 1]], fill=color, width=SUPER * 2)

    # 外圈主环：橙金色带亮度起伏
    R = SIZE * 0.42 * SUPER
    segments = 120
    for i in range(segments):
        a = 2 * math.pi * i / segments + phase
        # 圆环并非完美圆：带轻微呼吸/波动
        rr = R + math.sin(a * 7 + phase * 2) * SIZE * 0.015 * SUPER
        x = cx + math.cos(a) * rr
        y = cy + math.sin(a) * rr
        pulse = 0.72 + 0.28 * math.sin(a * 5 - phase * 3)
        r = int(255)
        g = int(120 + 110 * pulse)
        b = int(20 + 45 * (1 - pulse))
        rad = (SIZE * 0.055 * SUPER) * (0.75 + 0.45 * pulse)
        d.ellipse([x - rad, y - rad, x + rad, y + rad], fill=(r, g, b, 255))
        # 向外飞出的火花
        if i % 7 == 0:
            spark_a = a + 0.15 * math.sin(t + i)
            spark_r = rr + SIZE * (0.06 + 0.05 * math.sin(a * 11 + t)) * SUPER
            sx = cx + math.cos(spark_a) * spark_r
            sy = cy + math.sin(spark_a) * spark_r
            sr = (SIZE * 0.018 * SUPER)
            d.ellipse([sx - sr, sy - sr, sx + sr, sy + sr], fill=(255, 225, 110, 230))

    # 环内侧高光（白金色细圈）
    for i in range(80):
        a = 2 * math.pi * i / 80 - phase
        rr = R * 0.88 + math.sin(a * 9 + phase) * SIZE * 0.006 * SUPER
        x = cx + math.cos(a) * rr
        y = cy + math.sin(a) * rr
        if i % 2 == 0:
            d.ellipse([x - SUPER * 1.3, y - SUPER * 1.3, x + SUPER * 1.3, y + SUPER * 1.3],
                      fill=(255, 245, 200, 190))

    img = img.resize((SIZE, SIZE), Image.Resampling.LANCZOS)
    return img


def main():
    sheet = Image.new("RGBA", (SIZE, SIZE * FRAMES), (0, 0, 0, 0))
    frames = []
    for t in range(FRAMES):
        f = draw_frame(t)
        sheet.paste(f, (0, t * SIZE))
        frames.append(f)
    TEX.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(TEX)
    MCMETA.write_text(json.dumps({
        "animation": {
            "width": SIZE,
            "height": SIZE,
            "frametime": 2,
            "interpolate": False
        }
    }, ensure_ascii=False, indent=2) + "\n")
    # 供预览的 16 帧接触表
    preview = Image.new("RGBA", (SIZE * 4, SIZE * 4), (20, 14, 10, 255))
    for i, f in enumerate(frames):
        preview.alpha_composite(f, ((i % 4) * SIZE, (i // 4) * SIZE))
    preview.resize((512, 512), Image.Resampling.NEAREST).save(ROOT / "evidence/portal_ring_preview.png")
    print("generated", TEX, TEX.stat().st_size)


if __name__ == "__main__":
    main()
