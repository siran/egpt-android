package app.egpt.android.data

import android.app.Application
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiaryCacheTest {
    private fun answer(month: YearMonth) = """{"month":"$month","days":["${month.atDay(1)}","${month.atDay(4)}"]}"""

    @Test fun theLastAnswerPerMonthForTheLatestMonths() {
        val c = RuntimeEnvironment.getApplication()
        val first = YearMonth.of(2024, 1)
        for (n in 0L..24L) DiaryCache.saveMonth(c, first.plusMonths(n), answer(first.plusMonths(n)))
        assertEquals(emptySet<LocalDate>(), DiaryCache.loadMonth(c, first))
        assertEquals(setOf(LocalDate.of(2024, 2, 1), LocalDate.of(2024, 2, 4)), DiaryCache.loadMonth(c, first.plusMonths(1)))
        // An older month asked again is kept, the oldest other one goes.
        DiaryCache.saveMonth(c, first, answer(first))
        assertEquals(2, DiaryCache.loadMonth(c, first).size)
        assertEquals(emptySet<LocalDate>(), DiaryCache.loadMonth(c, first.plusMonths(1)))
    }
}
