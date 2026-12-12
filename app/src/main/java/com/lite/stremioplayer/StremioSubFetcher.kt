package com.lite.stremioplayer

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.concurrent.thread

object StremioSubFetcher {

    private data class SubtitleAddon(val tag: String, val baseUrl: String)

    // Addon Subsense del usuario + respaldo de OpenSubtitles (se consultan todos y se combinan resultados)
    private val SUBTITLE_ADDONS = listOf(
        SubtitleAddon(
            "Subsense",
            "https://subsense.nepiraw.com/l1cos45l-%7B%22languages%22%3A%5B%22es%22%2C%22en%22%5D%2C%22maxSubtitles%22%3A10%7D"
        ),
        SubtitleAddon("OpenSub", "https://opensubtitles-v3.strem.io"),
        SubtitleAddon("OpenSubV1", "https://opensubtitles.strem.io")
    )

    data class SubEntry(
        val startMs: Long,
        val endMs: Long,
        val text: String
    )

    data class ManualSearchCandidate(
        val imdbId: String,
        val title: String,
        val year: String,
        val type: String, // "series" o "movie"
        val season: Int?,
        val episode: Int?
    )

    data class VideoQueryInfo(
        val rawTitle: String,
        val cleanTitle: String,
        val year: String?,
        val season: Int?,
        val episode: Int?,
        val imdbId: String?
    )

    fun fetchSubtitlesAsync(
        intent: Intent,
        videoUri: Uri,
        onResult: (List<MediaItem.SubtitleConfiguration>, String) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())

        thread(start = true, name = "StremioSubThread") {
            try {
                val info = extractVideoInfo(intent, videoUri)
                val isSeries = info.season != null && info.episode != null
                val type = if (isSeries) "series" else "movie"
                val imdbId = info.imdbId ?: searchImdbIdInCinemeta(info.cleanTitle, info.year, type)

                if (imdbId == null) {
                    mainHandler.post {
                        onResult(emptyList(), "No se identificó '${info.cleanTitle}'. Usa 🔍 Buscar.")
                    }
                    return@thread
                }

                val stremioId = if (isSeries) "$imdbId:${info.season}:${info.episode}" else imdbId
                val foundSubs = queryAllAddons(type, stremioId)

                mainHandler.post {
                    if (foundSubs.isEmpty()) {
                        onResult(emptyList(), "Sin subtítulos ES/EN para $stremioId. Prueba 🔍 Buscar.")
                    } else {
                        onResult(foundSubs, "Cargados ${foundSubs.size} subtítulos ($stremioId)")
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    onResult(emptyList(), "Error buscando subtítulos: ${e.message}")
                }
            }
        }
    }

