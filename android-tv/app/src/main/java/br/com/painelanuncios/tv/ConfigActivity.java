package br.com.painelanuncios.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** Configurações (feitas uma vez, com o controle remoto). */
public class ConfigActivity extends Activity {
    private Prefs prefs;
    private EditText url, pin;
    private CheckBox som, auto;
    private Button orient;
    private TextView statusAuto, achados;
    private LinearLayout listaAchados;
    private int orientacao;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        String p = prefs.pin();
        if (!p.isEmpty()) pedirPin(p); else montar();
    }

    private void pedirPin(final String certo) {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this).setTitle("PIN das configurações").setView(e).setCancelable(false)
                .setPositiveButton("Entrar", (d, w) -> { if (certo.equals(e.getText().toString().trim())) montar(); else { Toast.makeText(this, "PIN incorreto", Toast.LENGTH_SHORT).show(); finish(); } })
                .setNegativeButton("Voltar", (d, w) -> finish()).show();
    }

    private TextView texto(LinearLayout l, String t, float tam, int cor) {
        TextView v = new TextView(this);
        v.setText(t); v.setTextSize(tam); v.setTextColor(cor); v.setPadding(0, 18, 0, 6);
        l.addView(v); return v;
    }
    private Button botao(LinearLayout l, String t, View.OnClickListener c) {
        Button b = new Button(this); b.setText(t); b.setTextSize(18); b.setAllCaps(false); b.setOnClickListener(c);
        l.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private void montar() {
        ScrollView sv = new ScrollView(this);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(60, 40, 60, 60);
        sv.addView(l);
        setContentView(sv);

        texto(l, "📺 Painel TV — configuração", 28, 0xFFFFFFFF);
        texto(l, "Versão " + BuildConfig.VERSION_NAME + (Descoberta.meuIp() != null ? "   ·   IP deste aparelho: " + Descoberta.meuIp() : "   ·   sem rede"), 15, 0xFF9CA3AF);

        texto(l, "Endereço do servidor", 18, 0xFFE5E7EB);
        url = new EditText(this);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setHint("ex.: 192.168.0.10:8080 ou https://anuncios.minhaloja.com.br");
        url.setText(prefs.url());
        url.setTextSize(20);
        l.addView(url);
        botao(l, "🔎 Procurar o servidor nesta rede", v -> procurar());
        achados = texto(l, "", 15, 0xFF9CA3AF);
        listaAchados = new LinearLayout(this); listaAchados.setOrientation(LinearLayout.VERTICAL); l.addView(listaAchados);

        som = new CheckBox(this); som.setText("Tocar o som dos vídeos"); som.setTextSize(18); som.setChecked(prefs.som()); l.addView(som);

        orientacao = prefs.orientacao();
        orient = botao(l, "", v -> { orientacao = (orientacao + 1) % 4; atualizarOrient(); });
        atualizarOrient();

        auto = new CheckBox(this); auto.setText("Abrir sozinho quando o aparelho ligar"); auto.setTextSize(18); auto.setChecked(prefs.autoIniciar()); l.addView(auto);
        statusAuto = texto(l, "", 15, 0xFF9CA3AF);
        botao(l, "Permitir abrir ao ligar (Android 10 ou mais novo)", v -> pedirSobreposicao());
        botao(l, "⭐ Usar como tela inicial do aparelho (mais rápido e confiável)", v -> telaInicial());

        texto(l, "PIN para abrir estas configurações (opcional)", 18, 0xFFE5E7EB);
        pin = new EditText(this);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setHint("deixe vazio para não pedir");
        pin.setText(prefs.pin());
        l.addView(pin);

        texto(l, "", 8, 0);
        Button salvar = botao(l, "✔ Salvar e abrir o painel", v -> salvar());
        botao(l, "Configurações do Android (Wi-Fi, data e hora…)", v -> abrir(new Intent(Settings.ACTION_SETTINGS)));
        botao(l, "Fechar o app", v -> { finishAffinity(); });
        texto(l, "Dica: no painel, segure OK no controle (ou aperte MENU, ou VOLTAR 5 vezes) para voltar a esta tela.", 14, 0xFF9CA3AF);

        atualizarStatusAuto();
        (prefs.url().isEmpty() ? url : salvar).requestFocus();
        if (prefs.url().isEmpty()) procurar();
    }

    @Override protected void onResume() { super.onResume(); if (statusAuto != null) atualizarStatusAuto(); }

    private void atualizarOrient() { orient.setText("Orientação da tela: " + Prefs.NOMES_ORIENTACAO[orientacao]); }

    private boolean podeSobrepor() { return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this); }

    private void atualizarStatusAuto() {
        if (Build.VERSION.SDK_INT < 29) statusAuto.setText("✔ Este aparelho permite abrir sozinho ao ligar.");
        else if (podeSobrepor()) statusAuto.setText("✔ Permissão concedida: o app abre sozinho ao ligar.");
        else statusAuto.setText("⚠ No Android 10+ é preciso permitir \"sobrepor a outros apps\" (botão abaixo) OU usar o app como tela inicial.");
    }

    private void pedirSobreposicao() {
        if (Build.VERSION.SDK_INT < 23) { Toast.makeText(this, "Não é necessário neste aparelho.", Toast.LENGTH_SHORT).show(); return; }
        if (!abrir(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())))) {
            new AlertDialog.Builder(this).setTitle("Tela de permissão indisponível")
                    .setMessage("Este aparelho não mostra a tela de permissão. Use \"Usar como tela inicial\" ou, por um computador com ADB, rode:\n\n"
                            + "adb shell appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow")
                    .setPositiveButton("OK", null).show();
        }
    }

    private void telaInicial() {
        new AlertDialog.Builder(this).setTitle("Usar como tela inicial")
                .setMessage("O aparelho vai abrir o Painel direto ao ligar, sem passar pelo menu.\n\n"
                        + "Na próxima tela, escolha \"Painel TV\" e depois \"Sempre\".\n\n"
                        + "Para voltar ao menu normal depois: segure OK → Configurações do Android → Apps → Apps padrão → Tela inicial.")
                .setPositiveButton("Continuar", (d, w) -> {
                    if (!abrir(new Intent(Settings.ACTION_HOME_SETTINGS))) {
                        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
                        abrir(Intent.createChooser(home, "Escolha a tela inicial"));
                    }
                }).setNegativeButton("Cancelar", null).show();
    }

    private boolean abrir(Intent i) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; }
        catch (ActivityNotFoundException | SecurityException e) { return false; }
    }

    private void procurar() {
        achados.setText("Procurando na rede… (alguns segundos)");
        listaAchados.removeAllViews();
        new Thread(() -> {
            final List<String> r = Descoberta.procurar();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (r.isEmpty()) { achados.setText("Nenhum servidor encontrado nesta rede. Digite o endereço acima (para servidor na nuvem, use o domínio)."); return; }
                achados.setText(r.size() == 1 ? "Servidor encontrado:" : "Servidores encontrados (escolha um):");
                for (final String s : r) botao(listaAchados, "➜ " + s, v -> { url.setText(s); salvar(); });
                if (r.size() == 1 && prefs.url().isEmpty()) { url.setText(r.get(0)); listaAchados.getChildAt(0).requestFocus(); }
            });
        }).start();
    }

    private void salvar() {
        String u = Prefs.normalizar(url.getText().toString());
        if (u.isEmpty()) { Toast.makeText(this, "Informe o endereço do servidor", Toast.LENGTH_SHORT).show(); url.requestFocus(); return; }
        prefs.salvar(u, som.isChecked(), orientacao, auto.isChecked(), pin.getText().toString());
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    @Override public void onBackPressed() {
        if (prefs.url().isEmpty()) { Toast.makeText(this, "Configure o endereço do servidor primeiro", Toast.LENGTH_SHORT).show(); return; }
        super.onBackPressed();
    }
}
