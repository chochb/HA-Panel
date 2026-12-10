package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONObject

/** Was diese App darstellen kann – gemeinsamer Teil aus den Assets, Karten aus der [CardRegistry]. */
object Capabilities {
    fun build(ctx: Context): JSONObject {
        val caps = JSONObject(ctx.assets.open("capabilities-base.json").bufferedReader().use { it.readText() })
        caps.put("app", "HA Panel").put("app_version", BuildConfigLite.VERSION)
        // ab 2.49b1 (#15): below 600 px HA's masonry view has one column too – there it looks the same on the display
        val dm = ctx.resources.displayMetrics
        if (dm.widthPixels / dm.density < 600f) caps.optJSONObject("view")?.optJSONObject("values")?.optJSONObject("type")?.let { t ->
            t.optJSONArray("allowed")?.put("masonry")
            t.optJSONArray("partial")?.let { p -> for (i in p.length() - 1 downTo 0) if (p.optString(i) == "masonry") p.remove(i) }
        }
        val cards = JSONObject()
        // ab 2.48b4: a broken spec costs only its own card – before, one JSONException dropped all capabilities and
        // the integration stopped checking dashboards (Diagnostics › Findings „not available“ since 2.47)
        for (t in CardRegistry.ALL) for ((type, spec) in t.specs) try { cards.put(type, JSONObject(spec)) }
            catch (e: Exception) { AppLog.add("Kartenangaben $type: ${e.message}") }
        // ab 2.27 (HP-034), ab 3.0 eingebaut (HP-136): Typen aus Kartenvorlagen
        for ((type, spec) in CardTemplates.specs()) if (!cards.has(type)) cards.put(type, spec)
        caps.put("cards", cards)
        // ab 2.42: M3 Cards m3-badge als unterstützter Badge melden
        caps.optJSONObject("badges")?.put(M3Badge.TYPE, JSONObject(M3Badge.SPEC))
        val features = JSONObject()
        for (t in FeatureRegistry.ALL) for ((type, spec) in t.specs) try { features.put(type, org.json.JSONArray(spec)) }
            catch (e: Exception) { AppLog.add("Feature-Angaben $type: ${e.message}") }
        caps.put("features", features)
        // Stil-Standard (ab 1.13): die Integration prüft card_mod und Bubble-styles dagegen
        caps.put("style", JSONObject(ctx.assets.open("style-standard.json").bufferedReader().use { it.readText() }))
        return caps
    }
}
