package br.com.painelanuncios.tv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.IntentFilter;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Tela principal: abre a página da TV em tela cheia, num navegador interno (WebView) otimizado
 * para aparelhos fracos. Reconecta sozinho, recarrega se a página travar e recria o navegador se ele cair.
 *
 * Controle remoto: segure OK (ou aperte MENU, ou VOLTAR 5 vezes) para abrir as configurações.
 */
public class MainActivity extends Activity {
    private static final long VIGIA_MS = 30_000;            // verifica a saúde da página
    private static final long SEM_SINAL_MAX_MS = 3 * 60_000; // página sem dar sinal → recarrega
    private static final long SEGURAR_MS = 1_500;           // segurar OK para configurações

    private final Handler h = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private FrameLayout raiz;
    private WebView web;
    private TextView aviso;
    private String carregada = null;
    private volatile long ultimoSinal = 0;
    private volatile boolean sinalVisto = false;
    private boolean falhou = false;
    private int tentativas = 0;
    private boolean configAberta = false;
    private int voltar = 0;
    private long voltarDesde = 0;
    private ConnectivityManager.NetworkCallback redeCb;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);

        // Endereço também pode vir de fora:  adb shell am start -n br.com.painelanuncios.tv/.MainActivity --es url http://192.168.0.10:8080
        String extra = getIntent() != null ? getIntent().getStringExtra("url") : null;
        if (extra != null && !extra.trim().isEmpty()) prefs.salvarUrl(extra);

        raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Color.BLACK);
        setContentView(raiz);

        aviso = new TextView(this);
        aviso.setTextColor(0xFFE5E7EB);
        aviso.setTextSize(22);
        aviso.setGravity(Gravity.CENTER);
        aviso.setBackgroundColor(0xFF0F172A);
        aviso.setPadding(60, 60, 60, 60);
        aviso.setVisibility(View.GONE);

        criarWeb();
        raiz.addView(aviso, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        observarRede();
        h.postDelayed(vigia, VIGIA_MS);
        h.postDelayed(checarAtualizacao, 60_000);  // 1 min depois de abrir, e depois a cada 6 h
        if (Atualizador.ehDono(this)) fixarComoInicio();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String extra = i.getStringExtra("url");
        if (extra != null && !extra.trim().isEmpty()) { prefs.salvarUrl(extra); carregada = null; }
    }

    @Override protected void onResume() {
        super.onResume();
        configAberta = false;
        setRequestedOrientation(Prefs.ORIENTACOES[Math.max(0, Math.min(3, prefs.orientacao()))]);
        telaCheia();
        if (web != null) web.onResume();
        String alvo = prefs.paginaTv();
        if (alvo.isEmpty()) { abrirConfig(); return; }
        if (!alvo.equals(carregada) || falhou) carregar();
    }

    @Override protected void onPause() {
        super.onPause();
        // Não pausa o WebView: se uma janela do sistema aparecer por cima, o anúncio continua rodando.
        CookieManager.getInstance().flush();
    }

    @Override protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (redeCb != null) try { ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(redeCb); } catch (Throwable ignore) {}
        destruirWeb();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean foco) {
        super.onWindowFocusChanged(foco);
        if (foco) telaCheia();
    }

    // ---------------------------------------------------------------- navegador interno

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void criarWeb() {
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        web.setFocusable(false);                 // o controle remoto fica com o app (atalhos), a página não precisa
        web.setFocusableInTouchMode(false);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setKeepScreenOn(true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);            // guarda a identificação da tela
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false); // vídeos começam sozinhos (inclusive com som)
        s.setCacheMode(WebSettings.LOAD_DEFAULT); // reaproveita imagens e vídeos já baixados
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);                      // ignora o "tamanho da fonte" do sistema
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUserAgentString(s.getUserAgentString() + " PainelAnunciosTV/" + BuildConfig.VERSION_NAME);
        if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(false); // menos trabalho na inicialização

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);

        web.addJavascriptInterface(new Ponte(), "PainelTV");
        web.setWebChromeClient(new WebChromeClient() {
            // Evita o "ícone de play cinza" que o Android mostra antes de cada vídeo
            @Override public Bitmap getDefaultVideoPoster() { return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); }
        });
        web.setWebViewClient(new Cliente());
        raiz.addView(web, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void destruirWeb() {
        if (web == null) return;
        try {
            raiz.removeView(web);
            web.stopLoading();
            web.setWebViewClient(new WebViewClient());
            web.destroy();
        } catch (Throwable ignore) {}
        web = null;
    }

    private void carregar() {
        String alvo = prefs.paginaTv();
        if (alvo.isEmpty() || web == null) return;
        falhou = false;
        sinalVisto = false;
        ultimoSinal = SystemClock.elapsedRealtime();
        carregada = alvo;
        web.loadUrl(alvo);
    }

    private class Cliente extends WebViewClient {
        @Override public void onPageStarted(WebView v, String url, Bitmap fav) { if (!"about:blank".equals(url)) falhou = false; }

        @Override public void onPageFinished(WebView v, String url) {
            if ("about:blank".equals(url) || falhou) return;
            tentativas = 0;
            aviso.setVisibility(View.GONE);
        }

        @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
            // Fica sempre no servidor configurado
            return !url.startsWith(prefs.url());
        }

        @Override public void onReceivedError(WebView v, int codigo, String desc, String url) {
            if (Build.VERSION.SDK_INT < 23 && url != null && url.equals(v.getUrl())) semConexao(desc);
        }

        @Override public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
            if (Build.VERSION.SDK_INT >= 23 && req.isForMainFrame()) semConexao(String.valueOf(err.getDescription()));
        }

        @Override public void onReceivedHttpError(WebView v, WebResourceRequest req, WebResourceResponse resp) {
            if (req.isForMainFrame() && resp.getStatusCode() >= 500) semConexao("Servidor respondeu " + resp.getStatusCode());
        }

        @Override public void onReceivedSslError(WebView v, SslErrorHandler hd, SslError e) {
            hd.cancel(); // segurança: não aceita certificado inválido
            semConexao("Certificado HTTPS inválido");
        }

        // O motor do navegador caiu (falta de memória em aparelhos fracos): recria tudo e segue
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            h.post(() -> { destruirWeb(); criarWeb(); carregar(); });
            return true;
        }
    }

    // ---------------------------------------------------------------- sem conexão / reconexão

    private final Runnable tentarDeNovo = this::carregar;

    private void semConexao(String motivo) {
        falhou = true;
        tentativas++;
        long espera = Math.min(30, 5L * tentativas); // 5, 10, 15 … até 30 s
        aviso.setText("Sem conexão com o servidor\n\n" + prefs.url() + "\n" + (motivo == null ? "" : motivo)
                + "\n\nTentando de novo em " + espera + " s…\n\n(segure OK para configurar)");
        aviso.setVisibility(View.VISIBLE);
        if (web != null) web.loadUrl("about:blank");
        h.removeCallbacks(tentarDeNovo);
        h.postDelayed(tentarDeNovo, espera * 1000);
    }

    /** Assim que a rede volta, tenta na hora (sem esperar o tempo de nova tentativa). */
    private void observarRede() {
        if (Build.VERSION.SDK_INT < 24) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            redeCb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) {
                    h.post(() -> { if (falhou) { h.removeCallbacks(tentarDeNovo); h.postDelayed(tentarDeNovo, 1500); } });
                }
            };
            cm.registerDefaultNetworkCallback(redeCb);
        } catch (Throwable ignore) {}
    }

    /** Vigia: se a página parar de dar sinal (travou), recarrega. */
    private final Runnable vigia = new Runnable() {
        @Override public void run() {
            if (!falhou && sinalVisto && SystemClock.elapsedRealtime() - ultimoSinal > SEM_SINAL_MAX_MS) carregar();
            h.postDelayed(this, VIGIA_MS);
        }
    };

    /** Atualização automática do app (ver Atualizador). */
    private final Runnable checarAtualizacao = new Runnable() {
        @Override public void run() {
            if (!falhou) Atualizador.verificar(MainActivity.this, false, null);
            h.postDelayed(this, 6 * 3600_000L);
        }
    };

    /** No modo "proprietário do dispositivo", fixa o app como tela inicial (sem perguntar). */
    private void fixarComoInicio() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
            IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
            f.addCategory(Intent.CATEGORY_HOME);
            f.addCategory(Intent.CATEGORY_DEFAULT);
            dpm.addPersistentPreferredActivity(new ComponentName(this, Admin.class), f, new ComponentName(this, MainActivity.class));
        } catch (Throwable ignore) {}
    }

    /** Ponte chamada pela página da TV. */
    class Ponte {
        @JavascriptInterface public void ping() { ultimoSinal = SystemClock.elapsedRealtime(); sinalVisto = true; }
        @JavascriptInterface public String versao() { return BuildConfig.VERSION_NAME; }
        @JavascriptInterface public void configurar() { h.post(MainActivity.this::abrirConfig); }
    }

    // ---------------------------------------------------------------- tela cheia e controle remoto

    private void telaCheia() {
        View d = getWindow().getDecorView();
        int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LOW_PROFILE;
        if (Build.VERSION.SDK_INT >= 19) f |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        d.setSystemUiVisibility(f);
    }

    private void abrirConfig() {
        if (configAberta) return;
        configAberta = true;
        startActivity(new Intent(this, ConfigActivity.class));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return super.dispatchKeyEvent(e); // volume funciona normalmente
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_SETTINGS) { abrirConfig(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (e.getEventTime() - e.getDownTime() >= SEGURAR_MS) abrirConfig();
                return true;
            }
            if (k == KeyEvent.KEYCODE_BACK && e.getRepeatCount() == 0) {
                long agora = SystemClock.elapsedRealtime();
                if (agora - voltarDesde > 3000) { voltar = 0; voltarDesde = agora; }
                if (++voltar >= 5) { voltar = 0; abrirConfig(); }
                return true; // não sai do painel por engano
            }
        }
        return true; // demais teclas não fazem nada na página
    }

    // Tela touch: segurar o dedo 3 s abre as configurações
    private final Runnable toqueLongo = this::abrirConfig;
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) h.postDelayed(toqueLongo, 3000);
        else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) h.removeCallbacks(toqueLongo);
        return true;
    }
}
