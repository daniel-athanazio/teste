# 📺 Painel TV — app Android para TV Box, TV stick e Android TV

App leve (~30 KB, sem bibliotecas extras) que transforma qualquer aparelho Android ligado na TV num
player de anúncios: **abre sozinho ao ligar**, em **tela cheia**, e se recupera sozinho de quedas.
Feito para aparelhos fracos, como o **TV stick Tomate M10**.

## O que ele faz
- **Abre sozinho quando o aparelho liga** (duas formas: abrir após ligar, ou ser a própria tela inicial do aparelho)
- **Tela cheia de verdade**, sem barras, sem “flash” branco, tela sempre acesa (não entra em descanso)
- **Acha o servidor sozinho** na rede local (botão “Procurar o servidor”), ou aceita o endereço da nuvem
- **Vídeos começam sozinhos, inclusive com som** (opção), sem o ícone de “play” cinza antes de cada vídeo
- **Se recupera sozinho:**
  - sem internet/servidor → mostra “Sem conexão” e tenta de novo (5 s, 10 s… até 30 s); assim que o Wi-Fi volta, reconecta na hora
  - página travou → recarrega (vigia de 3 minutos)
  - navegador interno caiu por falta de memória → é recriado na hora
  - o app fechou com erro → reabre sozinho em 2 segundos
  - a página da TV já se recarrega 1 vez por dia para liberar memória
- **Orientação** paisagem ou retrato (TV em pé), **PIN** opcional para proteger as configurações
- **Controle remoto:** segure **OK** (ou aperte **MENU**, ou **VOLTAR** 5 vezes) para abrir as configurações.
  As outras teclas não fazem nada, então ninguém fecha o painel sem querer. Em tela touch: segure o dedo por 3 s.
- No painel, cada tela mostra se está usando o **App Android** (e a versão) ou um navegador comum.

## Instalar no TV stick / TV Box (ex.: Tomate M10)
1. No aparelho, permita instalar apps de fora da loja:
   *Configurações → Segurança (ou Apps) → Fontes desconhecidas / Instalar apps desconhecidos* → ative para o navegador ou para o **Downloader**.
2. Baixe o app: abra no navegador do aparelho **`http://<endereço do servidor>/app`**
   (ex.: `http://192.168.0.10:8080/app`). Se o aparelho não tiver navegador, instale o app **Downloader** (Play Store) e digite o mesmo endereço nele.
3. Instale e abra o **Painel TV**. Ele procura o servidor na rede; escolha-o (ou digite o endereço) e clique em **Salvar e abrir o painel**.
4. A TV mostra o **código de 6 números**: cadastre-o no painel em **Telas → Adicionar tela**. Pronto.

### Para abrir sozinho ao ligar (escolha um)
- **⭐ Recomendado — “Usar como tela inicial”** (botão nas configurações do app): o aparelho liga direto no painel,
  sem passar pelo menu. É o mais rápido e o que funciona em todos os TV sticks/boxes Android comuns.
  Para voltar ao menu normal: segure OK → *Configurações do Android → Apps → Apps padrão → Tela inicial*.
- **“Permitir abrir ao ligar”** (Android 10 ou mais novo): libera a permissão *“sobrepor a outros apps”*.
  Se o aparelho não tiver essa tela, use a opção acima ou, por um computador com ADB:
  `adb shell appops set br.com.painelanuncios.tv SYSTEM_ALERT_WINDOW allow`
- Android 9 ou mais antigo: já abre sozinho, sem fazer nada.

### Dicas para aparelhos fracos (Tomate M10 e similares)
- Atualize o **“Android System WebView”** na Play Store, se aparecer: versões antigas são mais lentas e travam em vídeo.
- Prefira vídeos **MP4 (H.264) em 720p ou 1080p** e com no máximo uns 8 Mbps. 4K e H.265 pesam demais nesses aparelhos.
- Imagens em **1920×1080** (não precisa mais que isso) e em **JPG**.
- Desative o **protetor de tela/descanso** do aparelho, se houver (o app já mantém a tela acesa, mas alguns aparelhos insistem).
- Ligue o **HDMI-CEC** na TV (Anynet+, SimpLink, Bravia Sync…) para o stick ligar a TV e trocar a entrada sozinho.
- Use o **Wi-Fi 5 GHz** ou cabo de rede, se o aparelho tiver, e um IP fixo para o servidor.

