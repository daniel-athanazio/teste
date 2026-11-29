# 📺 Painel de Anúncios

Sistema para exibir **anúncios em imagem, vídeo e texto** no navegador de **Smart TVs, TV Boxes e monitores**.
Pode ser instalado num **computador central da loja** (rede local) ou num **servidor na nuvem** (TVs em qualquer lugar,
pela internet). Os anúncios podem ser enviados pelo painel ou **pelo celular**, escaneando um **QR code**.

> **Também neste repositório:** [⏱️ Ponto Eletrônico](ponto/) — relógio de ponto com reconhecimento facial ou PIN, comprovante, espelho e AFD (Portaria 671/2021).

## Recursos
- Imagens (JPG, PNG, GIF, WebP), vídeos (MP4, WebM, MOV) e **anúncios de texto**
- **Telas identificadas**: cada TV é cadastrada com um nome (ex.: “TV do caixa”, “TV Box vitrine”)
- **Anúncio em todas as telas ou só em algumas** (ex.: só na TV X, ou na TV X e na TV Z)
- **Alerta de tela offline** no painel, com horário de monitoramento configurável
- **Licença com ativação online**, renovada automaticamente no servidor de licenças do fornecedor
- **Senha de acesso** ao painel
- **Previsão do tempo e notícias** intercaladas com os anúncios
- **Posts do Instagram e do Facebook** entram sozinhos na TV
- **Data/hora de início e fim** e **duração na tela** de cada anúncio
- Player compatível com navegadores antigos de TV, com transição suave

---

## Como funciona a segurança

| O quê | Como é protegido |
|---|---|
| **Painel** | Senha (mínimo 8 caracteres). Bloqueia por 15 min após 8 tentativas erradas. Trocar a senha desconecta os outros aparelhos. |
| **Primeiro acesso** | Só é possível com uma **chave de licença válida**. Ninguém de fora consegue “tomar” um sistema recém-instalado na nuvem. |
| **TVs** | Cada TV é cadastrada pelo painel digitando o **código de 6 números** que aparece nela. TV não cadastrada não recebe nada. |
| **Arquivos de mídia** | Só podem ser abertos pelo painel logado ou por uma TV cadastrada. |
| **QR de envio pelo celular** | Só permite **enviar** anúncios (não vê, não edita, não apaga). Pode ser trocado a qualquer momento no painel. |
| **Licença** | Assinada digitalmente pelo servidor de licenças (Ed25519). Não dá para editar o arquivo para aumentar telas ou validade. |

---

## Licenças (para o fornecedor)

A pasta [`servidor-licencas/`](servidor-licencas) é um sistema à parte, que roda no **seu servidor**.
Nele você cria as chaves dos clientes, define a validade e o número de telas, renova, bloqueia e libera instalações.

1. Suba o servidor de licenças (veja [servidor-licencas/README.md](servidor-licencas/README.md)).
2. No painel de licenças, clique em **Baixar licenca-config.json**.
3. Coloque esse arquivo na pasta do Painel de Anúncios **antes de entregar ao cliente**.
4. Crie uma chave para o cliente (**Gerar chave**) e envie a ele.

Como a licença funciona no cliente:
- No primeiro acesso, o cliente digita a chave; o sistema a ativa no seu servidor. **Cada chave vale para uma instalação.**
- A licença é **renovada a cada 6 horas**. Se você **bloquear** ou **não renovar** a chave, as TVs param em até 6 horas
  (ou no vencimento), mostrando “Exibição pausada”.
