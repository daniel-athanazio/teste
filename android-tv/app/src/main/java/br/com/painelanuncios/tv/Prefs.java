package br.com.painelanuncios.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;

/** Configurações do app, guardadas no aparelho. */
final class Prefs {
    static final int[] ORIENTACOES = {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
    };
    static final String[] NOMES_ORIENTACAO = { "Paisagem (TV normal)", "Retrato (TV em pé)", "Paisagem invertida", "Retrato invertido" };

    private final SharedPreferences sp;

    Prefs(Context c) { sp = c.getSharedPreferences("painel", Context.MODE_PRIVATE); }

    String url() {
        String u = sp.getString("url", null);
        return u != null ? u : BuildConfig.SERVIDOR_PADRAO;
    }
    boolean som() { return sp.getBoolean("som", false); }
    int orientacao() { return sp.getInt("orientacao", 0); }
    boolean autoIniciar() { return sp.getBoolean("auto", true); }
    String pin() { return sp.getString("pin", ""); }

    void salvar(String url, boolean som, int orientacao, boolean auto, String pin) {
        sp.edit().putString("url", normalizar(url)).putBoolean("som", som).putInt("orientacao", orientacao)
                .putBoolean("auto", auto).putString("pin", pin == null ? "" : pin.trim()).apply();
    }
    void salvarUrl(String url) { sp.edit().putString("url", normalizar(url)).apply(); }

    /** Aceita "192.168.0.10:8080", "http://.../tv", "https://dominio/" etc. e devolve só a base. */
    static String normalizar(String u) {
        if (u == null) return "";
        u = u.trim();
        if (u.isEmpty()) return "";
        if (!u.matches("(?i)^https?://.*")) u = "http://" + u;
        u = u.replaceAll("/+$", "");
        if (u.toLowerCase().endsWith("/tv.html")) u = u.substring(0, u.length() - 8);
        else if (u.toLowerCase().endsWith("/tv")) u = u.substring(0, u.length() - 3);
        return u.replaceAll("/+$", "");
    }

    /** Endereço da página da TV. */
    String paginaTv() {
        String base = url();
        if (base.isEmpty()) return "";
        return base + "/tv.html" + (som() ? "?som=1" : "");
    }
}
