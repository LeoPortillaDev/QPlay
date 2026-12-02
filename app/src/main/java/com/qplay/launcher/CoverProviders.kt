package com.qplay.launcher

import android.content.Context
import android.util.Xml
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/**
 * Buscadores independentes por plataforma. O catálogo Switch continua no CoverCatalog;
 * Wii e GameCube compartilham a base WiiTDB, enquanto Wii U usa WiiUTDB.
 * Chamadas de rede devem ocorrer em Dispatchers.IO.
 */
object CoverProviders {
    enum class Platform(val label: String, val databaseUrl: String?, val artworkPath: String?) {
        SWITCH("Nintendo Switch", null, null),
        WII_U("Wii U", "https://www.gametdb.com/wiiutdb.txt?LANG=EN", "wiiu/cover"),
        WII("Wii", "https://www.gametdb.com/wiitdb.txt?LANG=EN", "wii/cover"),
        GAMECUBE("GameCube", "https://www.gametdb.com/wiitdb.txt?LANG=EN", "wii/cover"),
        UNKNOWN("Plataforma não identificada", null, null)
    }

    private data class Entry(val id: String, val name: String, val normalized: String, val words: List<String>)

    private const val ONE_DAY = 24L * 60L * 60L * 1000L

    fun platformForExtension(extension: String): Platform = when (extension.lowercase(Locale.ROOT).removePrefix(".")) {
        "nsp", "xci", "nsz", "nup" -> Platform.SWITCH
        "wua", "wuhb", "wud", "wux", "rpx", "elf" -> Platform.WII_U
        "wbfs", "wad" -> Platform.WII
        "gcm", "gcz", "rvz", "ciso", "wia", "dol", "tgc", "dff" -> Platform.GAMECUBE
        // ISO é compartilhado por Wii U, Wii e GameCube: não escolher um catálogo às cegas.
        "iso" -> Platform.UNKNOWN
        else -> Platform.UNKNOWN
    }

