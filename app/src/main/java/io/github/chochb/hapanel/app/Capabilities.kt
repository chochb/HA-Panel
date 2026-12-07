package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONObject

/** Was diese App darstellen kann – gemeinsamer Teil aus den Assets, Karten aus der [CardRegistry]. */
object Capabilities {
    fun build(ctx: Context): JSONObject {
        val caps = JSONObject(ctx.assets.open("capabilities-base.json").bufferedReader().use { it.readText() })
        caps.put("app", "HA Panel").put("app_version", BuildConfigLite.VERSION)
        val cards = JSONObject()
        for (t in CardRegistry.ALL) for ((type, spec) in t.specs) cards.put(type, JSONObject(spec))
        // ab 2.27 (HP-034): Typen aus Kartenpaketen
        for ((type, spec) in CardPackages.specs()) if (!cards.has(type)) cards.put(type, spec)
        caps.put("cards", cards)
        // ab 2.42: M3 Cards m3-badge als unterstützter Badge melden
        caps.optJSONObject("badges")?.put(M3Badge.TYPE, JSONObject(M3Badge.SPEC))
        val features = JSONObject()
        for (t in FeatureRegistry.ALL) for ((type, spec) in t.specs) features.put(type, org.json.JSONArray(spec))
        caps.put("features", features)
        // Stil-Standard (ab 1.13): die Integration prüft card_mod und Bubble-styles dagegen
        caps.put("style", JSONObject(ctx.assets.open("style-standard.json").bufferedReader().use { it.readText() }))
        return caps
    }
}
