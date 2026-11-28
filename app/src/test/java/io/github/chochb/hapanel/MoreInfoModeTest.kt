package io.github.chochb.hapanel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HP-024: Unterblatt bis 870 × 500 CSS-px, darüber Dialog (ha-adaptive-dialog). */
class MoreInfoModeTest {
    @Test fun xlQuerIstDialog() = assertTrue(MoreInfo.isDialogMode(1138f, 711f))
    @Test fun x2HochIstUnterblatt() = assertFalse(MoreInfo.isDialogMode(435f, 869f))
    @Test fun grenzeGenau870IstUnterblatt() = assertFalse(MoreInfo.isDialogMode(870f, 711f))
    @Test fun niedrigIstUnterblatt() = assertFalse(MoreInfo.isDialogMode(1138f, 500f))
}
