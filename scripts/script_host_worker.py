#!/usr/bin/env python3
"""AI Content Runtime 0.12 ScriptHost worker (restricted Python probe).

stdin: {"script": "...", "snapshot": {...}, "max_actions": 8}
stdout: {"ok": true, "logs": [...], "actions": [{"type": "entity_move", ...}]}
脚本不能 import / 访问文件网络 / 读取 dunder；只能读 snapshot 并调用 emit()/log()。
由 Java 端外部进程隔离 + 超时 kill 强制执行预算。
"""
import ast
import json
import sys

FORBIDDEN_CALLS = {
    "open", "eval", "exec", "compile", "input", "__import__", "getattr", "setattr", "delattr",
    "globals", "locals", "vars", "dir", "type", "object", "memoryview", "breakpoint", "help",
    "exit", "quit", "super", "classmethod", "staticmethod",
}
ALLOWED_CALLS = {
    "emit", "log", "len", "range", "min", "max", "abs", "sum", "enumerate", "str", "int", "float",
    "bool", "list", "dict", "tuple", "set", "round", "sorted", "zip", "reversed", "any", "all",
    "print", "isinstance",
}


class Checker(ast.NodeVisitor):
    def __init__(self):
        self.errors = []

    def visit_Import(self, node):
        self.errors.append("import forbidden")

    def visit_ImportFrom(self, node):
        self.errors.append("import forbidden")

    def visit_ClassDef(self, node):
        self.errors.append("class definition not allowed")

    def visit_Global(self, node):
        self.errors.append("global not allowed")

    def visit_Nonlocal(self, node):
        self.errors.append("nonlocal not allowed")

    def visit_Attribute(self, node):
        if node.attr.startswith("_"):
            self.errors.append("private attribute access forbidden: " + node.attr)
        self.generic_visit(node)

    def visit_Name(self, node):
        if node.id.startswith("__"):
            self.errors.append("dunder name forbidden: " + node.id)
        self.generic_visit(node)

    def visit_Call(self, node):
        f = node.func
        if isinstance(f, ast.Name):
            if f.id in FORBIDDEN_CALLS:
                self.errors.append("forbidden call: " + f.id)
            elif f.id not in ALLOWED_CALLS:
                self.errors.append("call not allowed in probe: " + f.id)
        elif isinstance(f, ast.Attribute):
            if f.attr.startswith("_"):
                self.errors.append("private method call forbidden")
        else:
            self.errors.append("indirect call not allowed")
        self.generic_visit(node)


def main():
    try:
        req = json.loads(sys.stdin.read())
    except Exception as e:
        print(json.dumps({"ok": False, "error": "bad request: " + str(e)}))
        return
    script = req.get("script", "")
    snapshot = req.get("snapshot", {})
    max_actions = int(req.get("max_actions", 8))
    if not isinstance(script, str) or len(script) > 16384:
        print(json.dumps({"ok": False, "error": "script must be <= 16KB string"}))
        return
    try:
        tree = ast.parse(script, filename="<ai_script>", mode="exec")
    except SyntaxError as e:
        print(json.dumps({"ok": False, "error": "syntax error: " + str(e)}))
        return
    checker = Checker()
    checker.visit(tree)
    defined = {n.name for n in tree.body if isinstance(n, ast.FunctionDef)}
    errors = []
    for err in checker.errors:
        if err.startswith("call not allowed in probe: "):
            name = err.split(": ", 1)[1]
            if name in defined:
                continue
        errors.append(err)
    if errors:
        print(json.dumps({"ok": False, "error": "; ".join(sorted(set(errors))[:6])}))
        return

    logs = []
    actions = []

    def log(*args):
        if len(logs) < 32:
            logs.append(" ".join(str(a) for a in args)[:300])

    def emit(action_type, **params):
        if len(actions) >= max_actions:
            log("action budget exceeded, dropped:", action_type)
            return False
        if not isinstance(action_type, str) or action_type not in ("entity_move", "entity_look"):
            log("unknown action:", action_type)
            return False
        item = {"type": action_type}
        for k, v in params.items():
            if k.startswith("_"):
                continue
            if isinstance(v, (int, float, str, bool)):
                item[k] = v
            else:
                item[k] = str(v)[:100]
        actions.append(item)
        return True

    safe_builtins = {
        "len": len, "range": range, "min": min, "max": max, "abs": abs, "sum": sum,
        "enumerate": enumerate, "str": str, "int": int, "float": float, "bool": bool,
        "list": list, "dict": dict, "tuple": tuple, "set": set, "round": round,
        "sorted": sorted, "zip": zip, "reversed": reversed, "any": any, "all": all,
        "print": log, "isinstance": isinstance, "True": True, "False": False, "None": None,
    }
    env = {"__builtins__": safe_builtins, "snapshot": snapshot, "log": log, "emit": emit}
    try:
        exec(compile(tree, "<ai_script>", "exec"), env, env)
    except Exception as e:
        print(json.dumps({"ok": False, "error": "runtime error: " + type(e).__name__ + ": " + str(e)[:300], "logs": logs, "actions": actions}))
        return
    print(json.dumps({"ok": True, "logs": logs, "actions": actions}, ensure_ascii=False))


if __name__ == "__main__":
    main()
