# 🔑 Servidor de Licenças — Painel de Anúncios

Roda no **servidor do fornecedor**. Emite as chaves dos clientes e ativa e renova as licenças, que são assinadas digitalmente.

## Instalar (com Docker + HTTPS automático)
Requisitos: servidor Linux com Docker e um domínio apontando para ele (ex.: `licencas.seudominio.com.br`).

```sh
cd servidor-licencas
DOMINIO=licencas.seudominio.com.br SETUP_CODE=escolha-um-codigo-secreto docker compose up -d
```

Abra `https://licencas.seudominio.com.br`, digite o **SETUP_CODE** e crie a senha do painel.
O `SETUP_CODE` impede que outra pessoa crie a senha antes de você.

### Sem Docker
```sh
npm install --omit=dev
PUBLIC_URL=https://licencas.seudominio.com.br SETUP_CODE=... node server.js   # porta 9090
```
Coloque um proxy com HTTPS na frente (Nginx, Caddy etc.) e defina `TRUST_PROXY=1`.

## Usar
1. **Baixar licenca-config.json:** coloque este arquivo na pasta do Painel de Anúncios antes de entregar ao cliente.
   Ele contém o endereço deste servidor e a chave pública que confere as licenças.
2. **Gerar chave:** informe o cliente, a validade e o máximo de telas, e envie a chave (`PA-XXXX-XXXX-XXXX-XXXX`) ao cliente.
3. Na lista de licenças você acompanha cada cliente: situação, validade, telas, computador ativado e último contato.

| Ação | Efeito no cliente |
|---|---|
| **+30 dias / +1 ano** ou mudar a data | Renova a validade. O cliente recebe na próxima verificação (a cada 6 h), ou na hora, se clicar em “Verificar agora”. |
| **Máx. de telas** | Limita quantas TVs o cliente consegue cadastrar. |
| **Bloquear** | As TVs do cliente param em até 6 horas. **Desbloquear** volta ao normal. |
| **Liberar instalação** | Permite ativar a mesma chave em outro computador ou servidor (ex.: troca de PC). |
| **Excluir** | A chave deixa de existir; as TVs param em até 6 horas. |

## Configurações (variáveis de ambiente)
| Variável | Padrão | Para que serve |
|---|---|---|
| `PUBLIC_URL` | `http://localhost:9090` | Endereço público deste servidor (vai no licenca-config.json). |
| `SETUP_CODE` | — | Código exigido para criar a senha no primeiro acesso. |
| `CARENCIA_DIAS` | `7` | Por quantos dias o app do cliente funciona sem conseguir falar com este servidor. |
| `PORT` | `9090` | Porta. |
| `TRUST_PROXY` | — | Use `1` atrás de um proxy HTTPS. |

## ⚠️ Backup
Faça backup da pasta `data/` (ou `dados/` no Docker), principalmente de **`chave-privada.pem`**.
Se ela for perdida, as licenças emitidas param de ser renovadas e será preciso gerar um novo `licenca-config.json`
para **todos** os clientes. Nunca compartilhe a chave privada.
