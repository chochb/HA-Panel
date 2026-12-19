package io.github.chochb.hapanel

import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.graphics.drawable.GradientDrawable
import org.json.JSONObject

/**
 * ab 3.3.6b5 (HA-Panel#69): Assist-Dialog wie ha-voice-command-dialog, zum Tippen. Jede Eingabe läuft über
 * assist_pipeline/run (Stufe intent) mit pipeline_id und der Gesprächs-ID der vorigen Antwort.
 */
object AssistDialog {
    /** pipeline_id wie HA: „preferred“/„last_used“/leer = keine Angabe (bevorzugte Pipeline). */
    fun pipelineParam(id: String?): String? = id?.trim()?.takeIf { it.isNotEmpty() && it != "preferred" && it != "last_used" }

    /** Antworttext aus intent-end (intent_output.response.speech.plain.speech). */
    fun speechOf(data: JSONObject?): String? = data?.optJSONObject("intent_output")?.optJSONObject("response")
        ?.optJSONObject("speech")?.optJSONObject("plain")?.optString("speech")?.takeIf { it.isNotEmpty() }

    fun show(act: MainActivity, pipelineId: String?, note: String?) {
        val d = HaDialog(act, I18n.s(R.string.assist_title))
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(act.space(6), act.space(2), act.space(6), act.space(2)) }
        val scroll = ScrollView(act).apply { addView(list) }
        d.content.addView(scroll, LinearLayout.LayoutParams(-1, act.dpi(260)))
        var conversation: String? = null
        var busy = false
        fun bubble(text: String, mine: Boolean, error: Boolean = false) {
            val tv = TextView(act).apply {
                this.text = text; haFont("m", 15f)
                setTextColor(if (mine) android.graphics.Color.WHITE else if (error) Theme.color("error-color", 0xFFDB4437.toInt()) else C.TEXT)
                setPadding(act.space(3), act.space(2), act.space(3), act.space(2))
                background = GradientDrawable().apply { cornerRadius = act.dpf(14f); setColor(if (mine) C.PRIMARY else HaUi.alpha(C.TEXT, 0.08f)) }
            }
            list.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { gravity = if (mine) Gravity.END else Gravity.START; topMargin = act.space(2) })
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
        note?.let { bubble(it, false) }
        val field = d.field(I18n.s(R.string.assist_hint)).apply { setSingleLine(true); imeOptions = EditorInfo.IME_ACTION_SEND }
        fun send() {
            val t = field.text?.toString()?.trim().orEmpty()
            if (t.isEmpty() || busy) return
            val c = act.client
            if (c == null || !act.connected) { bubble(I18n.s(R.string.voice_no_connection), false, true); return }
            field.setText(""); bubble(t, true); busy = true
            val req = JSONObject().put("type", "assist_pipeline/run").put("start_stage", "intent").put("end_stage", "intent")
                .put("input", JSONObject().put("text", t))
            pipelineParam(pipelineId)?.let { req.put("pipeline", it) }
            conversation?.let { req.put("conversation_id", it) }
            var sub = -1
            sub = c.subscribe(req, { ok, r -> if (!ok) { busy = false; bubble(I18n.s(R.string.assist_error, r.optString("message", "?")), false, true) } }) { ev ->
                act.runOnUiThread {
                    val data = ev.optJSONObject("data")
                    when (ev.optString("type")) {
                        "intent-end" -> {
                            data?.optJSONObject("intent_output")?.optString("conversation_id")?.takeIf { it.isNotEmpty() }?.let { conversation = it }
                            speechOf(data)?.let { bubble(it, false) }
                        }
                        "error" -> bubble(I18n.s(R.string.assist_error, data?.optString("message").orEmpty()), false, true)
                        "run-end" -> { busy = false; if (sub >= 0) c.forget(sub) }
                    }
                }
            }
            if (sub < 0) { busy = false; bubble(I18n.s(R.string.voice_no_connection), false, true) }
        }
        field.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { send(); true } else false }
        d.content.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.space(6), act.space(2), act.space(6), act.space(4))
            addView(field, LinearLayout.LayoutParams(0, -2, 1f))
            addView(d.plainIcon("mdi:send") { send() }, LinearLayout.LayoutParams(act.dpi(48), act.dpi(48)))
        }, LinearLayout.LayoutParams(-1, -2))
        d.show()
    }
}
