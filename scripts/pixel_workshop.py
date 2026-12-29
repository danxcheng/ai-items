#!/usr/bin/env python3
"""Pixel Workshop (0.12): PixelCanvas JSON -> PNG (RGBA), 支持调色板/多图层/绘制指令/动画帧竖排。

用法: python3 pixel_workshop.py canvas.json out.png
PixelCanvas:
{
  "width": 16, "height": 16,
  "palette": {"a": "#64CFFF", "k": "#101820"},
  "layers": [ {"name":"base","ops":[
      {"op":"fill","color":"@k"},
      {"op":"rect","x":4,"y":2,"w":8,"h":12,"color":"@a"},
      {"op":"pixel","x":7,"y":6,"color":"@k"},
      {"op":"line","x1":0,"y1":0,"x2":15,"y2":15,"color":"@a"},
      {"op":"circle","cx":8,"cy":8,"r":4,"color":"@a","filled":true}
  ]} ],
  "frames": 1
}
"""
import json
import struct
import sys
import zlib


def parse_color(c, palette):
    if c is None:
        return (0, 0, 0, 0)
    if isinstance(c, str):
        s = c.strip()
        if s.startswith("@"):
            s = palette.get(s[1:], "#00000000")
        if s.startswith("#"):
            s = s[1:]
        if len(s) == 6:
            return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16), 255)
        if len(s) == 8:
            return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16), int(s[6:8], 16))
    if isinstance(c, (list, tuple)) and len(c) >= 3:
        return (int(c[0]), int(c[1]), int(c[2]), int(c[3]) if len(c) > 3 else 255)
    return (0, 0, 0, 0)


def new_image(w, h):
    return [[(0, 0, 0, 0) for _ in range(w)] for _ in range(h)]


def blend(dst, src):
    if src[3] == 255:
        return src
    if src[3] == 0:
        return dst
    a = src[3] / 255.0
    da = dst[3] / 255.0
    oa = a + da * (1 - a)
    if oa <= 0:
        return (0, 0, 0, 0)
    return (
        int((src[0] * a + dst[0] * da * (1 - a)) / oa),
        int((src[1] * a + dst[1] * da * (1 - a)) / oa),
        int((src[2] * a + dst[2] * da * (1 - a)) / oa),
        int(oa * 255),
    )


def put(img, x, y, color):
    if 0 <= y < len(img) and 0 <= x < len(img[0]):
        img[y][x] = blend(img[y][x], color)


def draw_ops(img, ops, palette):
    h = len(img)
    w = len(img[0]) if h else 0
    for o in ops or []:
        op = o.get("op")
        col = parse_color(o.get("color"), palette)
        if op == "fill":
            for y in range(h):
                for x in range(w):
                    img[y][x] = col
        elif op == "rect":
            x0, y0 = int(o.get("x", 0)), int(o.get("y", 0))
            ww, hh = int(o.get("w", 1)), int(o.get("h", 1))
            fill = bool(o.get("filled", True))
            for y in range(y0, y0 + hh):
                for x in range(x0, x0 + ww):
                    if fill or x in (x0, x0 + ww - 1) or y in (y0, y0 + hh - 1):
                        put(img, x, y, col)
        elif op == "pixel":
            put(img, int(o.get("x", 0)), int(o.get("y", 0)), col)
        elif op == "line":
            x1, y1 = int(o.get("x1", 0)), int(o.get("y1", 0))
            x2, y2 = int(o.get("x2", 0)), int(o.get("y2", 0))
            dx, dy = abs(x2 - x1), abs(y2 - y1)
            sx = 1 if x1 < x2 else -1
            sy = 1 if y1 < y2 else -1
            err = dx - dy
            while True:
                put(img, x1, y1, col)
                if x1 == x2 and y1 == y2:
                    break
                e2 = 2 * err
                if e2 > -dy:
                    err -= dy
                    x1 += sx
                if e2 < dx:
                    err += dx
                    y1 += sy
        elif op == "circle":
            cx, cy, r = float(o.get("cx", 0)), float(o.get("cy", 0)), float(o.get("r", 1))
            filled = bool(o.get("filled", True))
            for y in range(int(cy - r) - 1, int(cy + r) + 2):
                for x in range(int(cx - r) - 1, int(cx + r) + 2):
                    d = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
                    if (filled and d <= r) or (not filled and abs(d - r) < 0.7):
                        put(img, x, y, col)
        elif op == "checker":
            c2 = parse_color(o.get("color2", o.get("color")), palette)
            size = int(o.get("size", 2))
            for y in range(h):
                for x in range(w):
                    if ((x // size) + (y // size)) % 2 == 0:
                        put(img, x, y, col)
                    else:
                        put(img, x, y, c2)
        elif op == "outline":
            c2 = parse_color(o.get("color2", "#101018"), palette)
            for x in range(w):
                put(img, x, 0, c2); put(img, x, h - 1, c2)
            for y in range(h):
                put(img, 0, y, c2); put(img, w - 1, y, c2)


def render_canvas(canvas):
    w = int(canvas.get("width", 16))
    h = int(canvas.get("height", 16))
    palette = canvas.get("palette", {})
    if isinstance(palette, list):
        palette = {chr(ord("a") + i): c for i, c in enumerate(palette)}
    frames = int(canvas.get("frames", 1))
    out_w, out_h = w, h * frames
    full = new_image(out_w, out_h)
    for fi in range(frames):
        img = new_image(w, h)
        for layer in canvas.get("layers", []) or []:
            if not isinstance(layer, dict):
                continue
            frame_ops = layer.get("frames")
            if frame_ops:
                ops = frame_ops[fi % len(frame_ops)]
            else:
                ops = layer.get("ops", [])
            draw_ops(img, ops, palette)
        for y in range(h):
            full[fi * h + y] = img[y]
    return full


def encode_png(img):
    h = len(img)
    w = len(img[0]) if h else 0
    raw = bytearray()
    for row in img:
        raw.append(0)
        for (r, g, b, a) in row:
            raw += bytes((r & 255, g & 255, b & 255, a & 255))

    def chunk(t, d):
        c = t + d
        return struct.pack(">I", len(d)) + c + struct.pack(">I", zlib.crc32(c) & 0xFFFFFFFF)

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(bytes(raw), 9))
            + chunk(b"IEND", b""))


def render_to_bytes(canvas):
    return encode_png(render_canvas(canvas))


def main():
    if len(sys.argv) < 3:
        print("usage: pixel_workshop.py canvas.json out.png", file=sys.stderr)
        sys.exit(2)
    with open(sys.argv[1], encoding="utf-8") as f:
        canvas = json.load(f)
    data = render_to_bytes(canvas)
    with open(sys.argv[2], "wb") as f:
        f.write(data)
    print(f"wrote {sys.argv[2]} ({len(data)} bytes)")


if __name__ == "__main__":
    main()
