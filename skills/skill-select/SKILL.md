---
name: skill-select
description: Seleciona sozinha só as skills que o projeto precisa e desativa as demais. Use quando precisar de uma skill que não está na lista, ou para ver/alterar a seleção.
---

# skill-select

No início de cada sessão um hook analisa o projeto (arquivos, linguagens, CI, Docker,
testes…) e deixa ativas **apenas** as skills necessárias + o núcleo fixo. As outras vão
para `~/.claude/skills-disabled/.select/` e não gastam tokens.

**Regra:** use somente as skills que aparecem na lista. Não procure outras.

Precisa de uma que foi desativada? Ative pela tarefa (busca por palavras-chave):
```bash
python3 ~/.claude/skills/skill-select/scripts/select.py --need "pentest api"
```
Outros comandos: sem argumentos = reanalisa o projeto atual; `--show` = lista ativas/inativas;
`--all` = reativa todas. Regras ficam em `profiles.json` (sinal do projeto → skills).
