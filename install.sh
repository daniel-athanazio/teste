#!/usr/bin/env bash
# Instala token-diet + skill-select no Claude Code (~/.claude). Idempotente.
set -euo pipefail
REPO="${TOKEN_DIET_REPO:-https://github.com/daniel-athanazio/claude-token-diet}"
BRANCH="${TOKEN_DIET_BRANCH:-main}"
C="$HOME/.claude"; mkdir -p "$C/skills"
SRC="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")" 2>/dev/null && pwd || true)"
if [ ! -d "$SRC/skills/skill-select" ]; then
  SRC="$(mktemp -d)"; git clone -q --depth 1 -b "$BRANCH" "$REPO" "$SRC"
fi
for s in token-diet skill-select; do rm -rf "$C/skills/$s"; cp -r "$SRC/skills/$s" "$C/skills/"; done
python3 - "$C" <<'PY'
import json, shutil, sys
from pathlib import Path
c = Path(sys.argv[1]); f = c / "settings.json"
s = json.loads(f.read_text()) if f.exists() else {}
h = s.setdefault("hooks", {})
def add(ev, cmd, matcher=""):
    lst = h.setdefault(ev, [])
    if not any(x.get("command") == cmd for e in lst for x in e.get("hooks", [])):
        lst.append({"matcher": matcher, "hooks": [{"type": "command", "command": cmd}]})
add("SessionStart", "python3 ~/.claude/skills/skill-select/scripts/select.py >/dev/null 2>&1 || true")
add("SessionStart", "python3 ~/.claude/skills/token-diet/scripts/diet.py --apply >/dev/null 2>&1 || true")
if shutil.which("rtk"): add("PreToolUse", "rtk hook claude", "Bash")
s.setdefault("env", {}).setdefault("CLAUDE_AUTOCOMPACT_PCT_OVERRIDE", "60")
f.write_text(json.dumps(s, indent=2))
md = c / "CLAUDE.md"; t = md.read_text() if md.exists() else ""
if "<!-- token-diet -->" not in t:
    md.write_text(t + """
<!-- token-diet -->
# Economia de tokens
Respostas curtas, resultado primeiro. Leia só trechos necessários e guarde um resumo
curto, não o conteúdo. Varreduras amplas: agente Explore. Mudou de assunto: sugira /clear.
Use só as skills listadas; se faltar uma: skill-select --need "<tarefa>".
""")
PY
python3 "$C/skills/skill-select/scripts/select.py" >/dev/null 2>&1 || true
python3 "$C/skills/token-diet/scripts/diet.py" --apply >/dev/null 2>&1 || true
command -v rtk >/dev/null || echo "Aviso: rtk não encontrado; hook do RTK não instalado."
echo "token-diet + skill-select instalados. Vale a partir da próxima sessão."
