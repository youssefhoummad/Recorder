package app.recorder.domain

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/** Builds list content: filter by query and favorites, then sort. Pure, so it is unit tested. */
class FilterSortRecordingsUseCase @Inject constructor() {
    operator fun invoke(
        all: List<Recording>,
        query: String,
        favoritesOnly: Boolean,
        order: SortOrder,
    ): List<Recording> {
        val q = query.trim()
        val filtered = all.filter { r ->
            (!favoritesOnly || r.favorite) && (q.isEmpty() || r.title.contains(q, ignoreCase = true))
        }
        return when (order) {
            SortOrder.DATE -> filtered.sortedByDescending { it.createdAt }
            SortOrder.NAME -> filtered.sortedBy { it.title.lowercase() }
            SortOrder.DURATION -> filtered.sortedByDescending { it.durationMs }
        }
    }
}

class SoftDeleteRecordingsUseCase @Inject constructor(private val repo: RecordingRepository) {
    suspend operator fun invoke(ids: List<Long>) = repo.softDelete(ids, System.currentTimeMillis())
}

class RestoreRecordingsUseCase @Inject constructor(private val repo: RecordingRepository) {
    suspend operator fun invoke(ids: List<Long>) = repo.restore(ids)
}

object Formatters {
    /** 3723000 -> "1:02:03", 65000 -> "01:05". */
    fun duration(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    /** Timer with tenths for the record screen. */
    fun timer(ms: Long): String {
        val tenth = (ms.coerceAtLeast(0) % 1000) / 100
        return duration(ms) + "." + tenth
    }

    fun titleFor(prefix: String, style: NamingStyle, now: Long, counter: Int): String = when (style) {
        NamingStyle.DATE_TIME -> prefix + " " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(now))
        NamingStyle.WEEKDAY_TIME -> latinDigits(prefix + " " + SimpleDateFormat("EEEE HH:mm", Locale.getDefault()).format(Date(now)))
        NamingStyle.COUNTER -> prefix + " " + counter
    }

    fun date(ms: Long, locale: Locale = Locale.getDefault()): String =
        latinDigits(SimpleDateFormat("d MMM yyyy, HH:mm", locale).format(Date(ms)))

    /** Eastern Arabic-Indic and Extended Arabic-Indic digits become Western
     *  0-9: every number in the app reads the same in both languages. */
    fun latinDigits(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                else -> c
            }
        )
    }
}
