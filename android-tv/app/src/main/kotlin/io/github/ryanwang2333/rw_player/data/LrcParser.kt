package io.github.ryanwang2333.rw_player.data

data class LyricLine(
    val timeMs: Long?,
    val text: String,
    val translation: String? = null,
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val isSynced: Boolean,
) {
    val isEmpty: Boolean get() = lines.isEmpty()
    val isNotEmpty: Boolean get() = lines.isNotEmpty()

    companion object {
        val EMPTY = ParsedLyrics(emptyList(), false)
    }
}

/**
 * 1:1 移植 Windows 端 `app/lib/models/lrc_parser.dart`：
 * 支持 `[mm:ss.xx / .xxx / :xx]`、单行多时间戳展开、同时间戳双语合并、`[offset:ms]`、无时间戳纯文本降级与二分查找。
 */
object LrcParser {
    private val timestampRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val offsetRegex = Regex("""^\[\s*offset\s*:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)
    private val metaTagRegex = Regex("""^\[\s*[a-zA-Z]{1,12}\s*:.*]$""")

    private data class TimedEntry(
        val timeMs: Long,
        val order: Int,
        val text: String,
    )

    fun parse(raw: String): ParsedLyrics {
        val cleaned = raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        if (cleaned.isBlank()) return ParsedLyrics.EMPTY

        val rawLines = cleaned.split('\n')
        var offsetMs = 0L
        for (line in rawLines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val offMatch = offsetRegex.matchEntire(trimmed)
            if (offMatch != null) {
                offsetMs = offMatch.groupValues[1].toLongOrNull() ?: 0L
            }
        }

        val entries = mutableListOf<TimedEntry>()
        var order = 0
        for (line in rawLines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val matches = timestampRegex.findAll(trimmed).toList()
            if (matches.isEmpty()) continue
            val text = trimmed.replace(timestampRegex, "").trim()
            if (text.isEmpty()) continue

            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = m.groupValues[3]
                val ms = when {
                    fracRaw.isEmpty() -> 0L
                    fracRaw.length == 1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    fracRaw.length == 2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.substring(0, 3).toLongOrNull() ?: 0L
                }
                val rawMs = min * 60_000L + sec * 1_000L + ms
                val adjustedMs = (rawMs - offsetMs).coerceAtLeast(0L)
                entries.add(TimedEntry(adjustedMs, order++, text))
            }
        }

        if (entries.isEmpty()) {
            val plain = rawLines.mapNotNull { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || offsetRegex.matches(trimmed) || metaTagRegex.matches(trimmed)) {
                    null
                } else {
                    LyricLine(null, trimmed)
                }
            }
            return if (plain.isEmpty()) ParsedLyrics.EMPTY else ParsedLyrics(plain, false)
        }

        entries.sortWith(compareBy<TimedEntry> { it.timeMs }.thenBy { it.order })

        val merged = mutableListOf<LyricLine>()
        var i = 0
        while (i < entries.size) {
            val curTime = entries[i].timeMs
            val group = mutableListOf(entries[i].text)
            var j = i + 1
            while (j < entries.size && entries[j].timeMs == curTime) {
                val candidate = entries[j].text
                if (candidate != group.first()) {
                    group.add(candidate)
                }
                j++
            }
            if (group.size >= 2) {
                merged.add(LyricLine(curTime, group[0], group[1]))
            } else {
                merged.add(LyricLine(curTime, group[0]))
            }
            i = j
        }
        return ParsedLyrics(merged, true)
    }

    fun findActiveIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.lastIndex
        var result = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val t = lines[mid].timeMs ?: return -1
            if (t <= positionMs) {
                result = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return result
    }
}
