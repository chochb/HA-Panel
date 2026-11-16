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
        caps.put("cards", cards)
        return caps
    }
}
