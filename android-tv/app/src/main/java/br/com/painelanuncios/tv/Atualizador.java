package br.com.painelanuncios.tv;

import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import org.json.JSONObject;

/**
 * Atualização automática: pergunta ao servidor do painel qual é a versão mais nova do app,
 * baixa, confere (SHA-256) e instala por cima. O Android confere também a assinatura do APK:
 * só aceita atualização assinada com a mesma chave.
 *
 * Instala sem perguntar nada quando possível (Android 12+ atualizando a si mesmo, ou app em modo
 * "proprietário do dispositivo"). Nos outros casos o Android mostra "Instalar atualização?" na tela.
 */
final class Atualizador {
    interface Retorno { void fim(String mensagem); }

    static final String PREFS = "atualizacao";
    private static volatile boolean rodando = false;

    static boolean ehDono(Context c) {
        DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        return dpm != null && dpm.isDeviceOwnerApp(c.getPackageName());
    }

    /** Pode instalar? (Android 8+ exige a permissão "instalar apps desconhecidos" para este app) */
    static boolean podeInstalar(Context c) {
        return ehDono(c) || Build.VERSION.SDK_INT < 26 || c.getPackageManager().canRequestPackageInstalls();
    }

    static void verificar(final Context c, final boolean manual, final Retorno r) {
        if (rodando) { if (r != null) r.fim("Já verificando…"); return; }
        final String base = new Prefs(c).url();
        if (base.isEmpty()) return;
        rodando = true;
        new Thread(() -> {
            String msg;
            try { msg = executar(c.getApplicationContext(), base, manual); }
            catch (Throwable e) { msg = "Erro ao atualizar: " + e.getMessage(); }
            rodando = false;
            guardar(c, msg);
            if (r != null) r.fim(msg);
        }, "atualizador").start();
    }

    private static String executar(Context c, String base, boolean manual) throws Exception {
        JSONObject v = new JSONObject(textoDe(base + "/api/app/versao"));
        int codigo = v.getInt("versionCode");
        String nome = v.optString("versionName", "?");
        if (codigo <= BuildConfig.VERSION_CODE) return "App atualizado (versão " + BuildConfig.VERSION_NAME + ").";
        if (!podeInstalar(c)) return "Versão " + nome + " disponível, mas falta permitir \"instalar apps desconhecidos\" para o Painel TV.";

        // Se o Android precisa de confirmação, não insiste mais de uma vez por dia na mesma versão (a não ser no botão)
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String chave = "pedido_" + codigo;
        if (!manual && System.currentTimeMillis() - sp.getLong(chave, 0) < 24 * 3600_000L) return "Versão " + nome + " aguardando confirmação na tela.";

        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        long tamanho = v.optLong("tamanho", -1);
        if (tamanho > 0) p.setSize(tamanho);
        int id = pi.createSession(p);
        PackageInstaller.Session s = pi.openSession(id);
        try {
            HttpURLConnection con = abrir(base + v.optString("url", "/app"));
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            try (InputStream in = con.getInputStream(); OutputStream out = s.openWrite("painel-tv.apk", 0, tamanho)) {
                byte[] b = new byte[16 * 1024];
                for (int n; (n = in.read(b)) > 0; ) { out.write(b, 0, n); sha.update(b, 0, n); }
                s.fsync(out);
            } finally { con.disconnect(); }
            String esperado = v.optString("sha256", "");
            if (!esperado.isEmpty() && !esperado.equalsIgnoreCase(hex(sha.digest()))) {
                s.abandon();
                return "Download da versão " + nome + " veio corrompido; tento de novo mais tarde.";
            }
            sp.edit().putLong(chave, System.currentTimeMillis()).apply();
            Intent i = new Intent(c, InstallReceiver.class).putExtra("versao", nome);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(c, id, i, flags).getIntentSender());
            return "Instalando a versão " + nome + "…";
        } catch (Exception e) {
            try { s.abandon(); } catch (Throwable ignore) {}
            throw e;
        } finally {
            s.close();
        }
    }

    static void guardar(Context c, String msg) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("ultima", msg).putLong("quando", System.currentTimeMillis()).apply();
    }
    static String ultima(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("ultima", ""); }

    private static HttpURLConnection abrir(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(60_000);
        c.setRequestProperty("User-Agent", "PainelAnunciosTV/" + BuildConfig.VERSION_NAME);
        if (c.getResponseCode() != 200) throw new Exception("servidor respondeu " + c.getResponseCode());
        return c;
    }
    private static String textoDe(String u) throws Exception {
        HttpURLConnection c = abrir(u);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toString("UTF-8");
        } finally { c.disconnect(); }
    }
    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
