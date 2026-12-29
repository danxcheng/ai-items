#!/usr/bin/env python3
"""wish_execute.py —— 游戏内许愿一键闭环（0.14 异空间加载版）。

愿望文本 -> 分类(effect/item/block/entity) -> 模型生成 0.12 合法 JSON -> 校验发布
-> 校验通过后暂存（不发布、不推客户端）并打开入口传送门；玩家进入异空间后才发布/加载，在异空间交付结果。
输出单行 JSON（ok/kind/id/name/reply/...），供 mc-bridge 调用后回话。

用法：
  python3 scripts/wish_execute.py --wish "放一场蓝紫色极光" --player xc
  python3 scripts/wish_execute.py --wish "给我一把守拙铁剑" --player xc --kind item
  --dry-run 只生成不发布；--url/--token 可覆盖 config。
"""
import argparse
import base64
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))
from ai_content import (  # noqa: E402
    CONTENT_PROMPTS, EFFECT_PROMPT, build_content_assets, call_model, extract_json, get_api_key,
)
DEFAULT_URL = "http://127.0.0.1:8790"


def load_game_config(explicit=None):
    """Read config/ai_items/config.json (http_token) from common locations."""
    candidates = []
    if explicit:
        candidates.append(explicit)
    if os.environ.get("AI_ITEMS_CONFIG"):
        candidates.append(os.environ["AI_ITEMS_CONFIG"])
    candidates.append(os.path.join(os.path.expanduser("~"), ".minecraft/config/ai_items/config.json"))
    prism = Path.home() / ".local/share/PrismLauncher/instances"
    if prism.exists():
        candidates.extend(str(p) for p in sorted(prism.glob("*/.minecraft/config/ai_items/config.json")))
    for path in candidates:
        try:
            with open(path, encoding="utf-8") as f:
                cfg = json.load(f)
            if isinstance(cfg, dict) and cfg.get("http_token"):
                return cfg
        except Exception:
            continue
    return {}

ITEM_WORDS = ("剑", "刀", "镐", "斧", "锄", "锹", "法杖", "魔杖", "弓", "箭", "武器", "盔甲", "护甲",
              "护符", "药水", "药剂", "丹药", "物品", "道具", "装备", "戒指", "项链", "盾", "锤", "杖", "枪")
STRONG_EFFECT_WORDS = ("特效", "效果", "演出", "烟花", "传送门", "星门", "爆炸", "极光", "流星", "陨石",
                       "流星雨", "下雨", "雪", "光环", "法阵", "法术", "施法", "降临", "冲击波", "闪电",
                       "雷暴", "能量", "仪式", "光柱", "龙卷风", "漩涡", "焰火", "极光", "星空")
ENTITY_WORDS = ("宠物", "召唤一只", "召唤个", "召唤一条", "召唤一头", "生物", "实体", "傀儡", "精灵",
                "发条龙", "龙", "小怪", "伙伴")
BLOCK_WORDS = ("方块", "方砖", "灯", "晶核", "水晶块", "石头", "矿石")


def classify_wish(text):
    t = (text or "").strip()
    if any(k in t for k in ITEM_WORDS):
        return "item"
    if any(k in t for k in STRONG_EFFECT_WORDS):
        return "effect"
    if any(k in t for k in ENTITY_WORDS):
        return "entity"
    if any(k in t for k in BLOCK_WORDS):
        return "block"
    return "effect"


def call_mod(base, token, method, path, payload=None, timeout=40):
    data = json.dumps(payload, ensure_ascii=False).encode() if payload is not None else None
    req = urllib.request.Request(base.rstrip("/") + path, data=data, method=method,
                                 headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode("utf-8", "replace"))
        except Exception:
            return e.code, {"ok": False, "error": str(e)}


EASE_MAP = {
    "linear": "linear", "in_quad": "in_quad", "out_quad": "out_quad", "in_out_cubic": "in_out_cubic",
    "in_cubic": "in_quad", "out_cubic": "out_quad", "in_out_quad": "in_out_cubic",
    "in_out_sine": "in_out_cubic", "in_out": "in_out_cubic", "smooth": "in_out_cubic",
    "ease_in": "in_quad", "ease_out": "out_quad", "ease_in_out": "in_out_cubic",
    "in": "in_quad", "out": "out_quad", "in_out_quadratic": "in_out_cubic",
    "quad_in": "in_quad", "quad_out": "out_quad", "cubic_in": "in_quad", "cubic_out": "out_quad",
    "cubic_in_out": "in_out_cubic",
}


def normalize_effect(data):
    """把模型常见的 ease/track 写法归一到校验器白名单，避免无谓重试。"""
    def walk(x):
        if isinstance(x, dict):
            if "ease" in x and isinstance(x["ease"], str):
                x["ease"] = EASE_MAP.get(x["ease"].strip().lower(), "in_out_cubic")
            if "track" in x and isinstance(x["track"], str):
                x["track"] = x["track"].strip().upper()
            for v in x.values():
                walk(v)
        elif isinstance(x, list):
            for v in x:
                walk(v)
    walk(data)
    return data


