"""Configura ~/.claude (hooks, env, CLAUDE.md). Uso: setup.py <dir .claude> <comando python>"""
import json, shutil, sys
from pathlib import Path
c, py = Path(sys.argv[1]), sys.argv[2]
sk = c.as_posix() + "/skills"
f = c / "settings.json"
s = json.loads(f.read_text(encoding="utf-8")) if f.exists() else {}
h = s.setdefault("hooks", {})
def add(ev, cmd, matcher="", key=None):
    lst = h.setdefault(ev, [])
    for e in lst:  # remove versões antigas do mesmo script
        e["hooks"] = [x for x in e.get("hooks", []) if not key or key not in x.get("command", "") or x.get("command") == cmd]
    lst[:] = [e for e in lst if e["hooks"]]
    if not any(x.get("command") == cmd for e in lst for x in e["hooks"]):
        lst.append({"matcher": matcher, "hooks": [{"type": "command", "command": cmd}]})
add("SessionStart", f'{py} "{sk}/skill-select/scripts/select.py" --quiet', key="select.py")
add("SessionStart", f'{py} "{sk}/token-diet/scripts/diet.py" --apply --quiet', key="diet.py")
if shutil.which("rtk") and not any("rtk hook" in x.get("command", "") for e in h.get("PreToolUse", []) for x in e["hooks"]):
    add("PreToolUse", "rtk hook claude", "Bash")
s.setdefault("env", {}).setdefault("CLAUDE_AUTOCOMPACT_PCT_OVERRIDE", "60")
f.write_text(json.dumps(s, indent=2), encoding="utf-8")
md = c / "CLAUDE.md"; t = md.read_text(encoding="utf-8") if md.exists() else ""
if "<!-- token-diet -->" not in t:
    md.write_text(t + """
<!-- token-diet -->
# Economia de tokens
Respostas curtas, resultado primeiro. Leia só trechos necessários e guarde um resumo
curto, não o conteúdo. Varreduras amplas: agente Explore. Mudou de assunto: sugira /clear.
Use só as skills listadas; se faltar uma: skill-select --need "<tarefa>".
""", encoding="utf-8")