- Sem internet, o sistema continua funcionando por até **7 dias** (configurável) e avisa no painel antes de parar.
- O limite de telas da licença é aplicado no cadastro de TVs.
- O sistema do cliente envia a situação das TVs ao seu servidor **a cada minuto**. Você acompanha **todos os clientes num só painel**
  e recebe avisos por **Telegram, WhatsApp, e-mail ou webhook** quando uma TV cai ou o sistema de um cliente para de responder
  (veja [Central de monitoramento](servidor-licencas/README.md#-central-de-monitoramento)).

> **Limite desta proteção:** o código do sistema é JavaScript, que alguém com conhecimento técnico e acesso ao computador
> poderia modificar para pular a verificação. Para dificultar isso, distribua o sistema compilado/ofuscado
> (por exemplo, empacotado como executável) ou prefira a instalação na nuvem, que fica sob o seu controle.

---

## Instalação local (computador da loja)

### Windows
1. Instale o **Node.js LTS**: https://nodejs.org
2. Copie esta pasta para o computador (ex.: `C:\PainelAnuncios`), **com o arquivo `licenca-config.json`**.
3. Dê dois cliques em **`iniciar.bat`**. Na primeira vez ele instala as dependências e abre o painel.
4. No **primeiro acesso**, informe a **chave de licença** e crie a **senha** do painel.
5. (Opcional) Dê dois cliques em **`instalar-inicio-automatico.bat`** para o painel iniciar junto com o Windows.

> Se o Windows perguntar sobre o Firewall, clique em **Permitir acesso** (rede privada); sem isso, as TVs não conseguem acessar.

### Linux / macOS
```sh
./iniciar.sh
```

### Acesso de fora da loja (opcional)
Para TVs em outros endereços acessarem um computador da loja, é preciso liberar a porta 8080 no roteador
(redirecionamento de porta) e, de preferência, usar um domínio com HTTPS. Na maioria dos casos, é mais simples e seguro
usar a **instalação na nuvem**.

---

## Instalação na nuvem (servidor/VPS)

Requisitos: um servidor Linux com **Docker** e um **domínio** apontando para o IP do servidor (ex.: `anuncios.minhaloja.com.br`).
O HTTPS é configurado automaticamente (Let's Encrypt, via Caddy).

```sh
git clone <este repositório> painel && cd painel
cp /caminho/licenca-config.json .        # arquivo do servidor de licenças
DOMINIO=anuncios.minhaloja.com.br docker compose up -d
```

Depois, abra `https://anuncios.minhaloja.com.br`, informe a chave de licença e crie a senha.
Os dados ficam na pasta `dados/` do servidor (faça backup dela).

---

## Como usar

### 1. Cadastrar as TVs
1. Na TV / TV Box, abra o navegador e digite o endereço que aparece no painel em **“Exibir na TV”**
   (ex.: `http://192.168.0.10:8080/tv` ou `https://anuncios.minhaloja.com.br/tv`).
2. A TV mostra um **código de 6 números**.
3. No painel, em **Telas → Adicionar tela**, digite o código e dê um nome (ex.: “TV X”). Pronto: a TV começa a exibir.

A TV fica cadastrada mesmo se for desligada ou se o navegador for fechado. Aperte **OK** no controle para tela cheia.

### App Android para TV Box / TV stick (abre sozinho ao ligar)
Em aparelhos Android (TV Box, TV stick como o Tomate M10, TVs com Android/Google TV), instale o app **Painel TV**:
no aparelho, abra `http://<servidor>/app` para baixar. Ele abre sozinho ao ligar, em tela cheia, acha o servidor na rede
e se recupera sozinho de quedas. Veja o passo a passo em [android-tv/README.md](android-tv/README.md).

### 2. Monitorar as telas
- A seção **Telas** mostra cada TV: 🟢 online / 🔴 offline, último contato, o que está exibindo agora e o IP.
- Se uma TV monitorada ficar **mais de ~1 minuto sem dar sinal**, aparece uma **faixa vermelha** no topo do painel
  (e o título da aba muda para ⚠️), em qualquer aparelho em que o painel estiver aberto.
- Em **Horário de alerta**, defina o horário de funcionamento (ex.: 08:00 às 22:00) para não receber alertas com a loja fechada.
- Desmarque **Alertar** em uma TV específica que fica desligada de propósito.

### 3. Criar anúncios
- No painel ou pelo celular (QR **“Enviar pelo celular”**), escolha foto/vídeo ou escreva um texto.
- Em **Exibir em**, deixe **“Todas as telas”** ou desmarque e escolha só as telas desejadas (ex.: TV X e TV Z).
- Defina início, fim e duração. O anúncio aparece nas TVs em até 20 segundos.
- Na lista de anúncios, dá para mudar as telas de um anúncio a qualquer momento.

### Dicas
- **Som nos vídeos:** por padrão os vídeos tocam sem som (os navegadores de TV bloqueiam autoplay com som). Para tentar com som, use `/tv?som=1`.
- **Endereço fixo:** na instalação local, reserve no roteador um IP fixo para o computador.
- **Endereço público:** em **Acesso e segurança**, informe o domínio; ele passa a aparecer nos QR codes e para as TVs.
- **Vídeos:** prefira MP4 (H.264), que funciona em praticamente todas as TVs.
- **Esqueceu a senha?** No computador/servidor, rode `npm run redefinir-senha` e abra o painel: ele pedirá a chave de licença e uma nova senha.
- Os arquivos e a configuração ficam na pasta `data/` (ou `dados/` na nuvem). Faça backup dela.

## Previsão do tempo e notícias
No painel, seção **Previsão do tempo e notícias** (o computador precisa de internet):

- **Previsão do tempo:** digite a cidade. A tela mostra a temperatura agora, a sensação térmica, a umidade, o vento e a previsão de 4 dias com a chance de chuva. Os dados vêm do [Open-Meteo](https://open-meteo.com), que não exige cadastro, e são atualizados a cada 30 minutos.
- **Notícias:** escolha as fontes (G1, G1 Economia, ge Esportes, Google Notícias ou qualquer outro endereço RSS). Cada tela mostra uma manchete com foto e resumo. As notícias são atualizadas a cada 15 minutos.
- **Intercalar:** escolha mostrar 1 tela informativa a cada 1, 2, 3, 4 ou 5 anúncios, ou só quando não houver anúncios. As telas alternam entre tempo e notícia.
- Se não houver nenhum anúncio no ar, a TV fica alternando só tempo e notícias.

> O plano gratuito do Open-Meteo é para uso **não comercial**. Para uso em estabelecimento comercial, a Open-Meteo oferece um plano pago com uma chave própria; veja os termos no site.

## Redes sociais
No painel, seção **Redes sociais** (o computador precisa estar conectado à internet):

| Rede | Funciona? | O que precisa |
|---|---|---|
| **Instagram** | ✅ Posts do feed (fotos, vídeos/Reels, 1ª foto do carrossel) | Conta **Profissional** (Empresa ou Criador) e um token de acesso gerado em developers.facebook.com. O painel renova o token sozinho. |
| **Facebook** | ✅ Posts de uma **Página** (texto, foto, vídeo) | ID da Página e um token de acesso da Página (permissão `pages_read_engagement`). Perfis pessoais não são suportados pela Meta. |
| **WhatsApp** | ❌ Não automático | O WhatsApp não oferece nenhuma forma de outros programas lerem os Status. Salve a foto/vídeo e envie pelo QR code do celular. |

O passo a passo para conseguir cada token aparece no próprio painel (“Como conseguir o token”).

- O painel verifica posts novos a cada 10 minutos (ou clique em **Sincronizar agora**).
- Cada post fica no ar por um número de dias configurável e depois sai sozinho.
- Um post importado que você excluir não volta.
- Os Stories do Instagram **não** são importados, só os posts do feed.
- Os tokens ficam salvos só no computador, em `data/config.json`.

## Estrutura
```
server.js          servidor (Express) — API, upload, QR codes
licenca.js         ativação e renovação da licença
seguranca.js       senha, sessões e limite de tentativas
telas.js           cadastro de telas, status online/offline
social.js          importação de posts do Instagram e do Facebook
info.js            previsão do tempo (Open-Meteo) e notícias (RSS)
public/tv.html     player da TV
public/admin.html  painel de gerenciamento
public/upload.html página de envio pelo celular
public/login.html  login e primeiro acesso
servidor-licencas/ servidor de licenças (roda no servidor do fornecedor)
Dockerfile, docker-compose.yml, Caddyfile   instalação na nuvem
android-tv/        app Android "Painel TV" (TV Box / TV stick)
public/downloads/  APK pronto, baixado pelas TVs em http://<servidor>/app
public/form.js     formulário de envio (compartilhado)
data/              anúncios, mídias, telas, licença e configuração (criado na primeira execução)
```
