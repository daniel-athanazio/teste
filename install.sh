#!/usr/bin/env bash
# Instala token-diet + skill-select no Claude Code (Linux/macOS). Idempotente.
set -euo pipefail
REPO="${TOKEN_DIET_REPO:-https://github.com/daniel-athanazio/teste}"
BRANCH="${TOKEN_DIET_BRANCH:-token-diet}"
C="$HOME/.claude"; mkdir -p "$C/skills"
SRC="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")" 2>/dev/null && pwd || true)"
if [ ! -f "$SRC/setup.py" ]; then
  SRC="$(mktemp -d)"; git clone -q --depth 1 -b "$BRANCH" "$REPO" "$SRC"
fi
for s in token-diet skill-select; do rm -rf "$C/skills/$s"; cp -r "$SRC/skills/$s" "$C/skills/"; done
python3 "$SRC/setup.py" "$C" python3
python3 "$C/skills/skill-select/scripts/select.py" --quiet || true
python3 "$C/skills/token-diet/scripts/diet.py" --apply --quiet || true
command -v rtk >/dev/null || echo "Aviso: rtk não encontrado; hook do RTK não instalado."
echo "token-diet + skill-select instalados. Vale a partir da próxima sessão."
