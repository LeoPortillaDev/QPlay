package com.qplay.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.text.Normalizer

/**
 * Catálogo público de ícones do Nintendo Switch (~20 mil jogos).
 * Formato de cada item de "games": [id, nome, ícone (URL ou hash), publisher, categorias, data].
 * Tudo aqui é bloqueante: chame sempre de Dispatchers.IO.
 */
object CoverCatalog {
    data class Hit(val name: String, val url: String)

    private class Item(val name: String, val norm: String, val words: List<String>, val url: String, val id: String = "")

    private const val CATALOG_URL = "https://raw.githubusercontent.com/Marxally/switchicons/main/data.json"
    private const val ICON_PREFIX = "https://img-eshop.cdn.nintendo.net/i/"
    private const val ONE_DAY = 24 * 60 * 60 * 1000L

    // Catálogo já interpretado fica em memória: a busca seguinte é instantânea.
    @Volatile private var items: List<Item>? = null

    // Prévias já baixadas (até ~24 MB), para a grade não rebaixar ao rolar.
    private val bitmaps = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearCache(context: Context) {
        items = null
        bitmaps.evictAll()
        File(context.cacheDir, "switch-cover-catalog.json").delete()
    }

    /** Tira extensão, [colchetes], (parênteses), IDs de 16 dígitos hex e versões ("v1.0.2") do nome do arquivo. */
    fun cleanQuery(raw: String): String = raw
        .replace(Regex("\\.(nup|nsp|xci|nsz|wua|wuhb|wud|wux|rpx|elf|gcm|gcz|rvz|wbfs|ciso|wia|wad|dol|tgc|dff|iso)$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\[[^\\]]*]|\\([^)]*\\)"), " ")
        .replace(Regex("\\b[0-9a-fA-F]{16}\\b"), " ")
        .replace(Regex("\\bv\\d+(\\.\\d+)*\\b", RegexOption.IGNORE_CASE), " ")
        .replace('_', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    private fun download(target: File): String {
        val connection = URL(CATALOG_URL).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 45000
        connection.setRequestProperty("User-Agent", "Switch-Android")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val json = connection.inputStream.bufferedReader().use { it.readText() }
            target.writeText(json)
            return json
        } finally {
            connection.disconnect()
        }
    }

    @Synchronized
    private fun loadItems(context: Context): List<Item> {
        items?.let { return it }
        val cache = File(context.cacheDir, "switch-cover-catalog.json")
        val hasCache = cache.exists() && cache.length() > 0L
        val json = if (hasCache && System.currentTimeMillis() - cache.lastModified() < ONE_DAY) {
            cache.readText()
        } else {
            try {
                download(cache)
            } catch (e: Exception) {
                // Sem internet: usa o catálogo antigo, se existir.
                if (hasCache) cache.readText() else throw e
            }
        }
        val games = JSONObject(json).optJSONArray("games") ?: return emptyList()
        val parsed = ArrayList<Item>(games.length())
        for (i in 0 until games.length()) {
            val entry = games.optJSONArray(i) ?: continue
            val name = entry.optString(1).replace("™", "").replace("®", "").trim()
            val ref = entry.optString(2).trim()
            if (name.isEmpty() || ref.isEmpty()) continue
            val norm = normalize(name)
            val url = if (ref.startsWith("http", ignoreCase = true)) ref else "$ICON_PREFIX$ref.jpg"
            val id = entry.optString(0).trim().takeIf { it.matches(Regex("[0-9A-Fa-f]{16}")) }?.uppercase().orEmpty()
            parsed.add(Item(name, norm, norm.split(' ').filter { it.isNotEmpty() }, url, id))
        }
        items = parsed
        return parsed
    }

    /**
     * Title ID de um jogo pelo nome (catálogo público; não lê o arquivo nem usa chaves). Só responde quando há uma
     * única resposta segura: só jogos base (ID terminado em 000), sem demo/upgrade/kiosk/torneio, e o nome igual ao
     * pedido ou o único mais curto que começa com ele. Nome ambíguo ("Mario Kart", "Zelda") devolve null.
     * Bloqueante: chame de Dispatchers.IO.
     */
    fun titleIdByName(context: Context, rawName: String): String? {
        val query = normalize(cleanQuery(rawName).ifBlank { rawName })
        if (query.length < 3) return null
        val extras = setOf("demo", "upgrade", "kiosk", "tournament", "trial", "beta", "dlc", "pass")
        val cands = loadItems(context).filter { it.id.endsWith("000") && it.words.none { w -> w in extras } &&
            (it.norm == query || it.norm.startsWith("$query ")) }
        if (cands.isEmpty()) return null
        val exact = cands.filter { it.norm == query }.map { it.id }.distinct()
        if (exact.isNotEmpty()) return exact.singleOrNull()
        val minimal = cands.filter { c -> cands.none { o -> o.norm != c.norm && c.norm.startsWith(o.norm + " ") } }
        return minimal.map { it.id }.distinct().singleOrNull()
    }

