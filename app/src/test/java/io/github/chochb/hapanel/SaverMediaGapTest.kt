package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3.4.7b7: Abstand der Wiedergabe-Zeile unter der Uhr im Schoner (Forum 1037274). */
class SaverMediaGapTest {
    private val small = 40f

    @Test fun firstRowUnderClockGetsMoreRoom() = assertEquals(56f, mediaGap(small, first = true, sharesClockCell = true), 0.01f)

    @Test fun furtherRowsStayTight() = assertEquals(24f, mediaGap(small, first = false, sharesClockCell = true), 0.01f)

    @Test fun ownPositionStaysTight() = assertEquals(24f, mediaGap(small, first = true, sharesClockCell = false), 0.01f)

    @Test fun moreRoomThanBefore() = assertTrue(mediaGap(small, true, true) > small * 0.6f * 2)

    @Test fun scalesWithTextSize() = assertEquals(2f * mediaGap(small, true, true), mediaGap(2 * small, true, true), 0.01f)
}
