package br.com.painelanuncios.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Abre o painel assim que o aparelho termina de ligar (e depois de uma atualização do app). */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        Prefs p = new Prefs(c);
        if (!p.autoIniciar() || p.url().isEmpty()) return;
        Intent i = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            c.startActivity(i);
        } catch (Throwable e) {
            // Alguns aparelhos só liberam a abertura depois de alguns segundos
            App.reabrirEm(c, 3000);
        }
    }
}
