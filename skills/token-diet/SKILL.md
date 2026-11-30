---
name: token-diet
description: Reduz consumo de tokens - desativa skills duplicadas/fora de uso, encurta descrições, resume entradas grandes. Use quando falar em tokens, contexto cheio, custo ou "token-diet".
---

# token-diet

## Regras de resposta (sempre)
- Responda curto: resultado primeiro, sem repetir o pedido, sem resumo final redundante.
- Entrada grande (arquivo, log, página): leia só o trecho necessário (`offset/limit`, `rtk read`, `rtk grep`, `rtk smart <arquivo>`) e guarde para si um resumo de 3–5 linhas, não o conteúdo.
- Varredura ampla do código: delegue ao agente `Explore` e use só a conclusão.
- Saídas de comandos: deixe o hook `rtk` condensar; nunca `cat` arquivo inteiro sem necessidade.
- Ao trocar de assunto, sugira `/clear`; em sessão longa, `/compact`.

## Limpeza de skills
```bash
python3 ~/.claude/skills/token-diet/scripts/diet.py            # relatório
python3 ~/.claude/skills/token-diet/scripts/diet.py --apply    # aplica
python3 ~/.claude/skills/token-diet/scripts/diet.py --restore  # desfaz tudo
```
`--apply` move para `~/.claude/skills-disabled/` as skills listadas em `disable.txt` e as duplicadas, e corta descrições acima de 250 caracteres (com backup). Vale a partir da próxima sessão.
