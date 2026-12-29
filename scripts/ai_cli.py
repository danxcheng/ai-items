#!/usr/bin/env python3
"""ai_cli.py —— AI Content Runtime 0.12 统一 CLI：validate / preview / pack / publish / rollback / play / health。

用法示例:
  python3 scripts/ai_cli.py health --url http://127.0.0.1:18790 --token XXX
  python3 scripts/ai_cli.py validate templates/effects/ember_gate.json --url ... --token ...
  python3 scripts/ai_cli.py publish content_publish.json --url ... --token ...
  python3 scripts/ai_cli.py rollback --url ... --token ...
  python3 scripts/ai_cli.py play ai_items:stellar_gate --player ProbeA --url ... --token ...
  python3 scripts/ai_cli.py pack ./my_pack ./pack.json   # my_pack/{definitions,effects,assets}
"""
import argparse
import base64
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path


def detect_payload(obj):
    if "definitions" in obj or "effects" in obj or "assets" in obj or "note" in obj:
        if "effects" in obj and isinstance(obj.get("effects"), list) and (not obj["effects"] or obj["effects"][0].get("schema") == "ai_items:effect/v1"):
            return {"effects": obj["effects"], "note": obj.get("note", "")}
        return obj
    if obj.get("schema") == "ai_items:effect/v1":
        return {"effects": [obj]}
    if obj.get("schema") == "ai_items:content/v1":
        return {"definitions": [obj]}
    raise SystemExit("unrecognized JSON: expected ContentDefinition/EffectDefinition/publish payload")


def http_json(method, url, token, payload=None, timeout=40):
    data = json.dumps(payload, ensure_ascii=False).encode() if payload is not None else None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode("utf-8", "replace"))
        except Exception:
            return e.code, {"ok": False, "error": str(e)}


def extract_global(argv):
    url = os.environ.get("AI_ITEMS_URL", "http://127.0.0.1:8790")
    token = os.environ.get("AI_ITEMS_TOKEN", "")
    out = []
    i = 0
    while i < len(argv):
        a = argv[i]
        if a == "--url" and i + 1 < len(argv):
            url = argv[i + 1]; i += 2; continue
        if a.startswith("--url="):
            url = a.split("=", 1)[1]; i += 1; continue
        if a == "--token" and i + 1 < len(argv):
            token = argv[i + 1]; i += 2; continue
        if a.startswith("--token="):
            token = a.split("=", 1)[1]; i += 1; continue
        out.append(a); i += 1
    return url, token, out


def main():
    gurl, gtoken, argv = extract_global(sys.argv[1:])
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default=gurl)
    ap.add_argument("--token", default=gtoken)
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("health")
    sub.add_parser("list")
    pv = sub.add_parser("validate"); pv.add_argument("file"); pv.add_argument("--json", action="store_true")
    pp = sub.add_parser("preview"); pp.add_argument("file")
    ppub = sub.add_parser("publish"); ppub.add_argument("file")
    sub.add_parser("rollback")
    pl = sub.add_parser("play"); pl.add_argument("effect"); pl.add_argument("--player", default=""); pl.add_argument("--x", type=float); pl.add_argument("--y", type=float); pl.add_argument("--z", type=float)
    psub = sub.add_parser("stop"); psub.add_argument("instance", nargs="?", default="")
    pk = sub.add_parser("pack"); pk.add_argument("dir"); pk.add_argument("out")
    args = ap.parse_args(argv)
    url = args.url.rstrip("/") + "/api/v1"
    token = args.token
    cmd = args.cmd
    if cmd == "health":
        st, r = http_json("GET", args.url.rstrip("/") + "/health", "", None)
        print(json.dumps(r, ensure_ascii=False, indent=1)); return 0 if r.get("ok") else 1
    if cmd == "pack":
        d = Path(args.dir)
        payload = {"definitions": [], "effects": [], "assets": {}, "note": f"packed from {d.name}"}
        for name in ("definitions", "effects"):
            folder = d / name
            if folder.exists():
                for f in sorted(folder.rglob("*.json")):
                    payload[name].append(json.loads(f.read_text(encoding="utf-8")))
        ad = d / "assets"
        if ad.exists():
            for f in sorted(ad.rglob("*")):
                if f.is_file():
                    rel = "assets/" + f.relative_to(ad).as_posix()
                    payload["assets"][rel] = base64.b64encode(f.read_bytes()).decode()
        Path(args.out).write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
        print(f"packed {len(payload['definitions'])} defs, {len(payload['effects'])} effects, {len(payload['assets'])} assets -> {args.out}")
        return 0
    if cmd in ("validate", "preview"):
        obj = json.loads(Path(args.file).read_text(encoding="utf-8"))
        payload = detect_payload(obj)
        if not token:
            print("NO_TOKEN: cannot call validate endpoint (pass --token)", file=sys.stderr); return 2
        st, r = http_json("POST", url + "/content/validate", token, payload)
        if args.json:
            print(json.dumps(r, ensure_ascii=False, indent=1))
        else:
            print("VALID" if r.get("ok") else "INVALID")
            for e in r.get("errors", []):
                print(f"  [{e.get('code')}] {e.get('path')}: {e.get('message')} (source={e.get('source','')})")
        return 0 if r.get("ok") else 1
    if cmd == "publish":
        obj = json.loads(Path(args.file).read_text(encoding="utf-8"))
        payload = detect_payload(obj)
        st, r = http_json("POST", url + "/content/publish", token, payload)
        print(json.dumps(r, ensure_ascii=False, indent=1)); return 0 if r.get("ok") else 1
    if cmd == "list":
        st, r = http_json("GET", url + "/content", token, None)
        print(json.dumps(r, ensure_ascii=False, indent=1)); return 0 if st == 200 else 1
    if cmd == "rollback":
        st, r = http_json("POST", url + "/content/rollback", token, {})
        print(json.dumps(r, ensure_ascii=False, indent=1)); return 0 if r.get("ok") else 1
    if cmd == "play":
        body = {"id": args.effect, "player": args.player}
        if args.x is not None and args.y is not None and args.z is not None:
            body.update({"x": args.x, "y": args.y, "z": args.z})
        st, r = http_json("POST", url + "/effects/play", token, body)
        print(json.dumps(r, ensure_ascii=False, indent=1)); return 0 if r.get("ok") else 1
    if cmd == "stop":
        body = {"instanceId": args.instance}
        st, r = http_json("POST", url + "/effects/stop", token, body)
        print(json.dumps(r, ensure_ascii=False, indent=1)); return 0
    return 1


if __name__ == "__main__":
    sys.exit(main())
