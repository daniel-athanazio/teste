package br.com.painelanuncios.tv;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Procura o servidor do Painel na rede local (mesma faixa de IP do aparelho), em ~3 segundos. */
final class Descoberta {
    static final int[] PORTAS = { 8080, 80 };

    /** IP do aparelho na rede local, ou null. */
    static String meuIp() {
        try {
            for (Enumeration<NetworkInterface> e = NetworkInterface.getNetworkInterfaces(); e.hasMoreElements(); ) {
                NetworkInterface ni = e.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (Enumeration<InetAddress> a = ni.getInetAddresses(); a.hasMoreElements(); ) {
                    InetAddress ad = a.nextElement();
                    if (ad instanceof Inet4Address && ad.isSiteLocalAddress()) return ad.getHostAddress();
                }
            }
        } catch (Throwable ignore) {}
        return null;
    }

    static List<String> procurar() {
        final List<String> achados = Collections.synchronizedList(new ArrayList<String>());
        String ip = meuIp();
        if (ip == null) return achados;
        String prefixo = ip.substring(0, ip.lastIndexOf('.') + 1);
        ExecutorService ex = Executors.newFixedThreadPool(64);
        for (int i = 1; i < 255; i++) {
            final String host = prefixo + i;
            for (final int porta : PORTAS) {
                ex.execute(() -> {
                    String base = "http://" + host + (porta == 80 ? "" : ":" + porta);
                    if (ehPainel(base)) achados.add(base);
                });
            }
        }
        ex.shutdown();
        try { ex.awaitTermination(8, TimeUnit.SECONDS); } catch (InterruptedException ignore) {}
        ex.shutdownNow();
        Collections.sort(achados);
        return achados;
    }

    static boolean ehPainel(String base) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(base + "/api/descoberta").openConnection();
            c.setConnectTimeout(400);
            c.setReadTimeout(1200);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) return false;
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            String l = r.readLine();
            r.close();
            return l != null && l.contains("painel-anuncios");
        } catch (Throwable e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
