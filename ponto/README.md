# ⏱️ Ponto Eletrônico

Controle de ponto para equipes pequenas. Um **tablet ou celular na parede** funciona como relógio de ponto:
o colaborador olha para a câmera e o ponto é registrado em cerca de 2 segundos. Se o rosto não for
reconhecido, dá para usar um **PIN**.

Segue a **Portaria MTP 671/2021** (programa de tratamento de registro de ponto, o REP-P): NSR, hash encadeado,
comprovante, AFD, espelho e ajustes com justificativa. Também segue a **LGPD** (termo de consentimento da biometria,
eliminação do dado e prazo para guardar as fotos).

## Como funciona a identificação

| | Como é feito |
|---|---|
| **Reconhecimento facial** | O tablet lê o rosto e calcula um *descritor* (128 números). **Quem identifica a pessoa é o servidor**, que compara esse descritor com os cadastrados. O tablet não guarda biometria nenhuma. |
| **Rigor** | A semelhança precisa ser alta, e o servidor recusa quando dois colaboradores ficam parecidos demais (empate). O rigor pode ser ajustado em *Empresa e arquivos*. |
| **Foto de cada marcação** | Cada registro guarda uma foto pequena, que o administrador vê na aba *Marcações*. Isso inibe alguém bater o ponto pelo colega com uma foto. |
| **PIN** | É a alternativa à biometria (e obrigatória para quem não consentir com ela). Bloqueia por 15 min após 5 erros. |
| **Duplicidade** | O mesmo colaborador não consegue registrar duas vezes em menos de 1 minuto. |
| **Relógio autorizado** | Só o aparelho ativado pelo link do painel registra ponto. Gerar um novo link desautoriza o aparelho anterior. |
| **Hora** | A hora oficial é sempre a do **servidor**, nunca a do tablet. Deixe o computador com a hora automática ligada. |

## Recursos legais

| Exigência | No sistema |
|---|---|
| **Registros inalteráveis** (Portaria 671) | As marcações ficam num arquivo que só recebe inclusões. Nada é editado nem apagado. |
| **NSR e hash SHA-256** | Cada marcação tem um número sequencial e um hash ligado à marcação anterior. O botão *Verificar integridade* detecta qualquer adulteração do arquivo. |
| **Comprovante de registro** | Aparece na tela com um QR code: o colaborador escaneia e baixa no celular (PDF pela opção imprimir). Traz empregador, CNPJ, local, nome, CPF, data/hora, NSR e hash. Também fica disponível no *Meu ponto*. |
| **Ajustes** (tratamento de ponto) | Esquecimentos e erros são corrigidos **incluindo** ou **desconsiderando** marcações, sempre com justificativa. A original continua guardada, e o espelho mostra o que foi ajustado. |
| **Espelho de ponto** | Mostra o mês com horas previstas, trabalhadas, extras, débitos, saldo e adicional noturno (hora reduzida de 52min30s, das 22h às 5h). |
| **Tolerância** (CLT art. 58 §1º) | Variações de até 10 min no dia não contam como extra nem como desconto. |
| **Alertas da CLT** | Intervalo menor que 1h (art. 71), menos de 11h entre jornadas (art. 66), mais de 2h extras (art. 59), marcação ímpar, falta. |
| **Banco de horas** (CLT art. 59 §§ 2º, 5º e 6º) | Horas a mais viram crédito, e horas a menos ou folgas descontam dos créditos **mais antigos primeiro**. Cada crédito vence no fim do prazo (6 meses no acordo individual, até 12 no coletivo). O que vencer aparece como **a pagar como extra**, com aviso do que vence em 30 dias. Só participa quem tem o acordo assinado (há um modelo para imprimir). |
| **Folgas e abonos** | *Folga compensatória* desconta o dia do banco. *Abono* (atestado, licença) não cobra o dia. Os dois exigem justificativa e podem ser cancelados com motivo. |
| **Pagamento de horas** | Horas pagas na folha, saldo inicial e ajustes entram como lançamentos com justificativa. O pagamento quita primeiro as horas vencidas e não pode passar do crédito existente. |
| **Assinatura do espelho** | O colaborador confere o mês no *Meu ponto* e assina com o PIN. Se houver ajuste depois, o painel avisa que a assinatura perdeu a validade. |
| **AFD** | O Arquivo Fonte de Dados sai no leiaute do Anexo V (registros tipo 1, 5, 7 e 9), em ISO-8859-1. |
| **LGPD** | A biometria só é cadastrada com o termo de consentimento assinado (há um modelo para imprimir). O PIN é a alternativa. A biometria é apagada no desligamento ou quando o colaborador pedir. As fotos são apagadas após o prazo configurado (padrão: 365 dias). |

