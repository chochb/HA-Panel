package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JsLiteTest {
    private val p = FakeStates(
        "light.flur" to ("on" to """{"brightness": 128}"""),
        "sensor.temp" to ("21.5" to "{}"),
    )
    private val st = EntityState("on", JSONObject("""{"brightness": 200}"""))

    @Test fun textOhneVorlageBleibt() = assertEquals("Hallo", JsLite.fill("Hallo", st, p))

    @Test fun zustandVergleich() =
        assertEquals("an", JsLite.fill("\${state === 'on' ? 'an' : 'aus'}", st, p))

    @Test fun entityStatePraefix() =
        assertEquals("aus", JsLite.fill("\${entity.state == 'off' ? 'an' : 'aus'}", st, p))

    @Test fun attributNumerisch() =
        assertEquals("hell", JsLite.fill("\${entity.attributes.brightness > 150 ? 'hell' : 'dunkel'}", st, p))

    @Test fun hassStatesAndereEntitaet() =
        assertEquals("warm", JsLite.fill("\${hass.states['sensor.temp'].state >= 21 ? 'warm' : 'kalt'}", null, p))

    @Test fun hassStatesAttribut() =
        assertEquals("1", JsLite.fill("\${hass.states['light.flur'].attributes.brightness < 200 ? 1 : 0}", null, p))

    @Test fun zahlenGleichTrotzSchreibweise() =
        assertEquals("ja", JsLite.fill("\${state == 21.50 ? 'ja' : 'nein'}", EntityState("21.5", JSONObject()), p))

    @Test fun textMitMehrerenVorlagen() =
        assertEquals("Licht: an (hell)", JsLite.fill(
            "Licht: \${state === 'on' ? 'an' : 'aus'} (\${entity.attributes.brightness > 150 ? 'hell' : 'dunkel'})", st, p))

    @Test fun groesserVergleichMitTextIstNichtUnterstuetzt() =
        assertNull(JsLite.fill("\${state > 'a' ? 1 : 0}", st, p))

    @Test fun komplexesJsErgibtNull() =
        assertNull(JsLite.fill("\${states['x'].state.toUpperCase()}", st, p))

    @Test fun fehlendeEntitaetIstLeer() =
        assertEquals("leer", JsLite.fill("\${hass.states['sensor.fehlt'].state === '' ? 'leer' : 'da'}", null, p))
}
