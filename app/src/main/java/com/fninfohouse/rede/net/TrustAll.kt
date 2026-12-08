package com.fninfohouse.rede.net

import android.annotation.SuppressLint
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** Apenas para ler o painel de equipamentos da rede local (certificados autoassinados). */
object TrustAll {
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private val tm = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }
    private val ctx: SSLContext by lazy { SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), null) } }

    fun apply(c: HttpsURLConnection) {
        c.sslSocketFactory = ctx.socketFactory
        c.setHostnameVerifier { _, _ -> true }
    }
}
