#!/usr/bin/env python3
"""生成 3 套不同风格的传送门 EffectDefinition 模板到 templates/effects/。"""
import json
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "templates", "effects")


def ring(eid, start, dur, radius, thickness, color, spin, axis="z", tilt=0, seg=72, alpha=0.85, pulse=0.4):
    return {"id": eid, "start": start, "duration": dur, "track": "GEOMETRY", "op": "ring", "ease": "linear",
            "params": {"radius": radius, "thickness": thickness, "segments": seg, "axis": axis, "tilt": tilt,
                       "spin": spin, "pulse": pulse, "alpha": alpha, "color": color, "fade_in": 20, "fade_out": 20}}


def disc(eid, start, dur, radius, color, spin, style="vortex", alpha=0.5):
    return {"id": eid, "start": start, "duration": dur, "track": "GEOMETRY", "op": "energy_disc", "ease": "linear",
            "params": {"radius": radius, "segments": 64, "alpha": alpha, "spin": spin, "style": style, "axis": "z",
                       "color": color, "fade_in": 25, "fade_out": 20}}


def arc(eid, start, dur, radius, color, count=8, speed=1.6, jitter=0.5):
    return {"id": eid, "start": start, "duration": dur, "track": "VFX", "op": "arc", "ease": "linear",
            "params": {"radius": radius, "count": count, "jitter": jitter, "alpha": 0.9, "speed": speed, "color": color}}


def particles(eid, start, dur, particle, count, radius, speed=0.03):
    return {"id": eid, "start": start, "duration": dur, "track": "VFX", "op": "particles", "ease": "linear",
            "params": {"particle": particle, "count": count, "radius": radius, "speed": speed, "y_offset": 0.2}}


def sound(eid, start, snd, vol=0.8, pitch=1.0):
    return {"id": eid, "start": start, "duration": 1, "track": "AUDIO", "op": "sound", "params": {"sound": snd, "volume": vol, "pitch": pitch}}


def make(eid, name, params, timeline, duration=600, loop=True, perms=None, budgets=None):
    return {"schema": "ai_items:effect/v1", "id": eid, "revision": 1, "metadata": {"name": name},
            "duration_ticks": duration, "loop": loop, "parameters": params,
            "requirements": {"permissions": perms or ["VFX_PLAY"]},
            "budgets": budgets or {"max_particles": 600, "max_geometry": 12000, "max_world_blocks": 0},
            "resources": [], "timeline": timeline}


TEMPLATES = [
    make("ai_items:ember_gate", "余烬之门", {"c1": "#FF7A3C", "c2": "#FFD36E", "c3": "#B3261E"}, [
        ring("r_outer", 0, 600, 3.5, 0.18, "$c1", 1.4, tilt=0, pulse=0.5),
        ring("r_inner", 0, 600, 2.6, 0.14, "$c2", -1.9, tilt=10, pulse=0.35),
        ring("r_cross", 0, 600, 3.0, 0.10, "$c3", 0.8, axis="x", tilt=45, alpha=0.55),
        disc("flame_surface", 0, 600, 2.2, "$c3", -1.0, "vortex", 0.45),
        arc("fire_arcs", 0, 600, 3.1, "$c2", 6, 1.2, 0.7),
        particles("embers", 0, 600, "flame", 240, 3.2, 0.04),
        sound("open_s", 0, "minecraft:block.respawn_anchor.charge", 0.9, 1.1),
    ]),
    make("ai_items:verdant_gate", "翠境之门", {"c1": "#4BE38A", "c2": "#B6FF8C", "c3": "#1F7A4C"}, [
        ring("r_outer", 0, 600, 3.3, 0.16, "$c1", 1.0, tilt=0, pulse=0.4),
        ring("r_inner", 0, 600, 2.4, 0.12, "$c2", -1.4, tilt=-12, pulse=0.3),
        ring("r_side", 0, 600, 2.9, 0.12, "$c3", 0.65, axis="x", tilt=60, alpha=0.5),
        disc("leaf_web", 0, 600, 2.1, "$c1", -0.7, "web", 0.4),
        arc("wind_arcs", 0, 600, 2.9, "$c2", 5, 1.0, 0.4),
        particles("spores", 0, 600, "happy_villager", 200, 3.0, 0.025),
        sound("open_s", 0, "minecraft:block.amethyst_block.resonate", 0.8, 1.4),
    ]),
    make("ai_items:machine_gate", "机械星门", {"c1": "#7FE8FF", "c2": "#D6F7FF", "c3": "#5C7CFF"}, [
        ring("r_outer", 0, 600, 3.7, 0.12, "$c1", 2.2, tilt=0, pulse=0.25),
        ring("r_mid", 0, 600, 3.1, 0.10, "$c2", -3.0, tilt=0, pulse=0.2, alpha=0.65),
        ring("r_inner", 0, 600, 2.5, 0.15, "$c3", 1.7, tilt=0, pulse=0.3),
        ring("r_gyro1", 0, 600, 3.35, 0.08, "$c3", 1.1, tilt=55, alpha=0.55),
        ring("r_gyro2", 0, 600, 3.35, 0.08, "$c1", -1.4, axis="x", tilt=35, alpha=0.5),
        disc("core_grid", 0, 600, 2.15, "$c1", 0.9, "web", 0.35),
        arc("sparks", 0, 600, 3.2, "$c2", 10, 2.2, 0.5),
        particles("ions", 0, 600, "electric_spark", 260, 3.3, 0.03),
        sound("open_s", 0, "minecraft:block.beacon.activate", 0.8, 1.6),
    ]),
]

if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    for t in TEMPLATES:
        name = t["id"].split(":", 1)[1] + ".json"
        with open(os.path.join(OUT, name), "w", encoding="utf-8") as f:
            json.dump(t, f, ensure_ascii=False, indent=1)
        print("wrote", os.path.join(OUT, name))
