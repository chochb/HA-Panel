package io.github.chochb.hapanel

import io.github.chochb.hapanel.geraet.KeyMask
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** gpio-Näherung erkennen (2.07): XL gpio_keys meldet „1 8000000000000000“ = F5 (63) und F6 (64). */
class KeyMaskTest {
    @Test fun xlGpioKeys() {
        assertTrue(KeyMask.has("1 8000000000000000", 63))
        assertTrue(KeyMask.has("1 8000000000000000", 64))
        assertFalse(KeyMask.has("1 8000000000000000", 59))
    }

    @Test fun otherNodes() {
        assertFalse(KeyMask.has("7800000000000000", 63))          // adc-keys: F1–F4
        assertTrue(KeyMask.has("7800000000000000", 59))
        assertFalse(KeyMask.has("10 0", 63, 64))                  // rk805 pwrkey
        assertFalse(KeyMask.has("", 63))
        assertFalse(KeyMask.has("0", 63))
    }

    @Test fun words32() {
        assertTrue(KeyMask.has("1 80000000 0", 63, 32))
        assertTrue(KeyMask.has("1 0 0", 64, 32))
    }
}
