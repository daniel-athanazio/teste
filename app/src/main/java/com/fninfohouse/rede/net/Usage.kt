package com.fninfohouse.rede.net

/** Nota de 1 a 5 para cada uso, a partir do resultado do teste. */
data class UsageRating(val name: String, val score: Int, val note: String)

object Usage {
    fun ratings(r: SpeedResult): List<UsageRating> {
        val ping = r.pingMs; val loaded = maxOf(r.pingDown, r.pingUp, ping); val jit = r.jitterMs
        val d = r.downMbps; val u = r.upMbps
        val browse = when {
            d >= 25 && ping < 60 -> 5; d >= 10 && ping < 100 -> 4; d >= 5 -> 3; d >= 2 -> 2; else -> 1
        }
        val games = when {
            ping < 25 && loaded < 80 && jit < 6 -> 5
            ping < 40 && loaded < 150 && jit < 12 -> 4
            ping < 70 && loaded < 250 && jit < 25 -> 3
            ping < 120 -> 2
            else -> 1
        }
        val video = when { d >= 25 -> 5; d >= 15 -> 4; d >= 8 -> 3; d >= 3 -> 2; else -> 1 }
        val call = when {
            d >= 10 && u >= 8 && jit < 10 && loaded < 150 -> 5
            d >= 5 && u >= 3 && jit < 20 && loaded < 300 -> 4
            d >= 3 && u >= 1.5 && jit < 30 -> 3
            u >= 0.8 -> 2
            else -> 1
        }
        return listOf(
            UsageRating("Navegação", browse, if (browse >= 4) "Sites e redes sociais rápidos" else "Páginas podem demorar"),
            UsageRating("Jogos", games, when { games >= 5 -> "Ótimo para jogos online"; games >= 3 -> "Jogável, com picos de atraso"; else -> "Atraso alto (lag)" }),
            UsageRating("Vídeo", video, when { video >= 5 -> "4K sem travar"; video >= 4 -> "Full HD"; video >= 3 -> "HD"; else -> "Baixa resolução" }),
            UsageRating("Videochamada", call, if (call >= 4) "Chamadas estáveis" else "Pode travar ou cortar")
        )
    }

    fun stars(n: Int) = "●".repeat(n) + "○".repeat(5 - n)
}
