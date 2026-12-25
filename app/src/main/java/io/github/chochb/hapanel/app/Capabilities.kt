package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONObject

/** Was diese App darstellen kann – gemeinsamer Teil aus den Assets, Karten aus der [CardRegistry]. */
object Capabilities {
    fun build(ctx: Context): JSONObject {
        val caps = JSONObject(ctx.assets.open("capabilities-base.json").bufferedReader().use { it.readText() })
        caps.put("app", "HA Panel").put("app_version", BuildConfigLite.VERSION)
        // ab 3.3.5b3: masonry in Spalten wie HA (MasonryLayout) – „allowed“ für jede Breite (vorher nur unter 600 dp)
        val cards = JSONObject()
        // ab 2.48b4: a broken spec costs only its own card – before, one JSONException dropped all capabilities and
        // the integration stopped checking dashboards (Diagnostics › Findings „not available“ since 2.47)
        for (t in CardRegistry.ALL) for ((type, spec) in t.specs) try { cards.put(type, JSONObject(spec)) }
            catch (e: Exception) { AppLog.add("Kartenangaben $type: ${e.message}") }
        // ab 2.27 (HP-034), ab 3.0 eingebaut (HP-136): Typen aus Kartenvorlagen
        for ((type, spec) in CardTemplates.specs()) if (!cards.has(type)) cards.put(type, spec)
        caps.put("cards", cards)
        // ab 3.4.4 (Int#67/#69): Webinhalte – WebView-Version, RAM, ob iframe/custom:-Karten gehen (Konfigseite sperrt danach)
        runCatching { caps.put("webview", WebSupport.info(ctx)) }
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