### Configurar vários aparelhos rápido (instaladores)
Com ADB, dá para instalar e já apontar para o servidor, sem mexer no controle:
```sh
adb install painel-tv.apk
adb shell am start -n br.com.painelanuncios.tv/.MainActivity --es url http://192.168.0.10:8080
adb shell appops set br.com.painelanuncios.tv SYSTEM_ALERT_WINDOW allow
```
Ou compile um APK com o endereço do cliente já embutido: `./compilar.sh https://anuncios.cliente.com.br`.

## 🔄 Atualização automática
O app se atualiza sozinho. Fluxo:

1. **Você** gera a nova versão (`./compilar.sh`, depois de aumentar `versionCode`/`versionName` em `app/build.gradle`)
   e publica o APK no **servidor de licenças → “App Android das TVs” → Publicar nova versão**.
2. **O sistema de cada cliente** confere o servidor de licenças a cada 6 horas, baixa a versão nova
   (conferindo pacote, versão e SHA-256) e passa a oferecê-la em `http://<servidor>/app`.
3. **Cada TV** pergunta ao sistema do cliente 1 minuto depois de ligar e depois a cada 6 horas;
   se houver versão nova, baixa, confere o SHA-256 e instala. O Android só aceita se o APK estiver assinado
   com a **mesma chave** (proteção contra APK falso). Depois de instalar, o app reabre sozinho.

Como a instalação acontece em cada aparelho:

| Aparelho | O que acontece |
|---|---|
| **Android 12 ou mais novo** | Instala **sozinho, sem perguntar nada**. |
| **Android 8 a 11** (ex.: maioria dos TV sticks) | O Android mostra **“Deseja instalar esta atualização?”**: alguém aperta **Instalar** no controle. Se ninguém responder em 2 minutos, os anúncios voltam e o app pergunta de novo no dia seguinte. |
| **Modo administrador** (qualquer versão, opcional) | Instala **sozinho, sem perguntar nada**, e o app fica fixo como tela inicial. |

**Primeira vez (Android 8+):** nas configurações do app, clique em **“Permitir atualizações automáticas”** e ative
*Instalar apps desconhecidos* para o Painel TV. Sem isso o app só avisa que há versão nova.

**Modo administrador (atualizações 100% silenciosas em qualquer Android):** num aparelho **sem conta Google cadastrada**
(ou recém-restaurado), conecte por ADB e rode uma única vez:
```sh
adb shell dpm set-device-owner br.com.painelanuncios.tv/.Admin
```
Para desfazer: configurações do app → **Sair do modo administrador do aparelho**.

Nos painéis, cada TV mostra a versão do app; no painel do cliente aparece “atualização pendente” enquanto a TV não atualiza,
e no servidor de licenças você vê **quantas TVs estão em cada versão**.

## Compilar
Requisitos: JDK 17+ e Android SDK (platform 34, build-tools 34).
```sh
cd android-tv
./compilar.sh                     # gera e copia para public/downloads/painel-tv.apk
./compilar.sh https://anuncios.cliente.com.br   # com o endereço do servidor embutido
```

### ⚠️ Chave de assinatura
O APK é assinado com a chave em `assinatura/painel-tv.jks` (a senha fica em `assinatura/assinatura.properties`).
Essa pasta **não vai para o Git**. **Guarde esses dois arquivos em lugar seguro:** para atualizar o app nos aparelhos
sem desinstalar, as próximas versões precisam ser assinadas com a **mesma chave**. Sem ela, será preciso desinstalar
e instalar de novo em cada aparelho (e cadastrar a tela de novo).
