package io.github.chochb.hapanel

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** custom:bubble-card (button + pop-up) und Bild-Karten. */
object Bubble {
    /** Pop-ups der aktuellen Ansicht (hash -> Konfiguration). */
    val popups = HashMap<String, JSONObject>()

    fun card(card: JSONObject, p: Panel): View? = when (card.optString("card_type")) {
        "pop-up" -> { popups[card.optString("hash")] = card; null }
        "button", "" -> button(card, p)
        "separator" -> separator(card, p)
        else -> null
    }

    // Farben wie bubble-card (Variablenketten aus bubble-card.js)
    private val BG_BUTTON get() = Theme.color(arrayOf("bubble-button-main-background-color", "bubble-main-background-color", "background-color-2", "secondary-background-color"), C.BTN)
    private val BG_ICON get() = Theme.color(arrayOf("bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)
    private val BG_SUB get() = Theme.color(arrayOf("bubble-sub-button-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)
    private val BG_POPUP get() = Theme.color(arrayOf("bubble-pop-up-main-background-color", "bubble-pop-up-background-color", "bubble-secondary-background-color", "background-color", "secondary-background-color"), C.DIALOG)

    private fun separator(card: JSONObject, p: Panel): View {
        val ctx = p.act
        return TextView(ctx).apply {
            text = card.optString("name"); textSize = 15f; setTextColor(C.TEXT)
            setPadding(ctx.dpi(4), ctx.dpi(8), ctx.dpi(4), ctx.dpi(2))
        }
    }

    private fun button(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        val type = card.optString("button_type", "switch")
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = pressBg(ctx, BG_BUTTON, over(BG_BUTTON, C.TEXT, 0.12f), Theme.px("bubble-button-border-radius") ?: Theme.px("bubble-border-radius") ?: 28f)
            setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6))
            minimumHeight = ctx.dpi(56)
        }
        val icon = IconView(ctx, 40, true).apply { neutralBg = BG_ICON }
        val name = TextView(ctx).apply { textSize = 14f; setTextColor(C.TEXT); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); maxLines = 1 }
        val state = TextView(ctx).apply { textSize = 12f; setTextColor(C.DIM); maxLines = 1 }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(state) }
        root.addView(icon, icon.lp())
        root.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
        if (type == "slider" && id != null) {
            Features.create(JSONObject().put("type", if (Ha.domain(id) == "cover") "cover-position" else "light-brightness"), id, p)?.let {
                root.addView(it, LinearLayout.LayoutParams(0, ctx.dpi(40), 1.2f).apply { marginStart = ctx.dpi(8) })
            }
        }
        subButtons(card, p)?.let { root.addView(it) }
        val showState = card.optBoolean("show_state", false) || type == "state"
        if (!showState) state.visibility = View.GONE
        val iconCfg = card.optString("icon").ifEmpty { null }
        p.bind(id) {
            val st = id?.let { p.state(it) }
            name.text = card.optString("name").ifEmpty { null } ?: id?.let { Ha.friendly(st, it) } ?: ""
            val active = id != null && (type == "switch" || type == "slider") && Ha.isActive(st)
            icon.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:gesture-tap",
                if (active) Ha.activeColor(Ha.domain(id!!), st) else C.TEXT, active)
            if (showState && id != null) state.text = Ha.stateText(id, st)
        }
        // bubble-card: tap_action fuer die Karte, button_action fuer den Hintergrund; hier zusammengefasst
        val actions = card.optJSONObject("button_action")?.let { ba ->
            JSONObject(card.toString()).also { c -> for (k in ba.keys()) if (!card.has(k)) c.put(k, ba.get(k)) }
        } ?: card
        val defTap = if (id != null && type == "switch") "toggle" else if (id != null) "more-info" else "none"
        attachActions(root, p, actions, id, defTap, defHold = if (id != null) "more-info" else "none")
        attachActions(icon, p, actions, id, if (id != null) "more-info" else defTap, defHold = "none")
        return root
    }

    private fun subButtons(card: JSONObject, p: Panel): View? {
        val sb = card.opt("sub_button")
        val list: JSONArray = when (sb) {
            is JSONArray -> sb
            is JSONObject -> sb.optJSONArray("main") ?: return null
            else -> return null
        }
        if (list.length() == 0) return null
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (i in 0 until list.length()) {
            val b = list.optJSONObject(i) ?: continue
            val id = b.optString("entity").ifEmpty { null }
            val ic = IconView(ctx, 36, true).apply { neutralBg = BG_SUB }
            row.addView(ic, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { marginStart = ctx.dpi(6) })
            val iconCfg = b.optString("icon").ifEmpty { null }
            p.bind(id) {
                val st = id?.let { p.state(it) }
                ic.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:circle", if (id != null && Ha.isActive(st) && Ha.domain(id) != "button") Ha.activeColor(Ha.domain(id), st) else C.TEXT, true)
            }
            val defTap = if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else if (id != null) "more-info" else "none"
            attachActions(ic, p, b, id, defTap, defHold = if (id != null) "more-info" else "none")
            p.visibility(ic, b.optJSONArray("visibility"), id)
        }
        return row
    }

    /** Inhalt eines Pop-ups (Kopf, Karten); auch fuer das Echtbild im Builder. */
    fun popupView(card: JSONObject, p: Panel, own: MutableList<() -> Unit>, onClose: () -> Unit): LinearLayout {
        val ctx = p.act
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(BG_POPUP, ctx.dpf(20f))
            setPadding(ctx.dpi(14), ctx.dpi(14), ctx.dpi(14), ctx.dpi(18))
        }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icon = IconView(ctx, 36, true).apply { set(card.optString("icon").ifEmpty { "mdi:dots-horizontal" }, C.TEXT) }
        head.addView(icon, icon.lp())
        head.addView(TextView(ctx).apply { text = card.optString("name"); textSize = 17f; setTextColor(C.TEXT) },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
        head.addView(iconButton(ctx, "mdi:close") { onClose() }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
        col.addView(head)
        val grid = SectionGrid(ctx)
        val prev = p.scope
        p.scope = own
        try {
            Cards.addAll(grid, card.optJSONArray("cards"), p)
        } finally {
            p.scope = prev
        }
        val scroll = ScrollView(ctx).apply { addView(grid) }
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(12) })
        return col
    }

    /** Gerade offenes Pop-up (für Screenshot und Fernsteuerung durch den Panel-Builder). */
    var current: Dialog? = null

    fun closePopup() { current?.dismiss(); current = null }

    fun openPopup(hash: String, p: Panel): Boolean {
        val card = popups[hash] ?: return false
        closePopup()
        val ctx = p.act
        val own = ArrayList<() -> Unit>()
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val closeOnClick = card.optBoolean("close_on_click")
        if (closeOnClick) p.afterAction = { d.dismiss() }
        val col = popupView(card, p, own) { d.dismiss() }
        d.setContentView(col)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((ctx.resources.displayMetrics.widthPixels * 0.94).toInt(), WRAP)
        d.window?.setGravity(Gravity.BOTTOM)
        d.setCanceledOnTouchOutside(true)
        d.setOnShowListener { if (closeOnClick) p.afterAction = { d.dismiss() } }
        d.setOnDismissListener {
            own.forEach { it() }
            p.afterAction = null
            if (current === d) current = null
        }
        current = d
        d.show()
        return true
    }

    /** picture-Karte: image (URL oder media-source) oder image_entity. */
    fun picture(card: JSONObject, p: Panel, fixedRows: Boolean): View {
        val ctx = p.act
        val iv = ImageView(ctx).apply {
            scaleType = if (fixedRows) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = !fixedRows
            background = roundBg(C.TILE, ctx.dpf(12f)); clipToOutline = true
            minimumHeight = ctx.dpi(56)
        }
        val size = ctx.resources.displayMetrics.widthPixels
        val imgEntity = card.optString("image_entity").ifEmpty { null }
        val img = card.opt("image")
        when {
            imgEntity != null -> p.bind(imgEntity) {
                Images.load(p.state(imgEntity)?.attrs?.optString("entity_picture"), iv, size)
            }
            img is String && img.startsWith("media-source://") -> resolve(img, iv, size, p)
            img is String -> Images.load(img, iv, size)
            img is JSONObject -> img.optString("media_content_id").takeIf { it.isNotEmpty() }?.let { resolve(it, iv, size, p) }
        }
        attachActions(iv, p, card, card.optString("entity").ifEmpty { null } ?: imgEntity,
            if (imgEntity != null) "more-info" else "none", defHold = "none")
        return iv
    }

    private fun resolve(mediaId: String, iv: ImageView, size: Int, p: Panel) {
        p.subscription { c ->
            c.request(JSONObject().put("type", "media_source/resolve_media").put("media_content_id", mediaId)) { ok, msg ->
                if (ok) Images.load(msg.optJSONObject("result")?.optString("url"), iv, size)
            }
        }
    }
}