    /**
     * Buscador manual por título escrito o dictado por voz.
     * Soporta formatos como: "The Big Bang Theory E10S02", "The Big Bang Theory S02E10", "Breaking Bad 2x05" o "Inception 2010".
     */
    fun searchManualTitlesAsync(
        rawQuery: String,
        onResult: (List<ManualSearchCandidate>, String?) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        thread(start = true, name = "ManualSubSearchThread") {
            try {
                val parsed = parseFilename(rawQuery.trim(), null)
                val isSeries = parsed.season != null && parsed.episode != null
                val typesToSearch = if (isSeries) listOf("series") else listOf("movie", "series")
                val candidates = mutableListOf<ManualSearchCandidate>()
                val seenIds = HashSet<String>()

                for (type in typesToSearch) {
                    val encoded = URLEncoder.encode(parsed.cleanTitle, "UTF-8")
                    val url = "https://v3-cinemeta.strem.io/catalog/$type/top/search=$encoded.json"
                    val jsonStr = httpGet(url, 7000) ?: continue
                    val metas = JSONObject(jsonStr).optJSONArray("metas") ?: continue

                    val limit = minOf(metas.length(), 6)
                    for (i in 0 until limit) {
                        val meta = metas.getJSONObject(i)
                        val imdbId = meta.optString("imdb_id").ifEmpty { meta.optString("id") }
                        val name = meta.optString("name", "")
                        val year = meta.optString("releaseInfo", "")
                        if (imdbId.startsWith("tt") && name.isNotEmpty() && seenIds.add("$type:$imdbId")) {
                            candidates.add(
                                ManualSearchCandidate(
                                    imdbId = imdbId,
                                    title = name,
                                    year = year,
                                    type = type,
                                    season = if (type == "series") parsed.season else null,
                                    episode = if (type == "series") parsed.episode else null
                                )
                            )
                        }
                    }
                }

                mainHandler.post {
                    if (candidates.isEmpty()) {
                        onResult(emptyList(), "No se encontraron títulos para '${parsed.cleanTitle}'")
                    } else {
                        onResult(candidates, null)
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    onResult(emptyList(), "Error en búsqueda manual: ${e.message}")
                }
            }
        }
    }

    /**
     * Descarga la lista de subtítulos de todos los addons para un título seleccionado manualmente.
     */
    fun fetchSubtitlesForCandidateAsync(
        candidate: ManualSearchCandidate,
        onResult: (List<MediaItem.SubtitleConfiguration>, String) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        thread(start = true, name = "CandidateSubFetchThread") {
            try {
                val stremioId = if (candidate.type == "series" && candidate.season != null && candidate.episode != null) {
                    "${candidate.imdbId}:${candidate.season}:${candidate.episode}"
                } else {
                    candidate.imdbId
                }

                val foundSubs = queryAllAddons(candidate.type, stremioId)
                mainHandler.post {
                    if (foundSubs.isEmpty()) {
                        onResult(emptyList(), "No se hallaron subtítulos ES/EN para ${candidate.title} ($stremioId)")
                    } else {
                        onResult(foundSubs, "Cargados ${foundSubs.size} subtítulos de ${candidate.title}")
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    onResult(emptyList(), "Error descargando subtítulos: ${e.message}")
                }
            }
        }
    }

    private fun queryAllAddons(type: String, stremioId: String): List<MediaItem.SubtitleConfiguration> {
        val foundSubs = mutableListOf<MediaItem.SubtitleConfiguration>()
        val seenUrls = HashSet<String>()

        for (addon in SUBTITLE_ADDONS) {
            val addonUrl = "${addon.baseUrl}/subtitles/$type/$stremioId.json"
            val jsonStr = httpGet(addonUrl, 8500) ?: continue
            val root = try {
                JSONObject(jsonStr)
            } catch (_: Exception) {
                continue
            }
            val subsArray = root.optJSONArray("subtitles") ?: continue

            var esCount = 0
            var enCount = 0

            for (i in 0 until subsArray.length()) {
                val subObj = subsArray.optJSONObject(i) ?: continue
                val url = subObj.optString("url", "")
                val lang = subObj.optString("lang", "").lowercase(Locale.ROOT)

                if (url.isEmpty() || !seenUrls.add(url)) continue

                val isSpanish = lang == "spa" || lang == "es" || lang.contains("span") ||
                    lang == "spl" || lang == "lat" || lang.startsWith("es-") || lang.startsWith("es_")
                val isEnglish = lang == "eng" || lang == "en" || lang.contains("engl") ||
                    lang.startsWith("en-") || lang.startsWith("en_")

                if (!isSpanish && !isEnglish) continue
                if (isSpanish && esCount >= 10) continue
                if (isEnglish && enCount >= 8) continue

                if (isSpanish) esCount++ else enCount++

                val langLabel = if (isSpanish) "Español #$esCount" else "Inglés #$enCount"
                val mime = if (url.lowercase(Locale.ROOT).endsWith(".vtt")) {
                    MimeTypes.TEXT_VTT
                } else {
                    MimeTypes.APPLICATION_SUBRIP
                }

                val config = MediaItem.SubtitleConfiguration.Builder(Uri.parse(url))
                    .setMimeType(mime)
                    .setLanguage(if (isSpanish) "es" else "en")
                    .setLabel("[${addon.tag}] $langLabel")
                    .setSelectionFlags(if (foundSubs.isEmpty()) C.SELECTION_FLAG_DEFAULT else 0)
                    .build()

                foundSubs.add(config)
            }
        }
        return foundSubs
    }

    /**
     * Descarga y parsea un archivo SRT o WebVTT para el sincronizador en tiempo real y el 2° subtítulo.
     */
    fun downloadAndParseSubtitleAsync(
        urlStr: String,
        onResult: (List<SubEntry>, String?) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        thread(start = true, name = "SubParseThread") {
            try {
                val raw = httpGet(urlStr, 10_000)
                if (raw.isNullOrBlank()) {
                    mainHandler.post { onResult(emptyList(), "No se pudo descargar el subtítulo") }
                    return@thread
                }
                val entries = parseSrtOrVtt(raw)
                mainHandler.post {
                    if (entries.isEmpty()) {
                        onResult(emptyList(), "Archivo de subtítulo vacío o formato no compatible")
                    } else {
                        onResult(entries, null)
                    }
                }
            } catch (e: Exception) {
                mainHandler.post { onResult(emptyList(), "Error cargando subtítulo: ${e.message}") }
            }
        }
    }

    private fun parseSrtOrVtt(rawText: String): List<SubEntry> {
        val clean = rawText.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n")
        val lines = clean.split("\n")
        val result = mutableListOf<SubEntry>()
        val timeRegex = Regex(
            "(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[.,](\\d{3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[.,](\\d{3})"
        )
        val tagRegex = Regex("<[^>]+>|\\{\\\\[^}]+\\}")

        var i = 0
        while (i < lines.size) {
            val match = timeRegex.find(lines[i])
            if (match != null) {
                val startMs = toMillis(
                    match.groupValues[1],
                    match.groupValues[2],
                    match.groupValues[3],
                    match.groupValues[4]
                )
                val endMs = toMillis(
                    match.groupValues[5],
                    match.groupValues[6],
                    match.groupValues[7],
                    match.groupValues[8]
                )
                i++
                val textBuilder = StringBuilder()
                while (i < lines.size && lines[i].isNotBlank()) {
                    val cleanedLine = tagRegex.replace(lines[i], "").trim()
                    if (cleanedLine.isNotEmpty()) {
                        if (textBuilder.isNotEmpty()) textBuilder.append("\n")
                        textBuilder.append(cleanedLine)
                    }
                    i++
                }
                val finalText = textBuilder.toString().trim()
                if (finalText.isNotEmpty() && endMs > startMs) {
                    result.add(SubEntry(startMs, endMs, finalText))
                }
            } else {
                i++
            }
        }
        result.sortBy { it.startMs }
        return result
    }

    private fun toMillis(hStr: String, mStr: String, sStr: String, msStr: String): Long {
        val h = hStr.toLongOrNull() ?: 0L
        val m = mStr.toLongOrNull() ?: 0L
        val s = sStr.toLongOrNull() ?: 0L
        val ms = msStr.toLongOrNull() ?: 0L
        return ((h * 3600) + (m * 60) + s) * 1000L + ms
    }

    private fun extractVideoInfo(intent: Intent, videoUri: Uri): VideoQueryInfo {
        var foundImdb: String? = null
        var rawCandidate = ""

        val extras = intent.extras
        if (extras != null) {
            for (key in extras.keySet()) {
                val value = extras.get(key)?.toString() ?: continue
                val imdbMatch = Regex("(tt\\d{7,9})").find(value)
                if (imdbMatch != null && foundImdb == null) {
                    foundImdb = imdbMatch.value
                }
                if (key.lowercase(Locale.ROOT) in listOf("title", "name", "filename", "android.intent.extra.title")) {
                    if (value.length > rawCandidate.length) rawCandidate = value
                }
            }
        }

        val uriStr = videoUri.toString()
        if (rawCandidate.isEmpty() && (uriStr.contains(":11470") || uriStr.startsWith("http"))) {
            rawCandidate = fetchFilenameFromStremioServer(uriStr) ?: ""
        }

        if (rawCandidate.isEmpty()) {
            rawCandidate = videoUri.lastPathSegment ?: "Video"
        }

        return parseFilename(rawCandidate, foundImdb)
    }

    private fun fetchFilenameFromStremioServer(streamUrl: String): String? {
        try {
            val baseStream = streamUrl.substringBefore("?")
            val statsUrl = if (baseStream.endsWith("/")) "${baseStream}stats.json" else "$baseStream/stats.json"
            val statsJson = httpGet(statsUrl, 2500)
            if (!statsJson.isNullOrEmpty()) {
                val obj = JSONObject(statsJson)
                val streamName = obj.optString("streamName", "")
                if (streamName.isNotEmpty()) return streamName
                val files = obj.optJSONArray("files")
                if (files != null && files.length() > 0) {
                    val firstFile = files.optJSONObject(0)?.optString("name", "") ?: ""
                    if (firstFile.isNotEmpty()) return firstFile
                }
            }
        } catch (_: Exception) {}

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=0-0")
                connectTimeout = 2500
                readTimeout = 2500
            }
            val disposition = conn.getHeaderField("Content-Disposition")
            if (!disposition.isNullOrEmpty()) {
                val match = Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?").find(disposition)
                if (match != null) {
                    return Uri.decode(match.groupValues[1])
                }
            }
        } catch (_: Exception) {
        } finally {
            conn?.disconnect()
        }
        return null
    }

