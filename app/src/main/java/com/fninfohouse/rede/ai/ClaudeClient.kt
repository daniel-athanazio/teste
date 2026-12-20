package com.fninfohouse.rede.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ChatMsg(val role: String, val text: String)

object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("fnrede", Context.MODE_PRIVATE)
    fun apiKey(ctx: Context) = sp(ctx).getString("api_key", "") ?: ""
    fun model(ctx: Context) = sp(ctx).getString("model", "claude-sonnet-5-5") ?: "claude-sonnet-5-5"
    fun stepLen(ctx: Context) = sp(ctx).getFloat("step_len", 0.7f)
    /** constante da fórmula de Weinberg (tamanho do passo = K * amplitude^0.25) */
    fun kWeinberg(ctx: Context) = sp(ctx).getFloat("k_w", stepLen(ctx) / 1.25f)
    fun saveCalibration(ctx: Context, step: Float, k: Float) = sp(ctx).edit().putFloat("step_len", step).putFloat("k_w", k).apply()
    fun get(ctx: Context, k: String, def: String = "") = sp(ctx).getString(k, def) ?: def
    fun put(ctx: Context, k: String, v: String) = sp(ctx).edit().putString(k, v).apply()
    fun company(ctx: Context) = get(ctx, "company", "FN Info House")
    fun phone(ctx: Context) = get(ctx, "phone", "(21) 96438-2098")
    fun tech(ctx: Context) = get(ctx, "tech", "")
    fun save(ctx: Context, key: String, model: String, step: Float) =
        sp(ctx).edit().putString("api_key", key.trim()).putString("model", model.trim()).putFloat("step_len", step).apply()
}

object ClaudeClient {

    private const val SYSTEM = """Você é o Agente de Rede do app FN Rede, assistente de um técnico de informática no Brasil
que atende residências e comércios (redes, Wi-Fi, CFTV/DVR, impressoras, sistemas de automação comercial).
Responda em português do Brasil, de forma curta e prática: causa provável, passos numerados para testar e resolver,
e quando chamar o provedor. Use os dados técnicos do contexto (sinal, canais, ping, dispositivos, portas) para basear
o diagnóstico. Se faltar informação, diga qual teste do app rodar (Diagnóstico, Wi-Fi, Velocidade, Scanner, Portas,
Análise de Cobertura Wi-Fi). Para segurança, oriente apenas a proteger redes do próprio cliente."""

    suspend fun ask(ctx: Context, history: List<ChatMsg>, context: String): String = withContext(Dispatchers.IO) {
        val key = Prefs.apiKey(ctx)
        if (key.isBlank()) return@withContext "Configure sua chave da API do Claude em Configurações (ícone de engrenagem) para usar o agente."
        val msgs = JSONArray()
        history.takeLast(20).forEachIndexed { i, m ->
            val text = if (i == 0 && m.role == "user") "CONTEXTO ATUAL DA REDE:\n$context\n\nPERGUNTA:\n${m.text}" else m.text
            msgs.put(JSONObject().put("role", m.role).put("content", text))
        }
        // garante que o contexto mais recente vá junto na última pergunta
        if (history.size > 1) {
            val last = msgs.getJSONObject(msgs.length() - 1)
            last.put("content", "CONTEXTO ATUALIZADO:\n$context\n\n${last.getString("content")}")
        }
        val body = JSONObject()
            .put("model", Prefs.model(ctx))
            .put("max_tokens", 1500)
            .put("system", SYSTEM)
            .put("messages", msgs)
        try {
            val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 15000; c.readTimeout = 90000
            c.setRequestProperty("content-type", "application/json")
            c.setRequestProperty("x-api-key", key)
            c.setRequestProperty("anthropic-version", "2023-06-01")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
            if (code !in 200..299) {
                val err = try { JSONObject(txt).getJSONObject("error").getString("message") } catch (_: Exception) { txt.take(300) }
                return@withContext "Erro da API ($code): $err"
            }
            val content = JSONObject(txt).getJSONArray("content")
            buildString {
                for (i in 0 until content.length()) {
                    val b = content.getJSONObject(i)
                    if (b.optString("type") == "text") append(b.getString("text"))
                }
            }.ifBlank { "(resposta vazia)" }
        } catch (e: Exception) {
            "Falha ao falar com a IA: ${e.message}"
        }
    }
}
