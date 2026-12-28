package io.github.ryanwang2333.rw_player.data

import java.util.Locale

data class SubtitleTrackCandidate(
    val id: String,
    val language: String = "",
    val label: String = "",
    val mimeType: String = "",
    val isExternal: Boolean = false,
    val isForced: Boolean = false,
    val isHearingImpaired: Boolean = false,
)

/**
 * 1:1 移植 Windows 端 `app/lib/player/subtitle_matcher.dart` 的统一字幕打分模型：
 * - 支持同目录字幕偏好记忆（[SeriesSubtitlePref]）；
 * - 支持 `zh`（简体+300 > 繁体+200 > 泛中文+100 > 双语+40 > 特效+5 > 外挂+15 > ASS+12 > SRT+10）、
 *   `en`、`ja`、`auto`、`off`；
 * - 强惩罚 `forced`(-500)、`commentary`(-500)、`SDH/CC`(-400)，带词边界防止误伤 `desc`/`disc`/`french`/`watch`。
 */
object SubtitleMatcher {
    private val chineseLangCodes = listOf(
        "zh", "zh-cn", "zh-hans", "zh-sg", "zh-tw", "zh-hant", "zh-hk",
        "chi", "zho", "chs", "cht", "cmn", "yue", "sc", "tc", "cn",
    )
    private val simplifiedLangCodes = listOf("zh-hans", "zh-cn", "zh-sg", "chs", "sc")
    private val traditionalLangCodes = listOf("zh-hant", "zh-tw", "zh-hk", "cht", "tc")

    private val simplifiedWords = listOf("简体", "简中", "简英", "简双", "简日")
    private val traditionalWords = listOf("繁体", "繁中", "繁英", "繁日", "繁双", "正体")
    private val genericChineseWords = listOf("中英", "中字", "中文", "双语", "双字", "特效", "官译", "国配", "粤语")

    private val simplifiedAsciiTokens = listOf(
        "simplified", "chs", "zh-hans", "zh-cn", "zh-sg", "gb", "sc", "chs&eng", "chs-eng", "sc&en",
    )
    private val traditionalAsciiTokens = listOf(
        "traditional", "cht", "zh-hant", "zh-tw", "zh-hk", "big5", "tc", "cht&eng", "cht-eng", "tc&en",
    )
    private val genericChineseAsciiTokens = listOf(
        "chinese", "mandarin", "cantonese", "zh", "chi", "zho", "cmn", "yue", "cn",
    )
    private val bilingualWords = listOf("简英", "繁英", "简双", "繁双", "简日", "繁日", "中英", "双语", "双字")
    private val bilingualAsciiTokens = listOf("chs&eng", "cht&eng", "chs-eng", "cht-eng", "sc&en", "tc&en", "bilingual")

    private val englishLangCodes = listOf("en", "eng", "en-us", "en-gb")
    private val englishAsciiTokens = listOf("english", "eng", "en-us", "en-gb", "en")
    private val englishWords = listOf("英文", "英语")

    private val japaneseLangCodes = listOf("ja", "jpn", "jp", "ja-jp")
    private val japaneseAsciiTokens = listOf("japanese", "jpn", "ja-jp", "ja", "jp")
    private val japaneseWords = listOf("日文", "日语", "日本語")

    private val forcedAsciiTokens = listOf("forced", "force")
    private val forcedWords = listOf("强制", "招牌")
    private val commentaryAsciiTokens = listOf("commentary")
    private val commentaryWords = listOf("评论", "解说", "导评", "花絮")
    private val sdhAsciiTokens = listOf("sdh", "hearing impaired", "hearing-impaired", "cc")
    private val sdhWords = listOf("听障", "无障碍")

    private val regexCache = mutableMapOf<String, Regex>()

    private fun normalize(raw: String): String = raw.lowercase(Locale.US).replace('_', '-')

    private fun hasBoundedToken(normalizedText: String, token: String): Boolean {
        val normToken = normalize(token)
        val regex = synchronized(regexCache) {
            regexCache.getOrPut(normToken) {
                Regex("(?:^|[^a-z0-9])${Regex.escape(normToken)}(?:\$|[^a-z0-9])")
            }
        }
        return regex.containsMatchIn(normalizedText)
    }

    private fun hasAnyBoundedToken(normalizedText: String, tokens: List<String>): Boolean =
        tokens.any { hasBoundedToken(normalizedText, it) }

    private fun hasAnyWord(text: String, words: List<String>): Boolean =
        words.any { text.contains(it) }

    private fun formatScore(mimeType: String, label: String): Int {
        val m = normalize(mimeType)
        val l = normalize(label)
        return when {
            m.contains("ssa") || m.contains("ass") || l.endsWith(".ass") || l.endsWith(".ssa") -> 12
            m.contains("subrip") || m.contains("vtt") || l.endsWith(".srt") || l.endsWith(".vtt") -> 10
            m.contains("pgs") || m.contains("vobsub") || m.contains("dvd") || l.endsWith(".sup") || l.endsWith(".idx") -> -15
            else -> 0
        }
    }

    private fun penaltyScore(normText: String, isForced: Boolean, isSdh: Boolean): Int {
        var p = 0
        if (isForced || hasAnyBoundedToken(normText, forcedAsciiTokens) || hasAnyWord(normText, forcedWords)) p -= 500
        if (hasAnyBoundedToken(normText, commentaryAsciiTokens) || hasAnyWord(normText, commentaryWords)) p -= 500
        if (isSdh || hasAnyBoundedToken(normText, sdhAsciiTokens) || hasAnyWord(normText, sdhWords)) p -= 400
        return p
    }