    private fun parseFilename(rawName: String, imdbId: String?): VideoQueryInfo {
        val decoded = Uri.decode(rawName).substringAfterLast("/")
        var working = decoded
            .replace(Regex("\\.(mkv|mp4|avi|mov|webm)$", RegexOption.IGNORE_CASE), "")
            .replace('.', ' ')
            .replace('_', ' ')

        // Soporta S02E10, E10S02 (orden invertido) y 2x10
        var season: Int? = null
        var episode: Int? = null
        val seNormal = Regex("(?i)\\bS(\\d{1,2})\\s*E(\\d{1,3})\\b").find(working)
        val seInverted = Regex("(?i)\\bE(\\d{1,3})\\s*S(\\d{1,2})\\b").find(working)
        val seCross = Regex("(?i)\\b(\\d{1,2})x(\\d{1,3})\\b").find(working)

        when {
            seNormal != null -> {
                season = seNormal.groupValues[1].toIntOrNull()
                episode = seNormal.groupValues[2].toIntOrNull()
                working = working.substring(0, seNormal.range.first)
            }
            seInverted != null -> {
                episode = seInverted.groupValues[1].toIntOrNull()
                season = seInverted.groupValues[2].toIntOrNull()
                working = working.substring(0, seInverted.range.first)
            }
            seCross != null -> {
                season = seCross.groupValues[1].toIntOrNull()
                episode = seCross.groupValues[2].toIntOrNull()
                working = working.substring(0, seCross.range.first)
            }
        }

        var year: String? = null
        val yearMatch = Regex("\\b(19\\d{2}|20\\d{2})\\b").find(working)
        if (yearMatch != null) {
            year = yearMatch.value
            working = working.substring(0, yearMatch.range.first)
        }

        working = working.replace(
            Regex("(?i)\\b(2160p|1080p|720p|480p|4k|uhd|bluray|web-dl|webrip|hdrip|x264|x265|hevc|10bit|hdr|dv).*"),
            ""
        ).trim()

        return VideoQueryInfo(
            rawTitle = decoded,
            cleanTitle = working.ifEmpty { decoded },
            year = year,
            season = season,
            episode = episode,
            imdbId = imdbId
        )
    }

    private fun searchImdbIdInCinemeta(cleanTitle: String, year: String?, type: String): String? {
        val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
        val url = "https://v3-cinemeta.strem.io/catalog/$type/top/search=$encoded.json"
        val jsonStr = httpGet(url, 6000) ?: return null

        val metas = JSONObject(jsonStr).optJSONArray("metas") ?: return null
        if (metas.length() == 0) return null

        if (year != null) {
            for (i in 0 until metas.length()) {
                val meta = metas.getJSONObject(i)
                val releaseInfo = meta.optString("releaseInfo", "")
                if (releaseInfo.startsWith(year)) {
                    return meta.optString("imdb_id").ifEmpty { meta.optString("id") }
                }
            }
        }

        val first = metas.getJSONObject(0)
        return first.optString("imdb_id").ifEmpty { first.optString("id") }
    }

    private fun httpGet(urlStr: String, timeoutMs: Int): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "StremioLitePlayer/1.0")
            }
            if (conn.responseCode in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
