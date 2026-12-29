#!/usr/bin/env python3
"""ai_content.py —— 自然语言 -> AI 生成 EffectDefinition / ContentDefinition -> 校验 -> 发布到 ai-items 0.12。

用法:
  python3 scripts/ai_content.py effect "一道熔金与青蓝电弧交织的星门传送门" --url http://127.0.0.1:18790 --token XXX
  python3 scripts/ai_content.py item "一把极光冰雷长剑" --url ... --token ...
  python3 scripts/ai_content.py block "会发光的晶核方块" ...
  python3 scripts/ai_content.py entity "会扇翅膀的发条龙" ...
  --dry-run 只生成并校验，不发布；--print 打印生成的 JSON。
"""
import argparse
import base64
import json
import os
import re
import sys
import urllib.request
import urllib.error
import uuid
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from pixel_workshop import render_to_bytes  # noqa: E402

HOME = os.path.expanduser("~")
OPENCODE_BASE = "https://opencode.ai/inference/go/openai/v1"

EFFECT_PROMPT = """你是 Minecraft 26.3 的 AI 特效导演。请把玩家的愿望设计成一个 EffectDefinition（程序化演出时间轴，不要写 Java/GLSL）。
只输出一个 JSON 对象，不要 Markdown、不要解释。

严格 Schema:
{
 "schema": "ai_items:effect/v1",
 "id": "ai_items:<snake_case>",
 "metadata": {"name": "<中文名 1~24字>"},
 "duration_ticks": 整数 20~1200,
 "loop": false,
 "parameters": {"primary_color": "#RRGGBB", "secondary_color": "#RRGGBB", "accent_color": "#RRGGBB"},
 "requirements": {"permissions": ["VFX_PLAY"]},
 "budgets": {"max_particles": 600, "max_geometry": 12000, "max_world_blocks": 0},
 "resources": [],
 "timeline": [事件, ...]
}
可用事件 op 与 params（参数可以是数字，也可以写 $参数名 引用 parameters，或受限表达式如 "2.5 + 0.4*sin(time*0.1)"；变量 time=经过tick, t=事件缓动进度0..1）:
- ring (track GEOMETRY): radius 0.2~24, thickness 0.01~2, segments 8~128, color, alpha 0~1, axis "x"|"y"|"z", tilt -180~180, spin -20~20, pulse 0~1, fade_in/fade_out 0~600
- energy_disc (GEOMETRY): radius, segments, color, alpha, spin, style "vortex"|"spiral"|"web", axis, fade_in/fade_out
- arc (VFX): radius, count 1~24, color, alpha, speed -10~10, jitter 0~1
- beam (GEOMETRY): length 0.5~64, width 0.02~2, color, alpha, dir [x,y,z], rays 1~12, fade_in/fade_out
- shockwave (GEOMETRY): radius 0.5~32, color, alpha, style "ring"|"ground"
- particles (VFX): particle ("end_rod","flame","soul_fire_flame","electric_spark","enchant","end_portal","portal","reverse_portal","glistering","happy_villager","smoke","cloud","dragon_breath","witch","instant_effect","firework"), count 1~500, radius 0~24, speed 0~2, y_offset
- sound (AUDIO): sound ("minecraft:block.beacon.activate","minecraft:block.beacon.ambient","minecraft:block.end_portal.spawn","minecraft:block.end_portal_frame.fill","minecraft:entity.lightning_bolt.thunder","minecraft:block.amethyst_block.chime","minecraft:block.amethyst_block.resonate","minecraft:block.conduit.activate","minecraft:entity.wither.spawn","minecraft:item.trident.thunder","minecraft:entity.enderman.teleport","minecraft:block.respawn_anchor.charge","minecraft:entity.experience_orb.pickup","minecraft:entity.ender_dragon.growl"), volume 0~2, pitch 0.5~2
- camera_path (CAMERA): from [x,y,z], to [x,y,z], look_at [x,y,z]（相对 origin；需要 permissions 加 "CAMERA_CONTROL"）
- post_tint (POST): color, alpha 0~0.8, 可选 post_effect "ai_items:tint"
- post_vignette (POST): color, strength 0~1, 可选 post_effect "ai_items:tint"
- world_fill (WORLD): shape "sphere"|"box", radius 1~8, block "minecraft:air"|"minecraft:stone"|"minecraft:deepslate"|"minecraft:magma_block"|"minecraft:obsidian"|"minecraft:glass"|"minecraft:glowstone", y_offset（需要 permissions 加 "WORLD_MODIFY" 且 budgets.max_world_blocks 足够大，否则校验失败）
- world_restore (WORLD): 恢复 world_fill 前的方块（需要 WORLD_MODIFY）
每个事件格式: {"id":"唯一id","start":起始tick,"duration":持续tick,"track":"GEOMETRY|VFX|POST|AUDIO|CAMERA|WORLD","op":"...","ease":"linear|in_quad|out_quad|in_out_cubic","params":{...}}
要求: 至少 3 层不同半径/倾角的旋转环结构 + 能量面(energy_disc) + 电弧/粒子 + 开合/脉动感；duration_ticks 内所有 start+duration 不超过 duration_ticks；particles 的 count 总和 <= budgets.max_particles；总几何估计 rings segments*2 + disc segments*4 <= budgets.max_geometry。
只输出 JSON。"""

