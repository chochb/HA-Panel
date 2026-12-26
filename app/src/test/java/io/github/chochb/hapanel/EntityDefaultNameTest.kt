package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Standardname wie HA computeEntityNameDisplay: Gerät vor dem Entitätsnamen bei next_name_part "device". */
class EntityDefaultNameTest {
    @Test fun deviceAddedWhenFriendlyLacksIt() =
        assertEquals("Cloud Gateway Fiber Unifi Reboot", Registry.composeDefault("device", "Cloud Gateway Fiber", "Unifi Reboot", "Unifi Reboot"))

    @Test fun friendlyKeptWhenItHasTheDevice() =
        assertNull(Registry.composeDefault("device", "Sun", "Next dusk", "Sun Next dusk"))

    @Test fun noDevicePartWithoutNextNamePart() {
        assertNull(Registry.composeDefault(null, "Cloud Gateway Fiber", "Unifi Reboot", "Unifi Reboot"))
        assertNull(Registry.composeDefault("area", "Cloud Gateway Fiber", "Unifi Reboot", "Unifi Reboot"))
    }

    @Test fun noEntityNameOrDeviceKeepsFriendly() {
        assertNull(Registry.composeDefault("device", "Cloud Gateway Fiber", null, "Cloud Gateway Fiber"))
        assertNull(Registry.composeDefault("device", null, "Unifi Reboot", "Unifi Reboot"))
    }

    @Test fun entityNameWithDevicePrefixNotDoubled() =
        assertNull(Registry.composeDefault("device", "Kitchen", "Kitchen Light", "Kitchen Light"))
}
