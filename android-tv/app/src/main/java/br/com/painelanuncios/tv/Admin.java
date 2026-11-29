package br.com.painelanuncios.tv;

import android.app.admin.DeviceAdminReceiver;

/**
 * Modo "proprietário do dispositivo" (opcional). Ative por ADB, num aparelho sem contas Google:
 *   adb shell dpm set-device-owner br.com.painelanuncios.tv/.Admin
 * Com ele: atualizações sem nenhuma pergunta e o app fica fixo como tela inicial.
 */
public class Admin extends DeviceAdminReceiver { }