CONTENT_PROMPTS = {
    "item": """你是 Minecraft 26.3 的 AI 内容设计师。设计一件物品的 ContentDefinition。
只输出一个 JSON 对象，格式:
{"definition": {"schema":"ai_items:content/v1","id":"ai_items:<snake_case>","kind":"item",
 "metadata":{"name":"<中文名>","description":"<中文描述>","rarity":"common|uncommon|rare|epic"},
 "components":{"max_stack_size":1,"durability":800,"attack_damage":8.0,"attack_speed":1.6},
 "visual":{"item_model":"ai_items:<slug>"},
 "behavior":{"on_use":[{"type":"heal","amount":4},{"type":"particle","particle":"electric_spark","count":16,"radius":1.5},{"type":"sound","sound":"minecraft:block.amethyst_block.chime","volume":0.8}]},
 "resources":[]},
 "pixel":{"palette":["#主色","#辅色","#暗色"],"style":"sword|staff|orb"}}
on_use 最多 4 个动作，允许类型 heal/effect/sound/particle/message。slug 与 id 冒号后部分一致（只含 a-z0-9_）。只输出 JSON。""",
    "block": """你是 Minecraft 26.3 的 AI 内容设计师。设计一个方块 ContentDefinition。
只输出一个 JSON 对象，格式:
{"definition": {"schema":"ai_items:content/v1","id":"ai_items:<snake_case>","kind":"block",
 "metadata":{"name":"<中文名>","description":"<中文描述>","rarity":"common|uncommon|rare|epic"},
 "components":{"hardness":3.0,"explosion_resistance":6.0,"light_level":12,"sound":"amethyst","collision":"full"},
 "visual":{"glow":true},
 "behavior":{"on_use":[{"type":"particle","particle":"end_rod","count":12,"radius":1.0}]},
 "resources":[]},
 "pixel":{"palette":["#主色","#辅色","#暗色"],"style":"crystal|cube"}}
sound 只能是 stone|glass|amethyst|metal|wood|wool；碰撞 full|none。只输出 JSON。""",
    "entity": """你是 Minecraft 26.3 的 AI 内容设计师。设计一个轻量 Cuboid SceneGraph 实体 ContentDefinition。
只输出一个 JSON 对象，格式:
{"definition": {"schema":"ai_items:content/v1","id":"ai_items:<snake_case>","kind":"entity",
 "metadata":{"name":"<中文名>","description":"<中文描述>","rarity":"rare"},
 "components":{"health":60,"speed":0.25,"width":1.0,"height":1.2},
 "visual":{"parts":[
   {"name":"body","pivot":[0,10,0],"cuboids":[{"from":[-5,3,-4],"to":[5,11,4]}]},
   {"name":"head","pivot":[0,12,-4],"rotation_speed":[0,2.0,0],"cuboids":[{"from":[-3,9,-9],"to":[3,15,-4]}]},
   {"name":"wing_l","pivot":[-5,10,0],"rotation_speed":[0,0,4],"cuboids":[{"from":[-13,10,-1],"to":[-5,12,1]}]},
   {"name":"wing_r","pivot":[5,10,0],"rotation_speed":[0,0,-4],"cuboids":[{"from":[5,10,-1],"to":[13,12,1]}]}
 ]},
 "behavior":{},"resources":[]},
 "pixel":{"palette":["#主色","#辅色","#暗色"],"style":"beast|wisp|golem"}}
坐标单位 1/16 方块，范围 -24..24；parts 1~16，每 part cuboids 1~16。只输出 JSON。""",
}


