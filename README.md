# claude-token-diet

Reduz o consumo de tokens do Claude Code:
- **skill-select**: analisa o projeto e deixa ativas só as skills necessárias.
- **token-diet**: desativa skills duplicadas, encurta descrições, regras de resposta enxuta.
- Hook do **RTK** (se instalado) e compactação automática em 60% do contexto.

## Instalar
Windows (Prompt de Comando ou PowerShell; precisa do Python 3):
```
powershell -ExecutionPolicy Bypass -c "irm https://raw.githubusercontent.com/daniel-athanazio/teste/token-diet/install.ps1 | iex"
```
macOS / Linux:
```bash
curl -fsSL https://raw.githubusercontent.com/daniel-athanazio/teste/token-diet/install.sh | bash
```
Nuvem (claude.ai/code): cole a mesma linha no *setup script* do ambiente.

Desfazer: `python3 ~/.claude/skills/skill-select/scripts/select.py --all` e
`python3 ~/.claude/skills/token-diet/scripts/diet.py --restore`.
