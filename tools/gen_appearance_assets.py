#!/usr/bin/env python3
"""生成 ai_items 的固定外观变体（5 主题 × 3 载体）：tinted 贴图 + 模型 + 1.21.4+ item model 定义。"""
import json
import os
import zipfile
from pathlib import Path

try:
    from PIL import Image
except ImportError:
    raise SystemExit("Pillow is required: pip install pillow")

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "src/main/resources"
MC_JAR = Path(os.environ.get("MC_JAR", "")) if os.environ.get("MC_JAR") else None
if MC_JAR is None or not MC_JAR.exists():
    for base in [Path.home()/".local/share/PrismLauncher", Path.home()/".minecraft", Path(os.environ.get("MC_HOME", "."))]:
        cand = base/"libraries/com/mojang/minecraft/26.3/minecraft-26.3-client.jar"
        if cand.exists():
            MC_JAR = cand; break
if MC_JAR is None or not MC_JAR.exists():
    raise SystemExit("Minecraft client jar not found; set MC_JAR or MC_HOME")

# 主题名 -> (混合色 RGB, 混合强度, 额外亮度系数)
THEMES = {
    "default": None,
    "fire": ((255, 96, 24), 0.58, 1.04),
    "ice": ((96, 210, 255), 0.58, 1.04),
    "lightning": ((255, 238, 96), 0.52, 1.08),
    "shadow": ((120, 52, 168), 0.58, 0.86),
    "holy": ((255, 232, 176), 0.55, 1.08),
    "nature": ((110, 214, 108), 0.55, 1.0),
}
KINDS = {
    "weapon": ("assets/minecraft/textures/item/iron_sword.png", "item/handheld"),
    "tool": ("assets/minecraft/textures/item/iron_pickaxe.png", "item/handheld"),
    "consumable": ("assets/minecraft/textures/item/golden_apple.png", "item/generated"),
}


def load_base(zf, path):
    import io
    return Image.open(io.BytesIO(zf.read(path))).convert("RGBA")


def tint(img, color, strength, brightness):
    out = img.copy()
    px = out.load()
    for y in range(out.height):
        for x in range(out.width):
            r, g, b, a = px[x, y]
            if a == 0:
                continue
            nr = int(max(0, min(255, (r * (1 - strength) + color[0] * strength) * brightness)))
            ng = int(max(0, min(255, (g * (1 - strength) + color[1] * strength) * brightness)))
            nb = int(max(0, min(255, (b * (1 - strength) + color[2] * strength) * brightness)))
            px[x, y] = (nr, ng, nb, a)
    return out


def main():
    with zipfile.ZipFile(MC_JAR) as zf:
        bases = {k: load_base(zf, p) for k, (p, _) in KINDS.items()}
        for kind, (_, parent) in KINDS.items():
            for theme, t in THEMES.items():
                stem = f"dynamic_{kind}_{theme}"
                tex_name = f"{kind}_{theme}"
                img = bases[kind] if t is None else tint(bases[kind], *t)
                tex_path = RES / "assets/ai_items/textures/item" / f"{tex_name}.png"
                tex_path.parent.mkdir(parents=True, exist_ok=True)
                img.save(tex_path)
                model_path = RES / "assets/ai_items/models/item" / f"{stem}.json"
                model_path.parent.mkdir(parents=True, exist_ok=True)
                model_path.write_text(json.dumps({
                    "parent": f"minecraft:{parent}",
                    "textures": {"layer0": f"ai_items:item/{tex_name}"}
                }, ensure_ascii=False, indent=2) + "\n")
                item_path = RES / "assets/ai_items/items" / f"{stem}.json"
                item_path.parent.mkdir(parents=True, exist_ok=True)
                item_path.write_text(json.dumps({
                    "model": {
                        "type": "minecraft:model",
                        "model": f"ai_items:item/{stem}"
                    }
                }, ensure_ascii=False, indent=2) + "\n")
    print(f"generated {len(THEMES) * len(KINDS)} appearance variants into {RES}")


if __name__ == "__main__":
    main()