### ⚠️ O que fica por conta da empresa

- **Empresas com até 20 empregados** não são obrigadas a ter controle de ponto (CLT art. 74 §2º). Com 3 colaboradores,
  este sistema serve como **controle e prova**. Mesmo assim, é bom seguir o formato oficial, porque ele dá força ao registro numa ação trabalhista.
- Para ser um **REP-P formal**, o programa precisa de **registro no INPI** e de um **atestado técnico** do desenvolvedor,
  e o AFD precisa ser **assinado digitalmente** com certificado ICP-Brasil (arquivo `.p7s`). Os campos do registro no INPI
  e do desenvolvedor já existem em *Empresa e arquivos*.
- O **AEJ** (Arquivo Eletrônico de Jornada) ainda **não** é gerado. Antes de usar o AFD numa fiscalização, valide o arquivo no validador do MTE.
- Jornadas que **viram a meia-noite** (turno noturno) não são calculadas no espelho. O sistema considera entrada e saída no mesmo dia.
- Confira o modelo do termo de consentimento e as regras de jornada com o seu contador ou advogado.

## Instalação

Requer **Node.js 18 ou superior** num computador da loja (o mesmo que fica ligado).

- **Windows:** dê dois cliques em `iniciar.bat`.
- **Linux/macOS:** rode `./iniciar.sh`.

O sistema abre em `http://localhost:8090`. No primeiro acesso, crie a senha do administrador.

### Primeiros passos
1. **Empresa e arquivos:** preencha razão social, CNPJ, endereço e feriados.
2. **Colaboradores:** cadastre os 3 colaboradores (nome, CPF, jornada e PIN).
3. Imprima o **termo de consentimento** (link no cadastro do rosto) e peça a assinatura.
4. **Cadastrar rosto:** com a pessoa de frente para a câmera e boa luz, toque em *Capturar*. São feitas 5 leituras.
5. **Relógio:** no tablet, escaneie o QR. O link é `https://IP-do-computador:8443/...`, porque a câmera exige HTTPS.
   Na primeira vez o Chrome avisa que o certificado não é confiável: toque em **Avançado → Continuar**.
   Depois ative a tela cheia (⛶) e deixe o tablet carregando, na altura do rosto.
6. **Banco de horas** (opcional): imprima o acordo (aba *Banco de horas* → modelo) e, depois de assinado, marque *Participa do banco de horas* no cadastro.
   Se o colaborador já tinha saldo de antes, lance o **saldo inicial**.
7. Os colaboradores consultam o ponto, baixam os comprovantes, acompanham o banco de horas e assinam o espelho em `/meu-ponto.html`, com CPF e PIN.

> Se o Windows perguntar sobre o Firewall, clique em **Permitir acesso** (rede privada). Sem isso, o tablet não acessa o computador.

### Configuração (variáveis de ambiente)
| Variável | Padrão | Para quê |
|---|---|---|
| `PORT` | 8090 | Porta HTTP (painel) |
| `HTTPS_PORT` | 8443 | Porta HTTPS (tablet/câmera). O certificado é gerado sozinho em `data/` |
| `HTTPS` | 1 | `0` desliga o HTTPS (por exemplo, quando atrás de um proxy com certificado válido) |
| `DATA_DIR` | `./data` | Onde ficam registros, fotos e configurações. **Faça backup desta pasta.** |
| `TZ_PONTO` | America/Sao_Paulo | Fuso do estabelecimento |

## Arquivos de dados (`data/`)
- `registros.jsonl`: marcações e eventos de empregado (só recebe inclusões, com NSR e hash).
- `ajustes.jsonl`: inclusões e desconsiderações com justificativa (só recebe inclusões).
- `colaboradores.json`, `config.json`, `assinaturas.json`, `fotos/`.

## Teste
```sh
npm test
```
Testa o cálculo do banco de horas e roda o fluxo completo da API: cadastro, reconhecimento, PIN, comprovante, ajustes, banco de horas, espelho, AFD, assinatura e detecção de adulteração.