def get_api_key():
    k = os.environ.get("OPENCODE_API_KEY", "").strip()
    if k:
        return k
    for p in [os.path.join(HOME, ".config/environment.d/10-ai-paths.conf")]:
        try:
            for line in open(p, encoding="utf-8"):
                if line.startswith("OPENCODE_API_KEY="):
                    return line.split("=", 1)[1].strip().strip('"').strip("'")
        except Exception:
            pass
    raise SystemExit("missing OPENCODE_API_KEY")


def call_model(api_key, model, system, user, retry_note=""):
    if retry_note:
        user = user + "\n上一次输出不合法: " + retry_note + "\n请只输出修正后的 JSON。"
    payload = {
        "model": model,
        "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
        "temperature": 0.6, "max_tokens": 8000,
    }
    req = urllib.request.Request(OPENCODE_BASE + "/chat/completions",
                                 data=json.dumps(payload).encode(), method="POST",
                                 headers={"User-Agent": "curl/8.5.0", "Authorization": "Bearer " + api_key,
                                          "Content-Type": "application/json",
                                          "x-opencode-session": str(uuid.uuid4()), "x-opencode-client": "pi"})
    with urllib.request.urlopen(req, timeout=180) as resp:
        data = json.loads(resp.read().decode("utf-8", "replace"))
    return (data.get("choices") or [{}])[0].get("message", {}).get("content", "")


def extract_json(text):
    text = (text or "").strip()
    text = re.sub(r"^```(?:json)?\s*", "", text)
    text = re.sub(r"\s*```$", "", text)
    try:
        return json.loads(text)
    except Exception:
        i, j = text.find("{"), text.rfind("}")
        if i >= 0 and j > i:
            return json.loads(text[i:j + 1])
        raise


def hex_c(c, d=(120, 120, 120)):
    try:
        s = str(c).strip().lstrip("#")
        return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16))
    except Exception:
        return d


def pixel_texture(kind, style, palette):
    p0 = hex_c(palette[0] if len(palette) > 0 else "#64CFFF")
    p1 = hex_c(palette[1] if len(palette) > 1 else "#D6F7FF")
    p2 = hex_c(palette[2] if len(palette) > 2 else "#203050")
    if kind == "item":
        style = (style or "sword").lower()
        if style in ("staff", "orb", "magic"):
            ops = [{"op": "circle", "cx": 7.5, "cy": 6.5, "r": 3.2, "color": "#%02x%02x%02x" % p0},
                   {"op": "circle", "cx": 6.5, "cy": 5.5, "r": 1.2, "color": "#%02x%02x%02x" % p1},
                   {"op": "rect", "x": 7, "y": 9, "w": 2, "h": 6, "color": "#%02x%02x%02x" % p2},
                   {"op": "pixel", "x": 8, "y": 2, "color": "#%02x%02x%02x" % p1}]
        else:
            ops = [{"op": "rect", "x": 7, "y": 1, "w": 2, "h": 10, "color": "#%02x%02x%02x" % p0},
                   {"op": "pixel", "x": 8, "y": 2, "color": "#%02x%02x%02x" % p1},
                   {"op": "pixel", "x": 7, "y": 4, "color": "#%02x%02x%02x" % p1},
                   {"op": "rect", "x": 5, "y": 11, "w": 6, "h": 1, "color": "#%02x%02x%02x" % p1},
                   {"op": "rect", "x": 7, "y": 12, "w": 2, "h": 3, "color": "#%02x%02x%02x" % p2}]
        return {"width": 16, "height": 16, "layers": [{"name": "item", "ops": ops}]}
    if kind == "block":
        ops = [{"op": "checker", "size": 2, "color": "#%02x%02x%02x" % p0, "color2": "#%02x%02x%02x" % p2},
               {"op": "pixel", "x": 4, "y": 4, "color": "#%02x%02x%02x" % p1},
               {"op": "pixel", "x": 11, "y": 5, "color": "#%02x%02x%02x" % p1},
               {"op": "pixel", "x": 7, "y": 12, "color": "#%02x%02x%02x" % p1},
               {"op": "rect", "x": 0, "y": 0, "w": 16, "h": 16, "color": "#%02x%02x%02x" % p2, "filled": False}]
        return {"width": 16, "height": 16, "layers": [{"name": "block", "ops": ops}]}
    # entity
    ops = [{"op": "fill", "color": "#%02x%02x%02x" % p0},
           {"op": "checker", "size": 3, "color": "#%02x%02x%02x" % p1, "color2": "#%02x%02x%02x" % p0},
           {"op": "checker", "size": 5, "color": "#%02x%02x%02x" % p2, "color2": "#%02x%02x%02x" % p1}]
    return {"width": 16, "height": 16, "layers": [{"name": "entity", "ops": ops}]}


