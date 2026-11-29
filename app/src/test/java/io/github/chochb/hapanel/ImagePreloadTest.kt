package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ImagePreloadTest {
    @Test fun schluesselOhneTokenNurMitCache() {
        assertEquals("http://ha/api/media_player_proxy/media_player.wz?cache=abc",
            ImagePreload.cacheKey("http://ha/api/media_player_proxy/media_player.wz?token=t1&cache=abc"))
        assertEquals(ImagePreload.cacheKey("http://ha/api/media_player_proxy/m?token=t1&cache=abc"),
            ImagePreload.cacheKey("http://ha/api/media_player_proxy/m?token=t2&cache=abc"))
        assertEquals("http://ha/api/media_player_proxy/m?cache=abc",
            ImagePreload.cacheKey("http://ha/api/media_player_proxy/m?cache=abc&token=t9"))
        // Bild-Entität: Token ist Teil der Adresse, ohne cache bleibt sie unverändert
        assertEquals("http://ha/api/image_proxy/image.k?token=t1", ImagePreload.cacheKey("http://ha/api/image_proxy/image.k?token=t1"))
    }

    @Test fun bildadressenAusKonfiguration() {
        val v = JSONObject("""{"sections":[{"cards":[
            {"type":"picture","image":"/local/a.jpg"},
            {"type":"picture-entity","entity":"camera.x","image":"{{ states('x') }}"},
            {"type":"picture-elements","image":"https://e/b.png","state_image":{"on":"/local/on.png","off":"x"},
             "elements":[{"type":"image","image":"/local/c.png"}]},
            {"type":"tile","entity":"light.a"}]}]}""")
        val out = LinkedHashSet<String>()
        ImagePreload.collectImages(v, out)
        assertEquals(setOf("/local/a.jpg", "https://e/b.png", "/local/on.png", "/local/c.png"), out.toSet())
    }
}
