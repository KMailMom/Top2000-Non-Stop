package nl.top2000.radio2skipper.data

import android.content.Context
import nl.top2000.radio2skipper.model.Top2000PeakInfo
import java.io.InputStream
import java.text.Normalizer

/**
 * Offline all-time NPO Radio 2 Top 2000 lookup (1999–2026).
 * Matches live Spotify / Sonos / Radio 2 tracks even with "(Remastered)", "- Radio Edit",
 * "feat.", or leading "The " differences.
 */
class Top2000HistoryRepository private constructor(
    private val exactMap: Map<Pair<String, String>, Top2000PeakInfo>,
    private val byTitleMap: Map<String, List<Pair<String, Top2000PeakInfo>>>,
) {

    fun lookup(artist: String, title: String): Top2000PeakInfo? {
        if (title.isBlank()) return null
        val normTitle = normalize(title)
        if (normTitle.isBlank()) return null
        val normArtist = normalize(artist)

        // 1. Exact normalized (artist, title) match
        if (normArtist.isNotBlank()) {
            exactMap[normArtist to normTitle]?.let { return it }
            val noThe = stripLeadingThe(normArtist)
            if (noThe != normArtist) {
                exactMap[noThe to normTitle]?.let { return it }
            }
            exactMap["the $noThe" to normTitle]?.let { return it }
        }

        // 2. Same normalized title + matching artist substring / primary artist
        val candidates = byTitleMap[normTitle] ?: return null
        if (normArtist.isBlank()) {
            return if (candidates.size == 1) candidates.first().second else null
        }

        val cleanArtist = stripLeadingThe(normArtist)
        // Primary artist before comma (Spotify formats duets as "Artist A, Artist B")
        val primaryArtist = stripLeadingThe(normalize(artist.substringBefore(",")))

        for ((candArtist, info) in candidates) {
            val cleanCand = stripLeadingThe(candArtist)
            if (cleanCand == cleanArtist || cleanCand == primaryArtist) return info
            if (cleanCand.length >= 4 && cleanArtist.length >= 4 &&
                (cleanCand.contains(cleanArtist) || cleanArtist.contains(cleanCand) ||
                    (primaryArtist.length >= 4 && cleanCand.contains(primaryArtist)))
            ) {
                return info
            }
        }
        return null
    }

    val size: Int get() = exactMap.size

    companion object {
        private val PARENS_REGEX = Regex("\\s*[(\\[].*?[)\\]]")
        private val DASH_SUFFIX_REGEX = Regex("\\s+-\\s+.*$")
        private val FEAT_REGEX = Regex("\\b(feat\\.?|ft\\.?|featuring|with)\\b.*$")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
        private val COMBINING_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

        fun normalize(input: String): String {
            if (input.isBlank()) return ""
            val nfkd = Normalizer.normalize(input, Normalizer.Form.NFKD)
            var s = COMBINING_REGEX.replace(nfkd, "").lowercase()
            s = PARENS_REGEX.replace(s, " ")
            s = DASH_SUFFIX_REGEX.replace(s, "")
            s = s.replace("&", " and ")
            s = FEAT_REGEX.replace(s, "")
            s = NON_ALNUM_REGEX.replace(s, " ")
            return s.trim()
        }

        private fun stripLeadingThe(s: String): String =
            if (s.startsWith("the ")) s.removePrefix("the ").trim() else s

        fun loadFromAssets(context: Context): Top2000HistoryRepository =
            runCatching {
                context.assets.open("top2000_peaks.tsv").use { loadFromStream(it) }
            }.getOrElse {
                Top2000HistoryRepository(emptyMap(), emptyMap())
            }

        fun loadFromStream(stream: InputStream): Top2000HistoryRepository {
            val exact = HashMap<Pair<String, String>, Top2000PeakInfo>(6000)
            val byTitle = HashMap<String, MutableList<Pair<String, Top2000PeakInfo>>>(5000)
            stream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                val parts = line.split('\t')
                if (parts.size < 6) return@forEachLine
                val na = parts[0]
                val nt = parts[1]
                val bestPos = parts[2].toIntOrNull() ?: return@forEachLine
                val bestYear = parts[3].toIntOrNull() ?: return@forEachLine
                val count = parts[4].toIntOrNull() ?: 1
                val lastYear = parts[5].toIntOrNull() ?: bestYear
                val info = Top2000PeakInfo(
                    bestPosition = bestPos,
                    bestYear = bestYear,
                    appearances = count,
                    lastYear = lastYear,
                )
                exact[na to nt] = info
                byTitle.getOrPut(nt) { mutableListOf() }.add(na to info)
            }
            return Top2000HistoryRepository(exact, byTitle)
        }
    }
}