def build_content_assets(kind, slug, pixel):
    palette = pixel.get("palette") or ["#64CFFF", "#D6F7FF", "#203050"]
    style = pixel.get("style", "")
    png = render_to_bytes(pixel_texture(kind, style, palette))
    assets = {}
    if kind == "item":
        assets[f"assets/ai_items/items/{slug}.json"] = (json.dumps({"model": {"type": "minecraft:model", "model": f"ai_items:item/{slug}"}}) + "\n").encode()
        assets[f"assets/ai_items/models/item/{slug}.json"] = (json.dumps({"parent": "minecraft:item/handheld", "textures": {"layer0": f"ai_items:item/{slug}"}}) + "\n").encode()
        assets[f"assets/ai_items/textures/item/{slug}.png"] = png
        return assets, f"assets/ai_items/textures/item/{slug}.png"
    if kind == "block":
        assets[f"assets/ai_items/textures/block/{slug}.png"] = png
        return assets, f"assets/ai_items/textures/block/{slug}.png"
    assets[f"assets/ai_items/textures/entity/{slug}.png"] = png
    return assets, f"assets/ai_items/textures/entity/{slug}.png"


def http_json(method, url, token, payload=None, timeout=40):
    data = json.dumps(payload, ensure_ascii=False).encode() if payload is not None else None
    req = urllib.request.Request(url, data=data, method=method,
                                 headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode("utf-8", "replace"))
        except Exception:
            return e.code, {"ok": False, "error": str(e)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("kind", choices=["effect", "item", "block", "entity"])
    ap.add_argument("prompt")
    ap.add_argument("--url", default=os.environ.get("AI_ITEMS_URL", "http://127.0.0.1:8790"))
    ap.add_argument("--token", default=os.environ.get("AI_ITEMS_TOKEN", ""))
    ap.add_argument("--model", default="deepseek-v4.1-flash")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--print", dest="do_print", action="store_true")
    args = ap.parse_args()
    api_key = get_api_key()
    kind = args.kind
    outputs = None
    note = ""
    for attempt in range(3):
        try:
            if kind == "effect":
                txt = call_model(api_key, args.model, EFFECT_PROMPT, f"玩家愿望：{args.prompt}\n请输出 EffectDefinition JSON。", note)
                data = extract_json(txt)
                if not isinstance(data, dict): raise ValueError("not object")
                payload = {"effects": [data], "assets": {}, "note": f"AI effect: {args.prompt[:80]}"}
                outputs = data
            else:
                txt = call_model(api_key, args.model, CONTENT_PROMPTS[kind], f"玩家愿望：{args.prompt}\n请输出 JSON。", note)
                data = extract_json(txt)
                if not isinstance(data, dict) or "definition" not in data: raise ValueError("missing definition")
                defn = data["definition"]
                if not isinstance(defn, dict): raise ValueError("definition not object")
                ids = str(defn.get("id", ""))
                if ":" not in ids: raise ValueError("bad id")
                slug = ids.split(":", 1)[1]
                if not re.fullmatch(r"[a-z0-9_]+", slug): raise ValueError("id path must be [a-z0-9_]+")
                pixel = data.get("pixel") or {}
                assets_bytes, tex_path = build_content_assets(kind, slug, pixel)
                defn.setdefault("visual", {})["texture"] = tex_path
                if kind == "item":
                    defn["visual"]["item_model"] = f"ai_items:{slug}"
                defn["resources"] = [tex_path]
                assets = {p: base64.b64encode(b).decode() for p, b in assets_bytes.items()}
                payload = {"definitions": [defn], "assets": assets, "note": f"AI {kind}: {args.prompt[:80]}"}
                outputs = defn
            if args.do_print:
                print(json.dumps(outputs, ensure_ascii=False, indent=2))
            token = args.token
            if not token:
                print("NO_TOKEN: use --token or AI_ITEMS_TOKEN; generated JSON printed:", file=sys.stderr)
                print(json.dumps(outputs, ensure_ascii=False))
                return 0
            url = args.url.rstrip("/")
            if args.dry_run:
                st, res = http_json("POST", url + "/api/v1/content/validate", token, payload)
                print("VALIDATE " + json.dumps(res, ensure_ascii=False))
                return 0 if res.get("ok") else 1
            st, res = http_json("POST", url + "/api/v1/content/publish", token, payload)
            print("PUBLISH " + json.dumps(res, ensure_ascii=False))
            return 0 if res.get("ok") else 1
        except Exception as e:
            note = str(e)[:300]
            print(f"attempt {attempt + 1} failed: {note}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
