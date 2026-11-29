package br.com.painelanuncios.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/** Resultado da instalação de uma atualização. */
public class InstallReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String versao = intent.getStringExtra("versao");
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // O Android pede confirmação: mostra a pergunta e, se ninguém responder em 2 min, volta para os anúncios
            Intent confirmar = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmar != null) {
                try {
                    c.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    Atualizador.guardar(c, "Versão " + versao + ": aguardando confirmar \"Instalar\" na tela da TV.");
                    App.reabrirEm(c, 120_000);
                } catch (Throwable e) {
                    Atualizador.guardar(c, "Versão " + versao + ": não foi possível pedir a confirmação.");
                }
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            Atualizador.guardar(c, "Atualizado para a versão " + versao + ".");
        } else {
            String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Atualizador.guardar(c, "Falha ao instalar a versão " + versao + ": " + (msg != null ? msg : "código " + status));
            App.reabrirEm(c, 3000);
        }
    }
}
