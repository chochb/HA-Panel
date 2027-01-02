package io.github.chochb.hapanel

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject

/**
 * Diagnose-Bericht (ab 3.1b6, Debug-Strategie Stufe 1): was die App für eine Fehlermeldung beisteuert – App-Log
 * (letzte [LOG_LINES] Zeilen), Absturzberichte mit Stacktrace, Zustand von Bildschirm und Hardware, Speicher.
 * Auf Anfrage „diag_report“; die Integration (ab 3.0.1b6) legt ihn in den HA-Diagnose-Download des Geräts.
 * Freitext ist anonymisiert ([Redact]).
 */
object DiagReport {
    const val LOG_LINES = 500

    fun build(ctx: Context): JSONObject {
        val rt = Runtime.getRuntime()
        return JSONObject()
            .put("app", BuildConfigLite.VERSION)
            .put("uptime_s", SystemClock.elapsedRealtime() / 1000)
            .put("memory_mb", JSONObject().put("used", (rt.totalMemory() - rt.freeMemory()) / 1_048_576).put("max", rt.maxMemory() / 1_048_576))
            .put("screen", safe { Screen.state() })
            .put("hw", safe { Hardware.state() })
            .put("crashes", safe { CrashStore.list(ctx) })
            .put("sensors", safe { SensorRing.json() })  // ab 3.1b7
            .put("health", safe { SafeMode.health(ctx) })  // ab 3.3.4b7 (Int#56): sicherer Modus, Kartenfehler
            .put("memory_reports", safe { MemReport.json(ctx) })  // ab 3.4.5b6 (HA-Panel#88)
            .put("main_probe", safe { MainProbe.json() })  // ab 3.4.13b3
            .put("verbose", AppLog.verbose)
            .put("log", org.json.JSONArray(Redact.text(AppLog.tail(LOG_LINES)).split("\n")))
    }

    private fun safe(f: () -> Any): Any = try { f() } catch (e: Exception) { JSONObject().put("error", e.toString()) }
}