def generate_payload(kind, prompt, model, api_key, feedback=""):
    note = feedback
    last_err = ""
    for attempt in range(2):
        try:
            if kind == "effect":
                txt = call_model(api_key, model, EFFECT_PROMPT,
                                 f"玩家愿望：{prompt}\n请输出 EffectDefinition JSON。", note)
                data = extract_json(txt)
                if not isinstance(data, dict):
                    raise ValueError("not object")
                normalize_effect(data)
                return {"effects": [data], "assets": {}, "note": f"wish effect: {prompt[:80]}"}, data, data.get("id", "")
            txt = call_model(api_key, model, CONTENT_PROMPTS[kind],
                             f"玩家愿望：{prompt}\n请输出 JSON。", note)
            data = extract_json(txt)
            if not isinstance(data, dict) or "definition" not in data:
                raise ValueError("missing definition")
            defn = data["definition"]
            if not isinstance(defn, dict):
                raise ValueError("definition not object")
            ids = str(defn.get("id", ""))
            if ":" not in ids:
                raise ValueError("bad id")
            slug = ids.split(":", 1)[1]
            if not re.fullmatch(r"[a-z0-9_]+", slug):
                raise ValueError("id path must be [a-z0-9_]+")
            pixel = data.get("pixel") or {}
            assets_bytes, tex_path = build_content_assets(kind, slug, pixel)
            defn.setdefault("visual", {})["texture"] = tex_path
            if kind == "item":
                defn["visual"]["item_model"] = f"ai_items:{slug}"
            defn["resources"] = [tex_path]
            assets = {p: base64.b64encode(b).decode() for p, b in assets_bytes.items()}
            payload = {"definitions": [defn], "assets": assets, "note": f"wish {kind}: {prompt[:80]}"}
            return payload, defn, ids
        except Exception as e:
            last_err = str(e)[:300]
            note = last_err
    raise RuntimeError("生成失败（3 次重试）：" + last_err)


def find_player(players, name):
    for p in players.get("players", []):
        if p.get("name", "").lower() == name.lower():
            return p
    return None


def execute_wish(wish, player, base, token, model="deepseek-v4.1-flash", kind=None, dry_run=False, api_key=None):
    kind = kind or classify_wish(wish)
    api_key = api_key or get_api_key()
    feedback = ""
    payload = obj = None
    def_id = ""
    prep = {}
    for attempt in range(3):
        payload, obj, def_id = generate_payload(kind, wish, model, api_key, feedback)
        name = (obj.get("metadata") or {}).get("name") or def_id
        if dry_run:
            st, vres = call_mod(base, token, "POST", "/api/v1/content/validate", payload)
            return {"ok": bool(vres.get("ok", True)), "dry_run": True, "kind": kind, "id": def_id,
                    "name": name, "validate": vres, "payload": payload}
        perms = []
        if kind == "effect":
            perms = [p for p in ((obj.get("requirements") or {}).get("permissions") or [])]
        body = {"player": player, "kind": kind, "target_id": def_id, "name": name, "wish": wish,
                "payload": payload, "permissions": perms}
        st, prep = call_mod(base, token, "POST", "/api/v1/staging/prepare", body)
        if prep.get("ok"):
            break
        errs = "; ".join(f"{e.get('code')}:{e.get('path')}={e.get('message')}" for e in prep.get("errors", [])[:6]) or str(prep.get("error"))
        feedback = "上一次输出未通过校验：" + errs
        if attempt == 2:
            return {"ok": False, "stage": "prepare", "kind": kind, "error": errs[:300], "errors": prep.get("errors", [])}
    name = (obj.get("metadata") or {}).get("name") or def_id
    return {"ok": True, "kind": kind, "id": def_id, "name": name, "staged": True,
            "stagingId": prep.get("stagingId"), "portalId": prep.get("portalId"),
            "portal": {"x": prep.get("x"), "y": prep.get("y"), "z": prep.get("z")},
            "reply": prep.get("reply") or f"许愿收到——「{name}」已经准备好，走进传送门去异空间加载吧。"}




def main():
    ap = argparse.ArgumentParser(description="游戏内许愿 -> 生成/校验 -> 暂存并打开异空间传送门")
    ap.add_argument("--wish", required=True)
    ap.add_argument("--player", required=True)
    ap.add_argument("--kind", choices=["auto", "effect", "item", "block", "entity"], default="auto")
    ap.add_argument("--url", default=None)
    ap.add_argument("--token", default=None)
    ap.add_argument("--config", default=None)
    ap.add_argument("--model", default="deepseek-v4.1-flash")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--print", dest="do_print", action="store_true")
    args = ap.parse_args()
    cfg = load_game_config(args.config)
    base = (args.url or os.environ.get("AI_ITEMS_URL") or DEFAULT_URL).rstrip("/")
    token = args.token or os.environ.get("AI_ITEMS_TOKEN") or cfg.get("http_token", "")
    kind = None if args.kind == "auto" else args.kind
    try:
        res = execute_wish(args.wish, args.player, base, token, model=args.model, kind=kind, dry_run=args.dry_run)
    except Exception as e:
        res = {"ok": False, "stage": "generate", "error": str(e)[:300]}
    if args.do_print:
        print(json.dumps(res, ensure_ascii=False, indent=2))
    else:
        print(json.dumps(res, ensure_ascii=False))
    return 0 if res.get("ok") else 1


if __name__ == "__main__":
    sys.exit(main())