    fun cleanQuery(raw: String): String = CoverCatalog.cleanQuery(raw)

    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    private fun fetchText(url: String, requireEquals: Boolean = true): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 60000
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
        connection.setRequestProperty("Accept", "text/plain,text/*;q=0.9,*/*;q=0.8")
        connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9,pt-BR;q=0.8")
        connection.setRequestProperty("Cache-Control", "no-cache")
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = runCatching { connection.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty().take(180)
                throw IllegalStateException("HTTP $code ao acessar GameTDB (${connection.url.host})" + if (detail.isNotBlank()) ": $detail" else "")
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.isBlank()) throw IllegalStateException("GameTDB retornou catálogo vazio (${connection.url.host})")
            if (requireEquals && !body.contains("=")) throw IllegalStateException("Resposta inesperada do catálogo GameTDB (${connection.url.host})")
            return body
        } catch (error: Exception) {
            if (error is IllegalStateException) throw error
            throw IllegalStateException("Não foi possível conectar a " + URL(url).host + ": " + error.javaClass.simpleName + ": " + (error.message ?: "sem detalhes"), error)
        } finally {
            connection.disconnect()
        }
    }


    // Espelhos públicos do catálogo GameTDB, fixados em commits para evitar mudanças inesperadas.
    private fun mirrorUrl(platform: Platform): String? = when (platform) {
        Platform.WII_U -> "https://raw.githubusercontent.com/qwell/romrack/0a1a36b51270f39599d0e440abc5f090bdbc9120/titles/wiiu/tdb.xml"
        Platform.WII, Platform.GAMECUBE -> "https://raw.githubusercontent.com/qwell/romrack/7e6e721a4150023cb9db3216db01ccb49329f535/titles/wii/tdb.xml"
        else -> null
    }

    /** Baixa o XML em streaming e converte os títulos para o formato interno ID = nome. */
    private fun fetchMirrorCatalog(platform: Platform): String {
        val url = mirrorUrl(platform) ?: throw IllegalStateException("Não há catálogo alternativo para ${platform.label}.")
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20000
        connection.readTimeout = 90000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "QPlay-Android")
        connection.setRequestProperty("Accept", "application/xml,text/xml,*/*")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code no catálogo alternativo")
            val parser = Xml.newPullParser()
            connection.inputStream.buffered().use { input ->
                parser.setInput(input, "UTF-8")
                val output = StringBuilder()
                var inGame = false
                var inEnglishLocale = false
                var tag = ""
                var gameName = ""
                var gameId = ""
                var englishTitle = ""
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            tag = parser.name
                            when (tag) {
                                "game" -> {
                                    inGame = true
                                    gameName = parser.getAttributeValue(null, "name").orEmpty()
                                    gameId = ""
                                    englishTitle = ""
                                }
                                "locale" -> inEnglishLocale = parser.getAttributeValue(null, "lang") == "EN"
                            }
                        }
                        XmlPullParser.TEXT -> if (inGame) {
                            when {
                                tag == "id" -> gameId += parser.text
                                tag == "title" && inEnglishLocale -> englishTitle += parser.text
                            }
                        }
                        XmlPullParser.END_TAG -> {
                            when (parser.name) {
                                "locale" -> inEnglishLocale = false
                                "game" -> {
                                    val id = gameId.trim().uppercase(Locale.ROOT)
                                    val title = englishTitle.trim().ifBlank { gameName.trim() }
                                    if (id.length in 5..16 && title.isNotBlank()) {
                                        output.append(id).append(" = ").append(title.replace(Regex("\\\\s+"), " ")).append('\n')
                                    }
                                    inGame = false
                                }
                            }
                            tag = ""
                        }
                    }
                    event = parser.next()
                }
                if (output.isEmpty()) throw IllegalStateException("Catálogo alternativo não contém jogos reconhecíveis.")
                return output.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchCatalog(platform: Platform): String {
        return try {
            fetchText(platform.databaseUrl ?: throw IllegalStateException("URL do catálogo indisponível."))
        } catch (primaryError: Exception) {
            try {
                fetchMirrorCatalog(platform)
            } catch (mirrorError: Exception) {
                throw IllegalStateException(
                    "GameTDB falhou (${primaryError.message}); catálogo alternativo também falhou (${mirrorError.message}).",
                    mirrorError
                )
            }
        }
    }

    @Synchronized
    private fun loadDatabase(context: Context, platform: Platform): List<Entry> {
        val url = platform.databaseUrl ?: return emptyList()
        val cache = File(context.cacheDir, "cover-db-${platform.name.lowercase(Locale.ROOT)}.txt")
        val hasCache = cache.exists() && cache.length() > 0L
        val text = if (hasCache && System.currentTimeMillis() - cache.lastModified() < ONE_DAY) {
            cache.readText(Charsets.UTF_8)
        } else {
            try {
                fetchCatalog(platform).also { cache.writeText(it, Charsets.UTF_8) }
            } catch (error: Exception) {
                if (hasCache) cache.readText(Charsets.UTF_8) else throw error
            }
        }
        return text.lineSequence().mapNotNull { line ->
            val clean = line.trim()
            if (clean.isEmpty() || clean.startsWith("#") || clean.startsWith("TITLES", true)) return@mapNotNull null
            val split = clean.split(Regex("\\s*=\\s*"), limit = 2)
            if (split.size != 2) return@mapNotNull null
            val id = split[0].trim().uppercase(Locale.ROOT)
            val name = split[1].trim()
            if (id.length !in 5..16 || name.isBlank()) return@mapNotNull null
            val normalized = normalize(name)
            Entry(id, name, normalized, normalized.split(' ').filter { it.isNotBlank() })
        }.toList()
    }

    fun search(context: Context, rawQuery: String, extension: String, limit: Int = 60, platformOverride: Platform? = null): List<CoverCatalog.Hit> {
        val platform = platformOverride ?: platformForExtension(extension)
        if (platform == Platform.SWITCH) {
            return CoverCatalog.search(context, rawQuery, limit)
        }
        if (platform == Platform.UNKNOWN) {
            throw IllegalArgumentException("Não foi possível identificar a plataforma pelo formato .$extension. Escolha Wii U, Wii ou GameCube.")
        }
        val query = normalize(cleanQuery(rawQuery))
        if (query.isBlank()) return emptyList()
        val queryWords = query.split(' ').filter { it.isNotBlank() }
        val entries = loadDatabase(context, platform)
        val ranked = entries.mapNotNull { entry ->
            val matched = queryWords.count { word -> entry.words.any { it == word || it.startsWith(word) } }
            if (matched == 0) null
            else {
                val score = when {
                    entry.normalized == query -> 1000
                    entry.normalized.startsWith(query) && matched == queryWords.size -> 850
                    entry.normalized.contains(query) && matched == queryWords.size -> 750
                    matched == queryWords.size -> 600
                    else -> matched * 10
                } - (entry.normalized.length - query.length).coerceAtLeast(0).coerceAtMost(200)
                score to entry
            }
        }.sortedByDescending { it.first }
        val pool = if (ranked.any { it.first >= 400 }) ranked.filter { it.first >= 400 } else ranked
        val results = ArrayList<CoverCatalog.Hit>()
        for ((_, entry) in pool.distinctBy { it.second.id }.take(limit)) {
            val url = findArtworkUrl(platform, entry.id) ?: continue
            results.add(CoverCatalog.Hit(entry.name, url))
        }
        return results
    }

    private fun findArtworkUrl(platform: Platform, id: String): String? {
        val path = platform.artworkPath ?: return null
        // GameTDB separa as capas por região e aceita PNG ou JPG. CoverCatalog
        // tenta as alternativas até encontrar uma imagem válida.
        val regions = listOf("EN", "PT", "US", "ES", "FR", "DE", "IT", "NL", "AU", "JA", "other")
        val urls = regions.flatMap { region ->
            listOf("png", "jpg").map { ext -> "https://art.gametdb.com/$path/$region/$id.$ext" }
        }
        return urls.joinToString("|")
    }

    fun clearCache(context: Context) {
        Platform.values().forEach { platform ->
            File(context.cacheDir, "cover-db-${platform.name.lowercase(Locale.ROOT)}.txt").delete()
        }
    }
}
