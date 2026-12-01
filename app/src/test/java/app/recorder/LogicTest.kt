package app.recorder

import app.recorder.domain.*
import app.recorder.ui.trash.daysLeft
import org.junit.Assert.assertEquals
import org.junit.Test

class LogicTest {
    private fun rec(id: Long, title: String, dur: Long, at: Long, fav: Boolean = false) =
        Recording(id, title, "/x/$id", dur, 1, "M4A", at, fav, null)

    private val list = listOf(rec(1, "Beta", 30, 100), rec(2, "alpha", 90, 300, true), rec(3, "Gamma", 60, 200))

    @Test fun sortByDate() = assertEquals(listOf(2L, 3L, 1L), FilterSortRecordingsUseCase()(list, "", false, SortOrder.DATE).map { it.id })
    @Test fun sortByName() = assertEquals(listOf(2L, 1L, 3L), FilterSortRecordingsUseCase()(list, "", false, SortOrder.NAME).map { it.id })
    @Test fun sortByDuration() = assertEquals(listOf(2L, 3L, 1L), FilterSortRecordingsUseCase()(list, "", false, SortOrder.DURATION).map { it.id })
    @Test fun search() = assertEquals(listOf(3L), FilterSortRecordingsUseCase()(list, "gam", false, SortOrder.DATE).map { it.id })
    @Test fun favorites() = assertEquals(listOf(2L), FilterSortRecordingsUseCase()(list, "", true, SortOrder.DATE).map { it.id })
    @Test fun durationFormat() {
        assertEquals("01:05", Formatters.duration(65_000))
        assertEquals("1:02:03", Formatters.duration(3_723_000))
    }
    @Test fun trashDaysLeft() {
        val day = 24L * 3600 * 1000
        assertEquals(30, daysLeft(0, 0))
        assertEquals(20, daysLeft(0, 10 * day))
    }
    @Test fun trimKeepsOnlySelection() {
        val r = SegmentOps.normalized(SegmentOps.trim(SegmentOps.whole(100), 20, 70))
        assertEquals(50L, SegmentOps.keptFrames(r))
        assertEquals(3, r.size)
    }
    @Test fun splitAndToggle() {
        val s = SegmentOps.split(SegmentOps.whole(100), 40)
        val r = SegmentOps.toggleAt(s, 10)
        assertEquals(60L, SegmentOps.keptFrames(r))
        assertEquals(100L, SegmentOps.keptFrames(SegmentOps.toggleAt(r, 10)))
    }

    @Test
    fun `eastern digits become western`() {
        assertEquals("0123456789", Formatters.latinDigits("٠١٢٣٤٥٦٧٨٩"))
        assertEquals("0123456789", Formatters.latinDigits("۰۱۲۳۴۵۶۷۸۹"))
        assertEquals("5 مارس 2026, 14:30", Formatters.latinDigits("٥ مارس ٢٠٢٦, ١٤:٣٠"))
        assertEquals("no digits", Formatters.latinDigits("no digits"))
    }
}