    fun scoreCandidate(candidate: SubtitleTrackCandidate, preferredLang: String): Int? {
        val normLang = normalize(candidate.language)
        val normText = normalize("${candidate.label} ${candidate.language}")

        if (preferredLang == "en" || preferredLang == "ja") {
            val isEn = preferredLang == "en"
            val langCodes = if (isEn) englishLangCodes else japaneseLangCodes
            val tokens = if (isEn) englishAsciiTokens else japaneseAsciiTokens
            val words = if (isEn) englishWords else japaneseWords
            val langHit = normLang.isNotEmpty() && hasAnyBoundedToken(normLang, langCodes)
            val textHit = hasAnyWord(normText, words) || hasAnyBoundedToken(normText, tokens)
            if (!langHit && !textHit) return null

            var score = 200
            if (langHit) score += 20
            if (candidate.isExternal) score += 15
            score += formatScore(candidate.mimeType, candidate.label)
            score += penaltyScore(normText, candidate.isForced, candidate.isHearingImpaired)
            return score
        }

        val isSimp = hasAnyBoundedToken(normLang, simplifiedLangCodes) ||
            hasAnyWord(normText, simplifiedWords) ||
            hasAnyBoundedToken(normText, simplifiedAsciiTokens)
        val isTrad = hasAnyBoundedToken(normLang, traditionalLangCodes) ||
            hasAnyWord(normText, traditionalWords) ||
            hasAnyBoundedToken(normText, traditionalAsciiTokens)
        val isGeneric = hasAnyBoundedToken(normLang, chineseLangCodes) ||
            hasAnyWord(normText, genericChineseWords) ||
            hasAnyBoundedToken(normText, genericChineseAsciiTokens)

        val base = when {
            isSimp -> 300
            isTrad -> 200
            isGeneric -> 100
            else -> return null
        }

        var score = base
        if (hasAnyWord(normText, bilingualWords) || hasAnyBoundedToken(normText, bilingualAsciiTokens)) score += 40
        if (normText.contains("特效")) score += 5
        if (candidate.isExternal) score += 15
        score += formatScore(candidate.mimeType, candidate.label)
        score += penaltyScore(normText, candidate.isForced, candidate.isHearingImpaired)
        return score
    }

    fun extractKeywords(text: String): List<String> {
        val norm = normalize(text)
        val candidates = listOf(
            "chs", "cht", "sc", "tc", "cn", "gb", "big5", "zh-cn", "zh-hans",
            "zh-tw", "zh-hant", "zh", "eng", "jpn", "ass", "ssa", "srt", "pgs",
            "简体", "简中", "简英", "繁体", "繁中", "繁英", "中英", "中字", "中文", "双语", "特效",
        )
        return candidates.filter { kw ->
            if (kw.any { it in '\u4e00'..'\u9fff' }) norm.contains(kw) else hasBoundedToken(norm, kw)
        }
    }

    fun buildPrefForCandidate(
        candidate: SubtitleTrackCandidate?,
        allCandidates: List<SubtitleTrackCandidate>,
    ): SeriesSubtitlePref {
        if (candidate == null) {
            return SeriesSubtitlePref(
                sourceType = "none",
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        val idx = allCandidates.indexOfFirst { it.id == candidate.id }.takeIf { it >= 0 }
        return SeriesSubtitlePref(
            sourceType = if (candidate.isExternal) "external" else "embedded",
            language = candidate.language.takeIf { it.isNotBlank() },
            title = candidate.label.takeIf { it.isNotBlank() },
            keywords = extractKeywords("${candidate.label} ${candidate.language} ${candidate.mimeType}"),
            trackIndex = idx,
            externalExt = candidate.label.substringAfterLast('.', "").lowercase(Locale.US)
                .takeIf { candidate.isExternal && it.isNotEmpty() },
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    /** 返回应选中的字幕轨 ID；返回 `null` 表示关闭字幕。 */
    fun pickBestSubtitleId(
        candidates: List<SubtitleTrackCandidate>,
        preferredLang: String,
        seriesPref: SeriesSubtitlePref? = null,
    ): String? {
        if (candidates.isEmpty()) return null

        if (seriesPref != null) {
            if (seriesPref.sourceType == "none") return null
            val sameSource = candidates.filter {
                if (seriesPref.sourceType == "external") it.isExternal else !it.isExternal
            }
            if (sameSource.isNotEmpty()) {
                var bestByPref: SubtitleTrackCandidate? = null
                var bestPrefScore = 0
                sameSource.forEachIndexed { idx, c ->
                    var s = 0
                    if (!seriesPref.title.isNullOrBlank() && c.label.equals(seriesPref.title, ignoreCase = true)) s += 6
                    if (!seriesPref.language.isNullOrBlank() && normalize(c.language) == normalize(seriesPref.language)) s += 4
                    val combined = normalize("${c.label} ${c.language} ${c.mimeType}")
                    for (kw in seriesPref.keywords) {
                        if (combined.contains(normalize(kw))) s += 2
                    }
                    if (seriesPref.trackIndex == idx) s += 1
                    if (s > bestPrefScore) {
                        bestPrefScore = s
                        bestByPref = c
                    }
                }
                bestByPref?.let { return it.id }
            }
        }

        return when (preferredLang.lowercase(Locale.US)) {
            "off" -> null
            "auto" -> candidates.firstOrNull { !it.isExternal }?.id ?: candidates.firstOrNull()?.id
            else -> {
                var bestId: String? = null
                var bestScore = Int.MIN_VALUE
                for (c in candidates) {
                    val s = scoreCandidate(c, preferredLang.lowercase(Locale.US)) ?: continue
                    if (s > bestScore) {
                        bestScore = s
                        bestId = c.id
                    }
                }
                bestId ?: candidates.firstOrNull { it.isExternal }?.id
            }
        }
    }
}