    /**
     * Busca por nome. Regras:
     * 1. todas as palavras da busca precisam aparecer (início de palavra basta: "zelda bre" acha Breath);
     * 2. nome igual > começa com a busca > contém a busca > só as palavras;
     * 3. Demo, Upgrade Pack e Kiosk vão para o fim, a menos que você os procure;
     * 4. resultados com o mesmo ícone (ex.: jogo e Demo) aparecem uma vez só;
     * 5. se nenhum jogo tem todas as palavras, mostra os que têm algumas.
     */
    fun search(context: Context, rawQuery: String, limit: Int = 60): List<Hit> {
        val cleaned = cleanQuery(rawQuery).ifBlank { rawQuery }
        val query = normalize(cleaned)
        if (query.isBlank()) return emptyList()
        val queryWords = query.split(' ').filter { it.isNotEmpty() }
        val wantsExtras = queryWords.any { it == "demo" || it == "upgrade" || it == "kiosk" || it == "pack" }

        val full = ArrayList<Pair<Int, Item>>()
        val partial = ArrayList<Pair<Int, Item>>()
        for (item in loadItems(context)) {
            val matched = queryWords.count { w -> item.words.any { it == w || it.startsWith(w) } }
            if (matched == 0) continue
            var score = when {
                item.norm == query -> 1000
                matched == queryWords.size && item.norm.startsWith(query) -> 800
                matched == queryWords.size && item.norm.contains(query) -> 700
                matched == queryWords.size -> 500
                else -> matched * 10
            }
            if (!wantsExtras && item.words.any { it == "demo" || it == "upgrade" || it == "kiosk" }) score -= 300
            score -= (item.norm.length - query.length).coerceAtLeast(0).coerceAtMost(200) // nomes mais curtos primeiro
            if (matched == queryWords.size) full.add(score to item) else partial.add(score to item)
        }
        val pool = if (full.isNotEmpty()) full else partial
        return pool
            .sortedByDescending { it.first }
            .distinctBy { it.second.url }
            .take(limit)
            .map { Hit(it.second.name, it.second.url) }
    }

    /* ---------------------------- imagens ---------------------------- */

    private fun fetchBytes(url: String, readTimeout: Int = 20000): ByteArray {
        val candidates = url.split('|').filter { it.isNotBlank() }.distinct()
        if (candidates.isEmpty()) throw IllegalArgumentException("URL de capa vazia")

        // Testa poucas regiões simultaneamente. A versão anterior fazia 22 tentativas
        // em série, podendo deixar cada miniatura vazia por muito tempo.
        val executor = Executors.newFixedThreadPool(minOf(6, candidates.size))
        val completion = ExecutorCompletionService<ByteArray?>(executor)
        val futures = candidates.map { candidate ->
            completion.submit(Callable<ByteArray?> {
                val connection = URL(candidate).openConnection() as HttpURLConnection
                connection.connectTimeout = 4500
                connection.readTimeout = minOf(readTimeout, 9000)
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                connection.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) return@Callable null
                    val bytes = connection.inputStream.use { it.readBytes() }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    if (bytes.isNotEmpty()) BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) bytes else null
                } catch (_: Exception) {
                    null
                } finally {
                    connection.disconnect()
                }
            })
        }
        try {
            repeat(futures.size) {
                val result = completion.take().get()
                if (result != null) {
                    futures.forEach { it.cancel(true) }
                    return result
                }
            }
        } finally {
            futures.forEach { it.cancel(true) }
            executor.shutdownNow()
        }
        throw IllegalStateException("Nenhuma imagem válida encontrada nas regiões do GameTDB")
    }

    private fun decode(bytes: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Prévia reduzida (com cache). Devolve null se não carregar; a tela mostra um ícone no lugar. */
    fun loadBitmap(url: String, maxSide: Int = 420): Bitmap? {
        val key = "$url@$maxSide"
        bitmaps.get(key)?.let { return it }
        val bmp: Bitmap? = try {
            decode(fetchBytes(url), maxSide)
        } catch (_: Exception) {
            null
        }
        if (bmp != null) bitmaps.put(key, bmp)
        return bmp
    }

    /** Baixa a capa em boa qualidade e salva em [target] (JPEG). Lança exceção se a imagem for inválida. */
    fun downloadTo(url: String, target: File) {
        val bmp = decode(fetchBytes(url, 30000), 1024) ?: throw IllegalStateException("Imagem inválida")
        target.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    }
}
