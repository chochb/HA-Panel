package io.github.chochb.hapanel

import android.content.res.ColorStateList
import android.graphics.Color
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlin.math.abs

/**
 * Mitteilungen und Live-Aktivitäten (ab 1.76, HP-074/HP-075) aus dem Dienst notify.hapanel_<display> der Integration
 * (ab 0.41.0), Datenformat der Companion App. Anzeige als Ebene über der Activity (DecorView), damit sie einen
 * Neuaufbau der Seite übersteht:
 *  - Banner oben (Titel, Text, Symbol, Farbe, Bild, Tasten), verschwindet nach einer Weile, außer `sticky`;
 *  - Live-Aktivitäten (`live_update`) als schmale Leiste unter der Kopfzeile, aktualisiert per gleichem `tag`,
 *    mit Fortschritt (`progress`/`progress_max`) und laufender Uhr (`chronometer` + `when`).
 * Die Integration hält die Liste; beim Verbinden kommt sie vollständig (notify_sync).
 */
object Notifications {
    private val handler = Handler(Looper.getMainLooper())
    private var host: MainActivity? = null
    private var layer: FrameLayout? = null
    private var liveBox: LinearLayout? = null
    private var glow: GlowBar? = null
    /** Nach oben weggewischte Live-Aktivitäten (tag): laufen weiter, sichtbar nur als Leuchtbalken am oberen Rand. */
    private val collapsed = HashSet<String>()
    /** ab 2.47 (HP-116): Modus „Als Badge“ – Live-Aktivitäten stehen gleich als Badge; aufgeklappt nur diese (tag). */
    private val expanded = HashSet<String>()
    /** ab 2.47: im Schoner kurz gezeigte Aktivität (Tippen auf ihr Badge, „Schoner bleibt“) */
    private var peekTag: String? = null
    // ab 3.4.6rc4: per Tippen/Halten eingeblendete Tasten bleiben beim Neuzeichnen (Timer-Takt) offen
    private val openActs = HashSet<String>()
    private fun toggleActs(r: View, tag: String) {
        val show = r.visibility != View.VISIBLE
        r.visibility = if (show) View.VISIBLE else View.GONE
        if (show) openActs.add(tag) else openActs.remove(tag)
    }
    private val unpeek = Runnable { peekTag = null; refresh() }

    /** Darstellung des Leuchtbalkens (Einstellungsseite, Prefs „live_glow“). */
    val GLOW_STYLES = listOf("pulse", "glow", "line", "off")
    fun glowLabel(s: String) = when (s) { "pulse" -> I18n.s(R.string.settings_pulse); "glow" -> I18n.s(R.string.settings_glow); "line" -> I18n.s(R.string.settings_line); else -> I18n.s(R.string.settings_off) }
    fun glowStyle(): String = host?.prefs?.getString("live_glow", "pulse")?.takeIf { it in GLOW_STYLES } ?: "pulse"
    fun setGlowStyle(v: String) { host?.prefs?.edit()?.putString("live_glow", v)?.apply(); refresh() }
    private var bannerBox: FrameLayout? = null
    private var col: LinearLayout? = null
    /** ab 2.27 (HP-079): Dynamic Badges – weggewischte Live-Aktivitäten als leuchtende Badges unter der Kopfzeile. */
    private var dynBox: FlowRow? = null

    // --- Dynamic Badges in der Badge-Leiste der Ansicht (ab 2.27b7, HP-079) ---
    /** Anzeigen (sonst wie vor 2.27 nur Leuchtbalken), auf allen Seiten oder nur der Startseite, Einsortierung. */
    fun dynEnabled(): Boolean = host?.prefs?.getBoolean("dyn_badges", true) ?: true
    fun setDynEnabled(v: Boolean) { host?.prefs?.edit()?.putBoolean("dyn_badges", v)?.apply(); dynChanged() }
    /** ab 2.28: fehlt der Ansicht die Badge-Leiste, eine für Dynamic Badges einblenden (sonst dort keine) */
    fun dynRow(): Boolean = host?.prefs?.getBoolean("dyn_row", true) ?: true
    fun setDynRow(v: Boolean) { host?.prefs?.edit()?.putBoolean("dyn_row", v)?.apply(); dynChanged() }
    /** ab 2.28: Seiten (Pfad oder Nummer), auf denen Dynamic Badges erscheinen; leer = alle (Einstellung in HA) */
    fun dynViews(): List<String> = host?.prefs?.getString("dyn_views", "")?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
    val DYN_POS = listOf("center", "start", "end")
    fun dynPosLabel(s: String) = when (s) { "start" -> I18n.s(R.string.settings_before_first); "end" -> I18n.s(R.string.settings_after_last); else -> I18n.s(R.string.settings_centered) }
    fun dynPos(): String = host?.prefs?.getString("dyn_pos", "center")?.takeIf { it in DYN_POS } ?: "center"
    fun setDynPos(v: String) { host?.prefs?.edit()?.putString("dyn_pos", v)?.apply(); fillHeaders(); reportDyn() }
    /** Badges dieser Ansicht in die Leiste einsortieren? keys: Pfad und Nummer der Ansicht; hasBadges: eigene Badges */
    fun dynOnView(keys: Collection<String>, hasBadges: Boolean = true): Boolean =
        dynEnabled() && dynViews().let { v -> v.isEmpty() || keys.any { it in v } } && (hasBadges || dynRow())

    private fun dynChanged(report: Boolean = true) { host?.render(true); refresh(); if (report) reportDyn() }

    // --- ab 2.47 (HP-116): gleich als Badge, Live-Badges im Schoner ---
    val LIVE_MODES = listOf("bar", "badge")
    fun liveMode(): String = host?.prefs?.getString("live_mode", "bar")?.takeIf { it in LIVE_MODES } ?: "bar"
    fun setLiveMode(v: String) { host?.prefs?.edit()?.putString("live_mode", v)?.apply(); expanded.clear(); collapsed.clear(); dynChanged() }
    private fun badgeMode() = dynEnabled() && liveMode() == "badge"
    fun saverLive(): Boolean = host?.prefs?.getBoolean("live_saver", true) ?: true  // ab 2.54 (HP-132): Standard an
    fun setSaverLive(v: Boolean) { host?.prefs?.edit()?.putBoolean("live_saver", v)?.apply(); refresh(); reportDyn() }
    val SAVER_TAPS = listOf("keep", "close")
    fun saverTap(): String = host?.prefs?.getString("live_saver_tap", "keep")?.takeIf { it in SAVER_TAPS } ?: "keep"
    fun setSaverTap(v: String) { host?.prefs?.edit()?.putString("live_saver_tap", v)?.apply(); reportDyn() }
    /** ab 2.54 (HP-130): Tippen auf ein Live-Badge – „live“ (Standard) klappt die Aktivität auf, Halten bzw. Tippen auf
     *  die Aktivität zeigt die Entität; „entity“ = Verhalten bis 2.53 (Tippen = Entität, Halten = Aktivität). */
    val BADGE_TAPS = listOf("live", "entity")
    val TAP_KINDS = listOf("music", "weather", "timer")  // ab 3.3.6b1: Tippen auf Musik/Wetter im Schoner (TapOpen), nur Sync; ab 3.4.7b5 Timer
    fun badgeTap(): String = host?.prefs?.getString("live_badge_tap", "live")?.takeIf { it in BADGE_TAPS } ?: "live"
    fun setBadgeTap(v: String) { host?.prefs?.edit()?.putString("live_badge_tap", v)?.apply(); reportDyn() }
    /** ab 3.1rc2: Symbol des aktiven Modus links in der Badge-Leiste des Schoners (Option, Standard aus). */
    fun saverMode(): Boolean = host?.prefs?.getBoolean("live_saver_mode", false) ?: false
    /** ab 3.4.5 (HP-155): Badges im Schoner „wrap“ (mehrzeilig, Standard) oder „single“ (eine Zeile; passt es nicht, nur Symbole). */
    val SAVER_LINES = listOf("wrap", "single")
    fun saverLine(): String = host?.prefs?.getString("live_saver_line", "wrap")?.takeIf { it in SAVER_LINES } ?: "wrap"
    private fun entOf(d: JSONObject): String? = d.optString("entity_id").ifEmpty { d.optString("entity") }.ifEmpty { null }
    /** Entität als Pop-up (Mehr-Infos; Live-Badges/-Aktivitäten ohne TapOpen – das gilt nur für den Schoner), solange das Dashboard noch lädt über openEntity. */
    /** ab 3.4.7b5: Timer mit Timer-Liste – „Tippen auf den Timer“ (Karte/Seite/Mehr-Infos); false = Tasten (Standard). */
    private fun timerTap(d: JSONObject): Boolean =
        d.optString("timer_entity").let { e -> e.isNotEmpty() && host?.let { TapOpen.openTimer(it, e) } == true }
    private fun entityPopup(ent: String) { val a = host ?: return; if (a.panelReady) MoreInfo.show(a.panel, ent) else a.openEntity(ent) }
    /** Details zu einem Live-Badge: mitgegebene Karte (data.card), sonst Mehr-Infos der Entität. */
    private fun detailPopup(n: JSONObject, ent: String?) { if (!showCard(n)) ent?.let { entityPopup(it) } }
    /** ab 3.4.5 (#84): hat die Mitteilung etwas zum Öffnen (Karte oder Entität)? */
    private fun hasDetail(n: JSONObject, ent: String?) = ent != null || data(n).has("card")
    /** Live-Aktivität eingeklappt (als Badge)? */
    private fun isCollapsed(tag: String) = if (asBadge(tag)) tag !in expanded else tag in collapsed
    /** ab 2.47b2: je Mitteilung überstimmt data.badge (true/false) den Modus des Displays. */
    private fun asBadge(tag: String): Boolean {
        val b = items.firstOrNull { it.optString("tag") == tag }?.let { data(it).opt("badge") }
        return if (b == null || b == JSONObject.NULL) badgeMode() else truthy(b) && dynEnabled()
    }

    // --- ab 2.47 (HP-118): Anwesenheit – Live-Aktivitäten nur, wenn jemand da ist (Integration ab 2.4.0) ---
    private var presenceHides = false
    /** Von Presence: true = Live-Aktivitäten verbergen (niemand da und „nur bei Anwesenheit“). */
    fun setPresenceHides(v: Boolean) { if (v == presenceHides) return; presenceHides = v; refresh() }
    /** Live-Aktivitäten jetzt zeigen? Sie laufen auch verborgen weiter. */
    fun liveVisible(): Boolean = !presenceHides

    // --- Schoner (ab 2.47): Badge-Reihe oben im Schoner ---
    private var saverRow: java.lang.ref.WeakReference<FlowRow>? = null
    private const val LIVE_TARGET = "live:"
    /** ab 2.54b5: aufgeklappte Aktivität im Schoner („livecard:<tag>“) */
    private const val LIVE_CARD = "livecard:"

    /** Saver.show: Reihe für Live-Badges im Schoner anlegen (oben mittig). */
    fun attachSaver(root: FrameLayout) {
        val a = host ?: return
        val row = FlowRow(a).apply { align = 0 }
        root.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
            .apply { setMargins(a.dpi(16), a.dpi(16), a.dpi(16), 0) })
        saverRow = java.lang.ref.WeakReference(row)
        Probe.rect("saver.badges") { saverRow?.get()?.takeIf { it.isAttachedToWindow }?.let { badgeRect(it) } }
        // ab 2.54b8: Felder des Schoners weichen den Badges aus, nur wenn sie verdeckt würden
        row.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { Saver.avoid(badgeRect(row)) } }
        refresh()
    }

    /** Bildschirmfläche der Badges im Schoner (Vereinigung), null = keine. */
    private fun badgeRect(row: FlowRow): android.graphics.Rect? {
        if (row.childCount == 0 || !row.isShown) return null
        val r = android.graphics.Rect(); val loc = IntArray(2)
        for (i in 0 until row.childCount) {
            val c = row.getChildAt(i)
            if (c.visibility != View.VISIBLE || c.width == 0) continue
            c.getLocationOnScreen(loc)
            val x = loc[0] - c.translationX.toInt()
            r.union(x, loc[1], x + c.width, loc[1] + c.height)
        }
        return r.takeIf { !it.isEmpty }
    }

    fun detachSaver() { saverRow = null; peekTag = null; handler.removeCallbacks(unpeek); refresh() }

    private fun saverLiveOn() = saverLive() && dynEnabled() && Screen.saverShown && saverRow?.get() != null

    private fun fillSaver() {
        val a = host ?: return
        val row = saverRow?.get() ?: return
        row.removeAllViews()
        row.reserve = WhoBadge.reserve  // ab 3.4.9a5: Kreis oben → Leiste lässt Platz
        // ab 3.1rc2: Modus-Symbol (nicht Standard) links vorn, dann linksbündig; ohne Symbol mittig wie bisher
        // ab 3.4.9a3: Badge „Am Display“ (Modus/Benutzer) vorn; ersetzt dann das alte Modus-Symbol
        val who = WhoBadge.rowBadge(a, true)
        // ab 3.4.9a7: zeigt der Schoner „Am Display“ (Badge oder Kreis im Raster), entfällt das alte Modus-Symbol
        val mode = who == null && !WhoBadge.inSaver() && saverMode() && OpMode.known && OpMode.id != "standard"
        row.align = if (mode || who != null) -1 else 0
        if (who != null) row.addView(who)
        if (mode) row.addView(modeBadge(a))
        val single = saverLine() == "single"
        row.maxRows = if (single) 1 else 0
        if (!saverLiveOn() || !liveVisible()) return
        val live = items.filter { isLive(it) }
        fun add(compact: Boolean) { for (n in live) row.addView(dynBadge(a, n, inSaver = true, compact = compact).apply { tag = LIVE_TARGET + n.optString("tag") }) }
        add(false)
        // ab 3.4.5 (HP-155): einzeilig – passen die Badges mit Text nicht in eine Zeile, nur die Symbole (Rest bleibt verborgen)
        if (single && live.size > 1) {
            val w = ((row.parent as? View)?.width?.takeIf { it > 0 } ?: a.resources.displayMetrics.widthPixels) - row.paddingLeft - row.paddingRight -
                ((row.layoutParams as? ViewGroup.MarginLayoutParams)?.let { it.leftMargin + it.rightMargin } ?: 0)
            row.measure(View.MeasureSpec.makeMeasureSpec(w.coerceAtLeast(1), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            if (row.lineCount > 1) {
                for (i in row.childCount - 1 downTo 0) if ((row.getChildAt(i).tag as? String)?.startsWith(LIVE_TARGET) == true) row.removeViewAt(i)
                add(true)
            }
        }
    }

    /**
     * ab 3.4.5 (HP-155): Lage der Badge-Reihe im Schoner – „Musik läuft“ kann sie an den unteren Rand ([bottom]) oder unter
     * die Uhr-/Wetterzeile ([topPx] = Bildschirm-y) legen; sonst oben wie bisher.
     */
    fun placeSaverRow(bottom: Boolean, topPx: Int?) {
        val a = host ?: return
        val row = saverRow?.get() ?: return
        val lp = row.layoutParams as? FrameLayout.LayoutParams ?: return
        val loc = IntArray(2)
        (row.parent as? View)?.getLocationOnScreen(loc)
        val m = a.dpi(16)
        val g = if (bottom) Gravity.BOTTOM else Gravity.TOP
        val top = if (!bottom && topPx != null) (topPx - loc[1]).coerceAtLeast(m) else m
        val bot = if (bottom) m else 0
        if (lp.gravity == g && lp.topMargin == (if (bottom) 0 else top) && lp.bottomMargin == bot) return
        lp.gravity = g; lp.topMargin = if (bottom) 0 else top; lp.bottomMargin = bot
        row.layoutParams = lp
    }

    /** Wechsel des Modus (OpMode.apply): Badge-Leiste des Schoners neu füllen. */
    fun modeChanged() { fillHeaders(); fillSaver() }

    /** Rundes Badge nur mit dem Symbol des aktiven Modus, Rahmen in der Farbe des Modus. */
    private fun modeBadge(a: MainActivity): View {
        val col = OpMode.color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.TEXT
        return FrameLayout(a).apply {
            minimumWidth = a.dpi(36); minimumHeight = a.dpi(36)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(surface()); setStroke(a.dpi(2), HaUi.alpha(col, 0.8f))
            }
            elevation = a.dpf(6f)
            contentDescription = OpMode.name
            addView(IconView(a, 20, false).apply { set(OpMode.icon, col, false); gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(a.dpi(20), a.dpi(20), Gravity.CENTER))
        }
    }

    /** Screen: Live-Badge unter dem Finger im Schoner („live:<tag>“), sonst null. */
    fun saverTargetAt(x: Float, y: Float): String? {
        val row = saverRow?.get() ?: return null
        if (!row.isShown) return null
        val loc = IntArray(2)
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i)
            if (v.width == 0) continue  // ab 3.4.5: in der einzeiligen Reihe nicht gezeigt
            v.getLocationOnScreen(loc)
            if (x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height) return v.tag as? String
        }
        // ab 2.54b5: die im Schoner aufgeklappte Aktivität selbst
        val tag = peekTag ?: return null
        val box = liveBox?.takeIf { it.isShown } ?: return null
        for (i in 0 until box.childCount) {
            val v = box.getChildAt(i)
            v.getLocationOnScreen(loc)
            if (x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height) return LIVE_CARD + tag
        }
        return null
    }

    /** Screen: Tippen auf ein Live-Badge lässt den Schoner stehen? */
    fun saverTapKeeps(id: String?): Boolean = id != null && isLiveTarget(id) && saverTap() == "keep"

    /** Tippen auf ein Live-Badge im Schoner: Bezugs-Entität als Pop-up, sonst die Aktivität groß (im Schoner 8 s). */
    fun tapFromSaver(id: String) {
        val a = host ?: return
        // ab 2.54b5: Tippen auf die aufgeklappte Aktivität im Schoner → Pop-up (Karte/Entität) über dem Schoner
        if (id.startsWith(LIVE_CARD)) {
            val n = items.firstOrNull { it.optString("tag") == id.removePrefix(LIVE_CARD) } ?: return
            if (Screen.saverShown) { handler.removeCallbacks(unpeek); handler.postDelayed(unpeek, 8000) }
            if (!runAction(n, false, popup = true) && !timerTap(data(n))) entOf(data(n))?.let { entityPopup(it) }
                ?: run { if (truthy(data(n).opt("voice_timer")) && (!n.optBoolean("local") || n.optBoolean("local_alert"))) dismiss(n.optString("tag")) }
            return
        }
        val tag = id.removePrefix(LIVE_TARGET)
        val n = items.firstOrNull { it.optString("tag") == tag } ?: return
        val d = data(n)
        val ent = entOf(d)
        if (hasDetail(n, ent) && badgeTap() == "entity") { detailPopup(n, ent); return }
        if (timerTap(d)) return  // ab 3.4.7b5: Timer-Pille im Schoner öffnet gleich Karte/Seite/Mehr-Infos
        if (Screen.saverShown) { peekTag = tag; handler.removeCallbacks(unpeek); handler.postDelayed(unpeek, peekMs(d)); refresh() }
        else { if (asBadge(tag)) expanded.add(tag) else collapsed.remove(tag); refresh() }
    }

    /** ab 3.0b7: Berührung auf der im Schoner aufgeklappten Aktivität geht an die Karte selbst (gleiche Wisch-Optionen wie im Dashboard). */
    fun saverPassThrough(id: String?): Boolean {
        if (id == null || !id.startsWith(LIVE_CARD) || saverViewOf(id) == null) return false
        handler.removeCallbacks(unpeek)  // während der Bedienung nicht zuklappen
        return true
    }

    /** ab 3.0b7: nach jeder Bedienung der aufgeklappten Aktivität im Schoner bleibt sie wieder 8 s (offene Tasten/Stumm-Auswahl länger). */
    fun saverPassEnd() {
        if (!Screen.saverShown || peekTag == null) return
        handler.removeCallbacks(unpeek); handler.postDelayed(unpeek, PEEK_OPEN_MS)
    }
    private const val PEEK_OPEN_MS = 15_000L
    /** ab 3.4.6rc2: Aktivität mit Tasten (z. B. Timer) bleibt im Schoner 30 s aufgeklappt, sonst 8 s. */
    internal fun peekMs(d: JSONObject): Long = if (truthy(d.opt("actions_visible")) || hasActions(d)) 30_000L else 8_000L
    private fun hasActions(d: JSONObject) = (d.optJSONArray("actions")?.length() ?: 0) > 0

    fun isLiveTarget(id: String) = id.startsWith(LIVE_TARGET) || id.startsWith(LIVE_CARD)

    /** ab 2.54b8: Ansicht zum Ziel im Schoner (Live-Badge in der Reihe oder die aufgeklappte Aktivität). */
    private fun saverViewOf(id: String): View? {
        if (id.startsWith(LIVE_CARD)) return liveBox?.takeIf { peekTag != null && it.childCount > 0 }?.getChildAt(0)
        val row = saverRow?.get() ?: return null
        return (0 until row.childCount).map { row.getChildAt(it) }.firstOrNull { it.tag == id }
    }

    /** ab 2.54b8: beim Wischen folgt das Live-Element dem Finger; losgelassen gleitet es zurück. */
    fun dragInSaver(id: String, dx: Float, end: Boolean) {
        if (!isLiveTarget(id)) return
        val v = saverViewOf(id) ?: return
        if (end) { v.animate().translationX(0f).alpha(1f).setDuration(160).start(); return }
        v.animate().cancel()
        v.translationX = dx
        v.alpha = (1f - Math.abs(dx) / (v.width.coerceAtLeast(1) * 1.2f)).coerceIn(0.3f, 1f)
    }

    /**
     * Live-Element im Schoner seitlich weggewischt (ab 2.54b6), Schoner bleibt.
     * ab 2.54b8 (wie in der Ansicht seit 2.27b6): Badge → Aktivität löschen; aufgeklappte Aktivität → nur zuklappen, Badge bleibt.
     * Das Element gleitet in Wischrichtung hinaus.
     */
    fun swipeFromSaver(id: String, dx: Float): Boolean {
        if (!isLiveTarget(id)) return false
        val card = id.startsWith(LIVE_CARD)
        val tag = id.removePrefix(LIVE_CARD).removePrefix(LIVE_TARGET)
        if (items.none { it.optString("tag") == tag }) return false
        fun done() {
            if (card) { if (peekTag == tag) { peekTag = null; handler.removeCallbacks(unpeek); refresh() }; AppLog.add("Live-Aktivität im Schoner zugeklappt: $tag") }
            else { if (peekTag == tag) { peekTag = null; handler.removeCallbacks(unpeek) }; AppLog.add("Live-Aktivität im Schoner weggewischt: $tag"); dismiss(tag) }
        }
        val v = saverViewOf(id)
        if (v == null) { done(); return true }
        val out = (if (dx < 0) -1 else 1) * (v.width + Math.abs(v.translationX)).coerceAtLeast(200f)
        v.animate().translationX(out).alpha(0f).setDuration(180).withEndAction { done() }.start()
        return true
    }

    /** ab 2.28: Einstellungen auch in der Integration (Seitenleiste); Änderungen am Display melden (op „badges“). */
    fun dynJson(): JSONObject = JSONObject().put("enabled", dynEnabled()).put("row", dynRow())
        .put("views", org.json.JSONArray(dynViews())).put("pos", dynPos())
        .put("mode", liveMode()).put("saver", saverLive()).put("saver_tap", saverTap()).put("badge_tap", badgeTap()).put("saver_mode", saverMode())
        .put("saver_line", saverLine())
        .also { j -> host?.let { h -> for (k in TAP_KINDS) TapOpen.report(h, k).let { r -> j.put("${k}_tap", r.optString("tap")).put("${k}_card", r.optString("card")).put("${k}_path", r.optString("path")) } } }
    private fun reportDyn() { send(JSONObject().put("op", "badges").put("badges", dynJson())) }

    /** Von der Integration (notify_sync / notify_badges): übernehmen, ohne zurückzumelden. */
    fun applyDyn(b: JSONObject?) {
        b ?: return
        val e = host?.prefs?.edit() ?: return
        if (b.has("enabled")) e.putBoolean("dyn_badges", b.optBoolean("enabled", true))
        if (b.has("row")) e.putBoolean("dyn_row", b.optBoolean("row", true))
        b.optJSONArray("views")?.let { a -> e.putString("dyn_views", (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.joinToString("\n")) }
        b.optString("pos").takeIf { it in DYN_POS }?.let { e.putString("dyn_pos", it) }
        // ab 2.47 (Integration ab 2.4.0)
        b.optString("mode").takeIf { it in LIVE_MODES }?.let { if (it != liveMode()) { expanded.clear(); collapsed.clear() }; e.putString("live_mode", it) }
        if (b.has("saver")) e.putBoolean("live_saver", b.optBoolean("saver"))
        b.optString("saver_tap").takeIf { it in SAVER_TAPS }?.let { e.putString("live_saver_tap", it) }
        b.optString("badge_tap").takeIf { it in BADGE_TAPS }?.let { e.putString("live_badge_tap", it) }  // ab 2.54 (HP-130)
        if (b.has("saver_mode")) e.putBoolean("live_saver_mode", b.optBoolean("saver_mode"))  // ab 3.1rc2
        b.optString("saver_line").takeIf { it in SAVER_LINES }?.let { e.putString("live_saver_line", it) }  // ab 3.4.5 (HP-155)
        // ab 3.3.5b2: Tippen auf Musik; ab 3.3.6b1 auch Wetter und beliebige Karte (card + <art>_card)
        for (k in TAP_KINDS) {
            b.optString("${k}_tap").takeIf { it in TapOpen.MODES }?.let { e.putString("${k}_tap", it) }
            if (b.has("${k}_card")) e.putString("${k}_card", b.optString("${k}_card").trim())
            if (b.has("${k}_path")) e.putString("${k}_path", b.optString("${k}_path").trim())
        }
        val before = dynJson().toString()
        e.apply()
        if (dynJson().toString() != before) dynChanged(report = false)
    }

    private class Slot(val row: java.lang.ref.WeakReference<FlowRow>, val box: java.lang.ref.WeakReference<View>?)
    private val slots = ArrayList<Slot>()
    private val DYN_MARK = Any()

    /** Badge-Leiste einer gebauten Ansicht anmelden; box: Kopf, der nur für Dynamic Badges besteht (leer ausblenden). */
    fun registerHeader(row: FlowRow, box: View?) {
        slots.removeAll { it.row.get() == null }
        val sl = Slot(java.lang.ref.WeakReference(row), box?.let { java.lang.ref.WeakReference(it) })
        slots += sl
        fill(sl)
    }

    /** ab 3.4.9a5: Kreis „Am Display“ neu gelegt → Badge-Leisten neu füllen (Platz für den Kreis). */
    fun whoChanged() { reserveRows.removeAll { it.get() == null }; for (w in reserveRows) w.get()?.let { applyReserve(it) }; fillHeaders(); fillSaver() }

    // ab 3.4.9a6: alle Kopf-Badge-Leisten (auch ohne Dynamic Badges) halten Platz für den Kreis frei
    private val reserveRows = ArrayList<java.lang.ref.WeakReference<FlowRow>>()
    fun trackReserve(row: FlowRow) { reserveRows.removeAll { it.get() == null }; reserveRows += java.lang.ref.WeakReference(row); applyReserve(row) }
    /** Platz für den Kreis: Umbruch-Leiste über [FlowRow.reserve], Leiste mit Bildlauf über den Rand des Bildlaufs (Inhalt endet vor dem Kreis). */
    private fun applyReserve(row: FlowRow) {
        val r = WhoBadge.reserve
        val hs = row.parent as? android.widget.HorizontalScrollView
        if (row.nowrap && hs != null) { row.reserve = intArrayOf(0, 0, 0); if (hs.paddingLeft != r[0] || hs.paddingTop != r[1] || hs.paddingRight != r[2]) hs.setPadding(r[0], r[1], r[2], 0) }
        else row.reserve = r
    }

    private fun fillHeaders() { slots.removeAll { it.row.get() == null }; for (sl in slots) fill(sl) }

    private fun fill(sl: Slot) {
        val a = host ?: return
        val row = sl.row.get() ?: return
        for (i in row.childCount - 1 downTo 0) row.getChildAt(i).tag.let { t -> if (t === DYN_MARK || t == WhoBadge.ID) row.removeViewAt(i) }
        val dyn = if (dynEnabled() && liveVisible()) items.filter { isLive(it) && isCollapsed(it.optString("tag")) } else emptyList()
        val fixed = row.childCount
        var at = when (dynPos()) { "start" -> 0; "end" -> fixed; else -> fixed / 2 }
        for (n in dyn) row.addView(dynBadge(a, n).apply { tag = DYN_MARK }, at++)
        // ab 3.4.9a3: Badge „Am Display“ (Modus/Benutzer) immer ganz vorn
        WhoBadge.rowBadge(a)?.let { row.addView(it, 0) }
        applyReserve(row)  // ab 3.4.9a5: Kreis oben → Leiste lässt Platz (a6: auch mit Bildlauf)
        sl.box?.get()?.visibility = if (row.childCount == 0) View.GONE else View.VISIBLE
    }

    // --- Lage und Wischrichtung (ab 1.80, Einstellungsseite) ---
    val POSITIONS = listOf("top", "center", "bottom")
    fun posLabel(s: String) = when (s) { "center" -> I18n.s(R.string.settings_center); "bottom" -> I18n.s(R.string.settings_bottom); else -> I18n.s(R.string.settings_top) }
    fun position(): String = host?.prefs?.getString("notif_pos", "top")?.takeIf { it in POSITIONS } ?: "top"
    fun setPosition(v: String) { host?.prefs?.edit()?.putString("notif_pos", v)?.apply(); applyLayout(); refresh() }
    fun offsetDp(): Int = host?.prefs?.getInt("notif_offset", 0) ?: 0
    fun setOffsetDp(v: Int) { host?.prefs?.edit()?.putInt("notif_offset", v)?.apply(); applyLayout() }
    val SWIPES = listOf("auto", "up", "down")
    fun swipeLabel(s: String) = when (s) { "up" -> I18n.s(R.string.settings_up); "down" -> I18n.s(R.string.settings_down); else -> I18n.s(R.string.settings_nearest_edge) }
    fun swipeSetting(): String = host?.prefs?.getString("notif_swipe", "auto")?.takeIf { it in SWIPES } ?: "auto"
    fun setSwipe(v: String) { host?.prefs?.edit()?.putString("notif_swipe", v)?.apply(); applyLayout(); refresh() }
    val SIDES = listOf("both", "left", "right", "off")
    fun sideLabel(s: String) = when (s) { "left" -> I18n.s(R.string.settings_left); "right" -> I18n.s(R.string.settings_right); "off" -> I18n.s(R.string.settings_off); else -> I18n.s(R.string.settings_both_sides) }
    fun sideSetting(): String = host?.prefs?.getString("notif_side", "both")?.takeIf { it in SIDES } ?: "both"
    fun setSide(v: String) { host?.prefs?.edit()?.putString("notif_side", v)?.apply() }
    /** Seitliches Wegschieben in Richtung dx erlaubt? */
    fun sideAllowed(dx: Float): Boolean = when (sideSetting()) { "off" -> false; "left" -> dx < 0; "right" -> dx > 0; else -> true }

    /** Wegschieben: -1 nach oben, +1 nach unten; „auto“ zum Rand, an dem die Mitteilungen stehen. */
    fun swipeDir(): Int = when (swipeSetting()) { "up" -> -1; "down" -> 1; else -> if (position() == "bottom") 1 else -1 }

    private fun applyLayout() {
        val a = host ?: return
        col?.let { c ->
            val lp = (c.layoutParams as? FrameLayout.LayoutParams) ?: return@let
            val off = a.dpi(offsetDp())
            lp.gravity = when (position()) { "center" -> Gravity.CENTER_VERTICAL; "bottom" -> Gravity.BOTTOM; else -> Gravity.TOP }
            lp.topMargin = if (position() == "bottom") 0 else off
            lp.bottomMargin = if (position() == "bottom") off + a.dpi(12) else 0
            c.layoutParams = lp
        }
        glow?.let { g ->
            val lp = (g.layoutParams as? FrameLayout.LayoutParams) ?: return@let
            g.atBottom = swipeDir() > 0
            lp.gravity = if (g.atBottom) Gravity.BOTTOM else Gravity.TOP
            g.layoutParams = lp; g.invalidate()
        }
    }
    private var bannerTag: String? = null

    /** Offene Mitteilungen in Eingangsreihenfolge (älteste zuerst). */
    val items = ArrayList<JSONObject>()
    private val seen = HashSet<String>()
    /** ab 3.3.2b2 (Int#47): offene Karten-Pop-ups je Mitteilungs-tag, schließen mit der Mitteilung. */
    private val cardPopups = HashMap<String, M3Sheet.Handle>()

    /** Liste geändert (Einstellungsseite). */
    var onChange: (() -> Unit)? = null

    private const val BANNER_MS = 10_000L

    fun attach(a: MainActivity) {
        host = a
        val decor = a.window.decorView as? ViewGroup ?: return
        layer?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val l = FrameLayout(a).apply { isClickable = false; isFocusable = false; elevation = a.dpf(12f) }
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        this.col = col
        bannerBox = FrameLayout(a)
        liveBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(bannerBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(liveBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dynBox = FlowRow(a).apply { align = 0 }
        col.addView(dynBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(a.dpi(12), a.dpi(8), a.dpi(12), 0) })
        l.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        // Leuchtbalken oben (ab 1.78): Tippen oder nach unten wischen zeigt alle laufenden Aktivitäten
        glow = GlowBar(a) { openAll() }.also { g ->
            g.visibility = View.GONE
            l.addView(g, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dpi(28), Gravity.TOP))
        }
        decor.addView(l, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        layer = l
        glow?.let { Probe.mark(it, "notify.glow") }; bannerBox?.let { Probe.mark(it, "notify.banner") }
        liveBox?.let { Probe.mark(it, "notify.live") }; dynBox?.let { Probe.mark(it, "notify.dyn") }
        bannerTag = null
        applyLayout()
        refresh()
    }

    fun detach(a: MainActivity) { if (host === a) { glow?.stop(); host = null; layer = null; liveBox = null; bannerBox = null; glow = null; col = null; dynBox = null } }

    /** Live-Aktivität nach oben wegwischen: läuft weiter, ab 2.27 als Dynamic Badge (vorher Leuchtbalken). */
    fun collapse(tag: String) {
        // ab 3.0b7: im Schoner klappt nur die angetippte Aktivität zu (Badge bleibt), am Dashboard ändert sich nichts
        if (Screen.saverShown && peekTag == tag) { peekTag = null; handler.removeCallbacks(unpeek); AppLog.add("Live-Aktivität im Schoner zugeklappt: $tag"); refresh(); return }
        if (asBadge(tag)) expanded.remove(tag) else collapsed.add(tag); refresh()
    }

    /** Nach unten wischen am oberen Rand: alle laufenden Aktivitäten wieder zeigen. */
    fun expandAll() {
        val hidden = items.filter { isLive(it) }.map { it.optString("tag") }.filter { isCollapsed(it) }
        if (hidden.isEmpty()) return
        for (t in hidden) if (asBadge(t)) expanded.add(t) else collapsed.remove(t)
        refresh()
    }

    /** Leuchtbalken (ab 1.83): eingeklappte Aktivitäten zeigen, sonst die neueste Mitteilung als Banner. */
    private fun openAll() {
        expandAll()
        if (bannerTag == null) items.lastOrNull { !isLive(it) }?.let { showBanner(it) }
    }

    // --- Aufträge der Integration -----------------------------------------------------------------------------

    fun add(n: JSONObject?) {
        n ?: return
        val tag = n.optString("tag").ifEmpty { return }
        val known = items.indexOfFirst { it.optString("tag") == tag }
        if (known >= 0) items[known] = n else items.add(n)
        val d = data(n)
        val live = isLive(n)
        AppLog.add("Mitteilung" + (if (live) " (live)" else "") + ": ${n.optString("title").ifEmpty { n.optString("message") }.take(60)}")
        // Live-Aktivitäten aktualisieren still; nur das erste Mal (bzw. ohne alert_once) melden
        val alert = !live || (known < 0 && !truthy(d.opt("alert_once")))
        // ab 2.47 (HP-118): verborgene Live-Aktivitäten (niemand da) melden sich nicht
        if (alert && !(live && !liveVisible()) && seen.add(tag + ":" + n.optLong("created")) && !muted(tag)) {
            wakeFor(d)
            // ab 3.4.6rc2: data.sound_repeat = Ton mehrmals (alle 3 s), solange die Mitteilung da ist;
            // ab 3.4.7rc1 Klingeltöne (Dateien) und data.sound_ring_s = Klingeldauer (TimerTones)
            if (wantsSound(d)) startRing(tag, d, soundName(d))
            else if (truthy(d.opt("voice_timer")) && d.optInt("speaker_ring_s") > 0) listenStop(tag, d.optInt("speaker_ring_s"))
            if (!live) showBanner(n)
            // ab 2.54 (HP-129): data.popup = Karte sofort zeigen
            if (truthy(d.opt("popup")) && d.has("card")) handler.postDelayed({ if (showCard(n) && !live) hideBanner() }, 300)
        }
        if (bannerTag == tag) { if (live) hideBanner() else showBanner(n) }
        refresh()
    }

    /**
     * ab 3.4.6rc2: Live-Aktivität, die nur in der App entsteht (Sprach-Timer). Kein Banner, kein Wecken, kein Log je
     * Aktualisierung; bleibt beim Abgleich mit der Integration (sync) erhalten und wird ihr nie gemeldet.
     */
    fun putLocal(n: JSONObject) {
        val tag = n.put("local", true).optString("tag").ifEmpty { return }
        val known = items.indexOfFirst { it.optString("tag") == tag }
        if (known >= 0) items[known] = n else items.add(n)
        refresh()
    }

    /** ab 3.4.6rc4: Ablaufmeldung eines lokalen Timers – meldet sich wie eine Mitteilung (Ton, Wecken, Leuchtrand),
     *  bleibt beim Abgleich erhalten; Antippen/Wegwischen entfernt sie nur am Display. */
    fun addLocalAlert(n: JSONObject) = add(n.put("local", true).put("local_alert", true))

    private fun isLocal(tag: String) = items.any { it.optString("tag") == tag && it.optBoolean("local") }

    // --- Klingeln (ab 3.4.7rc1) ---------------------------------------------------------------------------------

    /** Tags abgelaufener Timer, die gerade klingeln; solange hört der Sprachassistent auch auf „Stopp“. */
    private val ringTags = HashSet<String>()

    fun timerRinging(): Boolean = ringTags.isNotEmpty()

    private fun startRing(tag: String, d: JSONObject, name: String) {
        val a = host ?: return
        val timer = truthy(d.opt("voice_timer"))
        val secs = if (d.has("sound_ring_s")) d.optInt("sound_ring_s").coerceIn(1, 600) else null
        val times = d.optInt("sound_repeat", 1).coerceIn(1, 200)  // ab 3.4.6rc3: bis 200 (= 10 min, „bis zur Bestätigung“)
        if (timer) { ringTags.add(tag); Voice.stopWanted = true }
        TimerTones.ring(a, name, d.optString("sound_url"), secs, times,
            still = { items.any { it.optString("tag") == tag } && !muted(tag) && (!timer || tag in ringTags) },
            playOther = { playSound(name) }, ended = { endRing(tag) })
    }

    /**
     * ab 3.4.7rc2: Display still, aber der Lautsprecher klingelt (Integration ab 3.2.8rc3: data.speaker_ring_s) –
     * solange hört der Sprachassistent auf „Stopp“ bzw. das Aktivwort und bestätigt dann überall.
     */
    private fun listenStop(tag: String, secs: Int) {
        ringTags.add(tag)
        Voice.stopWanted = true
        handler.postDelayed({ endRing(tag) }, secs.coerceIn(5, 600) * 1000L)
    }

    private fun endRing(tag: String) {
        if (ringTags.remove(tag) && ringTags.isEmpty()) Voice.stopWanted = false
    }

    private fun silence() {
        TimerTones.stop()
        ringing?.let { r -> runCatching { r.stop() } }
        ringing = null
    }

    /**
     * ab 3.4.7rc1: Klingeln per Sprache beenden („Stopp“ oder Aktivwort, während ein Timer klingelt): Ablaufmeldungen
     * bestätigen wie Antippen – die Integration räumt sie überall ab und hält den Lautsprecher an. false = nichts klingelt.
     */
    fun stopTimerRinging(): Boolean {
        if (ringTags.isEmpty()) return false
        val tags = ringTags.toList()
        ringTags.clear()
        Voice.stopWanted = false
        silence()
        AppLog.add("Timer-Klingeln per Sprache beendet")
        for (t in tags) dismiss(t, "voice")
        return true
    }

    fun clear(tag: String) {
        if (tag in ringTags) { endRing(tag); silence() }
        openActs.remove(tag)
        if (items.removeAll { it.optString("tag") == tag }) refresh()
        if (bannerTag == tag) hideBanner()
    }

    /** mute: Stumm-Stand der Integration (ab 0.42.0), null = ältere Integration. */
    fun sync(list: JSONArray?, mute: Long? = null) {
        if (mute != null) setMute(mute, report = false, refreshNow = false)
        val before = items.map { it.optString("tag") }.toSet()
        val locals = items.filter { it.optBoolean("local") }
        items.clear()
        for (i in 0 until (list?.length() ?: 0)) list?.optJSONObject(i)?.let { items.add(it) }
        items.addAll(locals)
        // nach dem Verbinden: neue (verpasste) Mitteilungen einmal zeigen, bekannte still übernehmen
        items.lastOrNull { it.optString("tag") !in before && !isLive(it) }?.let { n ->
            if (seen.add(n.optString("tag") + ":" + n.optLong("created")) && !muted(n.optString("tag"))) { wakeFor(data(n)); showBanner(n) }
        }
        if (bannerTag != null && bannerTag != LIST && items.none { it.optString("tag") == bannerTag }) hideBanner()
        refresh()
    }

    // --- Stumm (ab 1.81): Halten ohne hold_action ---------------------------------------------------------------

    /** Stummgeschaltete Mitteilungen (tag): Aktualisierungen ohne Banner, Ton und Wecken. */
    private val mutedTags = HashSet<String>()

    /** Alle Mitteilungen stumm bis (ms, Prefs „notif_mute_until“); -1 = bis zum Ausschalten (HA-Schalter, ab 1.82). */
    private fun mutedUntil(): Long = host?.prefs?.getLong("notif_mute_until", 0L) ?: 0L

    private fun allMuted(): Boolean = mutedUntil().let { it == -1L || it > System.currentTimeMillis() }

    fun muted(tag: String): Boolean = tag in mutedTags || (allMuted() && !ringsThroughMute(tag))

    /**
     * ab 3.4.7b2: Ein abgelaufener Timer klingelt wie ein Wecker auch, wenn alle Mitteilungen stumm sind (Nicht stören,
     * Schlafen) – aber nur mit Ton. Still je Modus = „Ton bei Timer-Ende“ im Modus auf Aus (Integration ab 3.2.8b1);
     * ohne Ton gilt das Stummschalten wie bisher. Einzeln stummgeschaltete Mitteilungen (mutedTags) bleiben still.
     */
    private fun ringsThroughMute(tag: String): Boolean =
        items.any { it.optString("tag") == tag && data(it).let { d -> truthy(d.opt("voice_timer")) && wantsSound(d) } }

    /** Stumm für alle setzen (ms, -1, 0 = aus); vom HA-Schalter (report=false) oder am Display (an HA melden). */
    fun setMute(until: Long, report: Boolean = true, refreshNow: Boolean = true) {
        val v = if (until != -1L && until <= System.currentTimeMillis()) 0L else until
        host?.prefs?.edit()?.let { if (v == 0L) it.remove("notif_mute_until") else it.putLong("notif_mute_until", v); it.apply() }
        if (report) send(JSONObject().put("op", "mute").put("until", v))
        if (v != 0L) hideBanner()
        if (refreshNow) refresh()
    }

    /** Text für die Einstellungsseite. */
    fun muteText(): String {
        val until = mutedUntil()
        val parts = ArrayList<String>()
        if (until == -1L) parts += I18n.s(R.string.settings_all_muted)
        else if (until > System.currentTimeMillis()) parts += I18n.s(R.string.settings_muted_until, android.text.format.DateFormat.format("HH:mm", until))
        if (mutedTags.isNotEmpty()) parts += I18n.s(R.string.settings_muted_count, mutedTags.size)
        return parts.joinToString(", ").ifEmpty { I18n.s(R.string.settings_off) }
    }

    fun unmuteAll() { mutedTags.clear(); AppLog.add("Mitteilungen: Stumm aufgehoben"); setMute(0L) }

    private fun muteFor(ms: Long) {
        AppLog.add("Mitteilungen stumm für ${ms / 60000} min"); setMute(System.currentTimeMillis() + ms)
    }

    /** Bis morgen früh (7 Uhr). */
    private fun untilMorning(): Long {
        val c = java.util.Calendar.getInstance()
        c.add(java.util.Calendar.DAY_OF_YEAR, if (c.get(java.util.Calendar.HOUR_OF_DAY) < 7) 0 else 1)
        c.set(java.util.Calendar.HOUR_OF_DAY, 7); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0)
        return c.timeInMillis - System.currentTimeMillis()
    }

    /** Auswahl „Stumm“: diese Mitteilung, alle laufenden (bei mehreren), alle für eine Zeit; Aufheben, wenn stumm. */
    private fun muteMenu(n: JSONObject) {
        val a = host ?: return
        val tag = n.optString("tag")
        val dlg = HaDialog(a, I18n.s(R.string.settings_muted), n.optString("title").ifEmpty { n.optString("message") }.take(60))
        dlg.content.setPadding(a.space(6), a.space(4), a.space(6), a.space(2))
        fun entry(icon: String, text: String, f: () -> Unit) {
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = a.dpi(48)
                background = HaUi.pressable(a, C.TEXT, 0f); isClickable = true
                setOnClickListener { f(); dlg.dismiss() }
            }
            r.addView(IconView(a, 24, false).apply { set(icon, StateColor.ICON, false) }, LinearLayout.LayoutParams(a.dpi(24), a.dpi(24)))
            r.addView(TextView(a).apply { this.text = text; haFont("m", 14f); setTextColor(C.TEXT) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = a.dpi(16) })
            dlg.content.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        if (tag in mutedTags) entry("mdi:bell-ring-outline", I18n.s(R.string.ntf_unmute_this)) { mutedTags.remove(tag); refresh() }
        else entry("mdi:bell-off-outline", I18n.s(R.string.ntf_mute_this)) { mutedTags.add(tag); if (bannerTag == tag) hideBanner(); refresh() }
        if (items.size > 1) entry("mdi:bell-off", I18n.s(R.string.ntf_mute_all_running, items.size)) {
            mutedTags.addAll(items.map { it.optString("tag") }); hideBanner(); refresh()
        }
        dlg.content.addView(TextView(a).apply { text = I18n.s(R.string.ntf_mute_all_for); haFont("s", 12f); setTextColor(C.DIM); setPadding(0, a.dpi(12), 0, a.dpi(4)) })
        val chips = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        for ((label, ms) in listOf(I18n.s(R.string.ntf_15min) to 15 * 60_000L, I18n.s(R.string.ntf_1h) to 3_600_000L, I18n.s(R.string.ntf_4h) to 4 * 3_600_000L, I18n.s(R.string.ntf_until7) to -1L)) {
            chips.addView(dlg.button(label, false) { muteFor(if (ms < 0) untilMorning() else ms); hideBanner(); dlg.dismiss() },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = a.dpi(6) })
        }
        dlg.content.addView(chips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (allMuted() || mutedTags.isNotEmpty())
            entry("mdi:bell-ring", I18n.s(R.string.ntf_unmute_with, muteText())) { unmuteAll() }
        dlg.footerAction(I18n.s(R.string.ntf_cancel), false) { dlg.dismiss() }
        dlg.show()
    }

    // --- Rückmeldungen an die Integration ---------------------------------------------------------------------

    /** Weggewischt/geschlossen: entfernen und melden (mobile_app_notification_cleared). */
    fun dismiss(tag: String, source: String = "display") {
        // ab 3.4.6rc2: lokale Live-Aktivität (Sprach-Timer) läuft weiter, wird nur eingeklappt
        if (isLocal(tag) && items.none { it.optString("tag") == tag && it.optBoolean("local_alert") }) { collapse(tag); return }
        // ab 3.4.6rc4: auch die Ablaufmeldung eines lokalen Timers – weg und melden (Integration räumt die Spiegel ab)
        clear(tag)
        if (source == "display") { send(JSONObject().put("op", "dismiss").put("tag", tag)); return }
        // ab 3.4.7rc1: per Sprache bestätigt (Integration ab 3.2.8rc2 kennt „source“; ältere lehnen ab → ohne nochmal)
        val a = host ?: return
        val c = a.client ?: return
        if (a.deviceId.isEmpty()) return
        val msg = JSONObject().put("type", "hapanel/device/notification").put("device_id", a.deviceId).put("op", "dismiss").put("tag", tag)
        c.request(JSONObject(msg.toString()).put("source", source)) { ok, _ -> if (!ok) handler.post { c.request(msg) { _, _ -> } } }
    }

    fun dismissAll() { for (t in items.filter { !it.optBoolean("local") || it.optBoolean("local_alert") }.map { it.optString("tag") }) dismiss(t) }

    private fun action(n: JSONObject, a: JSONObject, duration: Int? = null) {
        val key = a.optString("action")
        val tag = n.optString("tag")
        if (key == "URI") { open(a.optString("uri")); if (!isSticky(n)) { hideBanner() }; return }
        // ab 3.4.6rc2: behavior duration – erst Laufzeit wählen (kleine Karte mit Schieberegler), dann wie jede Taste
        if (duration == null && a.optString("behavior") == "duration") { pickDuration(n, a); return }
        // ab 3.4.6rc4: Tasten eines lokalen Timers wirken nur in der App (läuft ohne HA)
        if (tag.startsWith("voice_timer:" + VoiceTimers.LOCAL) && VoiceTimers.localAction(tag.removePrefix("voice_timer:"), key, duration)) {
            if (bannerTag == tag) hideBanner(); return
        }
        send(JSONObject().put("op", "action").put("tag", tag).put("action", key).apply { if (duration != null) put("duration", duration) })
        // wie Companion: Taste schließt die Mitteilung, außer sticky/live (die Integration entfernt sie ebenso)
        if (!isSticky(n) && !isLive(n)) clear(tag) else if (bannerTag == tag) hideBanner()
        a.optString("uri").ifEmpty { null }?.let { open(it) }
    }

    /** Laufzeit-Karte (behavior duration): 1–120 min, Start schickt die Taste mit duration in s. */
    private fun pickDuration(n: JSONObject, act: JSONObject) {
        // ab 3.4.6rc3: laufender Timer (HAPANEL_TIMER_SET) setzt die Restzeit → „Übernehmen“ statt „Starten“
        val ok = if (act.optString("action") == VoiceTimers.ACT_SET) R.string.timer_apply else R.string.timer_start
        durationDialog(act.optString("title").trimEnd('…', ' ').ifEmpty { I18n.s(R.string.timer_duration) },
            n.optString("title").ifEmpty { n.optString("message") }.take(60), act.optInt("duration", 300), ok, accent(data(n))) { s -> action(n, act, s) }
    }

    /** Kleine Karte mit Schieberegler für eine Dauer (1–120 min); ab 3.4.6rc4 auch für „Timer starten“. */
    fun durationDialog(title: String, sub: String, startSec: Int, okRes: Int, color: Int = C.PRIMARY, onOk: (Int) -> Unit) {
        val a = host ?: return
        val steps = DURATION_STEPS
        val start = (startSec / 60).coerceIn(steps.first(), steps.last())
        var idx = steps.indexOfFirst { it >= start }.coerceAtLeast(0)
        val dlg = HaDialog(a, title, sub)
        dlg.content.setPadding(a.space(6), a.space(4), a.space(6), a.space(4))
        val value = TextView(a).apply { haFont("l", 32f, "medium", 500); setTextColor(C.TEXT); gravity = Gravity.CENTER }
        fun show() { value.text = durationLabel(steps[idx] * 60) }
        show()
        dlg.content.addView(value, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val sl = HaSlider(a) { f -> idx = (f * (steps.size - 1)).roundToInt(); show() }.apply {
            this.color = color; showHandle = true
            onDrag = { f -> idx = (f * (steps.size - 1)).roundToInt(); show() }
            set(idx / (steps.size - 1f))
        }
        dlg.content.addView(sl, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dpi(48)).apply { topMargin = a.dpi(12) })
        dlg.footerAction(I18n.s(R.string.ntf_cancel), false) { dlg.dismiss() }
        dlg.footerAction(I18n.s(okRes), true) { dlg.dismiss(); onOk(steps[idx] * 60) }
        dlg.show()
    }

    private fun send(msg: JSONObject) {
        val a = host ?: return
        val c = a.client ?: return
        if (a.deviceId.isEmpty()) return
        c.request(msg.put("type", "hapanel/device/notification").put("device_id", a.deviceId)) { _, _ -> }
    }

    /**
     * Tippen (hold=false) bzw. Halten (hold=true) an einer Mitteilung ausführen (ab 1.79). Reihenfolge:
     * `tap_action`/`hold_action` als Aktion wie im Dashboard (navigate, more-info, toggle, perform-action, url …),
     * sonst als Text bzw. `clickAction`/`url` (Tippen) und `longClickAction` (Halten). Bezugs-Entität: `entity_id`.
     * false = nichts festgelegt.
     */
    private fun runAction(n: JSONObject, hold: Boolean, popup: Boolean = false): Boolean {
        val a = host ?: return false
        val d = data(n)
        val ent = entOf(d)
        val key = if (hold) "hold_action" else "tap_action"
        d.optJSONObject(key)?.let { act ->
            val kind = act.optString("action")
            if (kind == "none" || kind.isEmpty()) return false
            if (kind == "url") { open(act.optString("url_path")); return true }
            runCatching { a.panel.run(act, ent, "none") }.onFailure { AppLog.add("Mitteilung: Aktion nicht ausführbar (${it.message})") }
            return true
        }
        val s = d.optString(key).ifEmpty { if (hold) d.optString("longClickAction") else d.optString("clickAction").ifEmpty { d.optString("url") } }
        if (s.isEmpty()) {
            // ab 2.54 (HP-129): mitgegebene Karte(n) als Pop-up
            if (!hold && showCard(n)) return true
            // nur Entität angegeben: Tippen öffnet Mehr-Infos
            if (!hold && ent != null) { if (popup) entityPopup(ent) else open("entityId:$ent"); return true }
            return false
        }
        open(s); return true
    }

    /**
     * ab 2.54 (HP-129): data.card – eine Karte (wie im Dashboard) oder eine Liste davon – als Pop-up in Größe card_size
     * (normal | wide | fullscreen), Titel = Titel der Mitteilung. false = keine Karte oder nicht darstellbar.
     */
    fun showCard(n: JSONObject): Boolean {
        val a = host ?: return false
        if (!a.panelReady) return false
        val d = data(n)
        val content = cardOf(d) ?: return false
        val title = n.optString("title").ifEmpty { null }
        val tag = n.optString("tag")
        return runCatching {
            cardPopups.remove(tag)?.close?.invoke(null)
            var h: M3Sheet.Handle? = null
            h = M3CardPopup.show(a.panel, JSONObject(), title, d.optString("card_size").ifEmpty { null }, content,
                onDismiss = { if (cardPopups[tag] === h) cardPopups.remove(tag) }, style = PopupStyle.of(content))
            if (tag.isNotEmpty()) cardPopups[tag] = h
            true
        }
            .onFailure { AppLog.add("Mitteilung: Karte nicht darstellbar (${it.message})") }.getOrDefault(false)
    }

    /**
     * Karte aus data.card: Objekt, Liste (vertical-stack) oder Text – JSON oder ab 3.4.5 (#84) nur der Kartentyp
     * („tile“, „custom:mushroom-light-card“). Fehlt der Karte die Entität, kommt data.entity_id hinein; so reicht
     * `card: tile` + `entity_id`, um die Entität in diesem Kartentyp zu öffnen.
     */
    internal fun cardOf(d: JSONObject): JSONObject? {
        val c = when (val c = d.opt("card")) {
            is JSONObject -> JSONObject(c.toString())
            is org.json.JSONArray -> if (c.length() == 1 && c.opt(0) is JSONObject) JSONObject(c.getJSONObject(0).toString())
                else return JSONObject().put("type", "vertical-stack").put("cards", c)
            is String -> c.trim().let { t -> if (t.startsWith("{")) runCatching { JSONObject(t) }.getOrNull()
                else t.takeIf { it.isNotEmpty() && !it.contains(' ') }?.let { JSONObject().put("type", it) } }
            else -> null
        } ?: return null
        if (c.optString("type").isEmpty()) return null
        val ent = entOf(d)
        if (ent != null && !c.has("entity") && !c.has("entities")) c.put("entity", ent)
        return c
    }

    /** clickAction/uri: Pfad im Dashboard, entityId:<id> (ab 2.05: Ansicht mit der Entität + Mehr-Infos, sonst Pop-up) oder #pop-up. */
    private fun open(uri: String) {
        val a = host ?: return
        val u = uri.trim()
        when {
            u.isEmpty() || u == "noAction" -> {}
            u.startsWith("entityId:") -> runCatching { a.openEntity(u.removePrefix("entityId:").trim()) }.onFailure { AppLog.add("Mitteilung: Entität nicht zu öffnen (${it.message})") }
            u.startsWith("/") || u.startsWith("#") -> a.navigate(u)
            else -> AppLog.add("Mitteilung: Ziel nicht unterstützt ($u)")
        }
    }

    // --- Anzeige ----------------------------------------------------------------------------------------------

    private fun data(n: JSONObject): JSONObject = n.optJSONObject("data") ?: JSONObject()
    private fun truthy(v: Any?): Boolean = v == true || v == "true" || v == "True" || v == 1 || v == "1"
    fun isLive(n: JSONObject) = truthy(data(n).opt("live_update"))
    private fun isSticky(n: JSONObject) = truthy(data(n).opt("sticky"))
    /**
     * ab 2.28 (Bildschirmlogik neu): unwichtige Mitteilungen (low/min) wecken nie, wichtige (high/max) immer ins Dashboard,
     * alle anderen nach „Bei Mitteilung“ (Screen.notifTarget: nichts, Schoner oder Dashboard). Ersetzt notif_wake (1.93).
     */
    private fun wakeFor(d: JSONObject) {
        if (d.optString("importance") in setOf("low", "min") || d.optString("priority") in setOf("low", "min")) return
        Screen.wake(if (loud(d)) "on" else Screen.notifTarget, "Mitteilung")
    }

    fun targetLabel(s: String) = when (s) { "none" -> I18n.s(R.string.settings_nothing); "saver" -> I18n.s(R.string.settings_screensaver); else -> I18n.s(R.string.settings_dashboard) }

    /** ab 1.93 (HP-077): Anzeigedauer des Banners in s (Prefs „notif_banner_s“); data.timeout kürzt weiter. */
    fun bannerSeconds(): Int = host?.prefs?.getInt("notif_banner_s", (BANNER_MS / 1000).toInt())?.coerceIn(2, 120) ?: (BANNER_MS / 1000).toInt()
    fun setBannerSeconds(v: Int) { host?.prefs?.edit()?.putInt("notif_banner_s", v.coerceIn(2, 120))?.apply() }
    private fun loud(d: JSONObject) = d.optString("importance") in setOf("high", "max") || d.optString("priority") == "high" ||
        d.optString("channel") == "alarm_stream" || d.optString("ttl") == "0"

    /** Ton bei Mitteilungen (ab 1.87, Prefs „notif_sound“): aus, nur wichtige (importance high), immer. */
    val SOUNDS = listOf("off", "important", "all")
    fun soundLabel(s: String) = when (s) { "off" -> I18n.s(R.string.settings_off); "all" -> I18n.s(R.string.settings_always); else -> I18n.s(R.string.settings_important_only) }
    fun soundSetting(): String = host?.prefs?.getString("notif_sound", "important")?.takeIf { it in SOUNDS } ?: "important"
    fun setSound(v: String) { host?.prefs?.edit()?.putString("notif_sound", v)?.apply() }

    /** Je Mitteilung data.sound: true/"default" = Ton, false/"none" = still; sonst Einstellung. */
    private fun wantsSound(d: JSONObject): Boolean {
        val v = d.opt("sound")
        if (v == false || v == "false" || v == "none" || v == "off" || v == 0) return false
        if (truthy(v) || v == "default" || v == "on" || v == "alarm" || (v is String && (v in ToneSynth.IDS || TimerTones.isFile(v)))) return true
        return when (soundSetting()) { "all" -> true; "off" -> false; else -> loud(d) }
    }

    /**
     * Mitteilungston über die Medien-Lautstärke (ab 1.88): Der Mitteilungs-Stream ist an den Displays oft stumm
     * (z. B. .120: Lautstärke 0), die Medien-Lautstärke nicht.
     */
    fun playSound(name: String = "default", url: String = "") {
        val a = host ?: return
        // ab 3.4.6rc3: data.sound als Name – Töne des Sprachassistenten (blip, chime …) oder „alarm“ (Weckton)
        if (name in ToneSynth.IDS) { Tones.play(name, 100); AppLog.add("Mitteilung: Ton $name"); return }
        // ab 3.4.7rc1: Klingeltöne (Dateien) und eigene Tondatei
        if (TimerTones.isFile(name)) { TimerTones.play(a, name, url); return }
        runCatching {
            val alarm = name == "alarm"
            val uri = (if (alarm) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) else null)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val r = RingtoneManager.getRingtone(a, uri) ?: return
            r.audioAttributes = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            ringing?.let { old -> runCatching { old.stop() } }
            ringing = r
            r.play()
            // Wecktöne laufen lange: nach knapp 3 s stoppen, damit sound_repeat sauber im 3-s-Takt klingt
            if (alarm) handler.postDelayed({ runCatching { r.stop() }; if (ringing === r) ringing = null }, 2800)
            AppLog.add("Mitteilung: Ton" + if (alarm) " (Wecker)" else "")
        }.onFailure { AppLog.add("Mitteilung: Ton nicht abspielbar: ${it.message}") }
    }
    private var ringing: android.media.Ringtone? = null

    /** Name des Tons aus data.sound: „alarm“ oder ein Ton des Sprachassistenten, sonst „default“. */
    internal fun soundName(d: JSONObject): String =
        d.optString("sound").lowercase().takeIf { it == "alarm" || it in ToneSynth.IDS || TimerTones.isFile(it) } ?: "default"

    /** Fläche deckend: Dialogfarbe des Themes über dem Seitenhintergrund (Glas-Themes haben halbtransparente Karten). */
    fun surface(): Int {
        val top = C.DIALOG; val base = C.BG or 0xFF000000.toInt()
        val a = Color.alpha(top) / 255f
        fun mix(t: Int, b: Int) = (t * a + b * (1 - a)).toInt().coerceIn(0, 255)
        return Color.rgb(mix(Color.red(top), Color.red(base)), mix(Color.green(top), Color.green(base)), mix(Color.blue(top), Color.blue(base)))
    }

    private fun a0dp(v: View, dp: Float) = v.context.dpf(dp)

    private fun a0edge() {
        val a = host ?: return
        val n = items.lastOrNull { val g = data(it).opt("edge_glow"); g != null && g != false && g != "false" && g != "" && !muted(it.optString("tag")) && !(isLive(it) && isCollapsed(it.optString("tag"))) }
        if (n == null) { EdgeAlert.hide(); return }
        val g = data(n).optString("edge_glow")
        val c = runCatching { Color.parseColor(g) }.getOrNull() ?: accent(data(n))
        EdgeAlert.show(a, c)
    }

    /** Laufzeit „5 min“, „1 h 30 min“. */
    fun durationLabel(s: Int): String { val h = s / 3600; val m = s % 3600 / 60; return if (h > 0) (if (m > 0) "$h h $m min" else "$h h") else if (m == 0) "${s.coerceAtLeast(0)} s" else "$m min" }
    private val DURATION_STEPS = (1..10).toList() + listOf(12, 15, 20, 25, 30, 40, 45, 50, 60, 75, 90, 105, 120)

    /**
     * Dynamic Badge (ab 2.27, HP-079): Symbol und Titel der Live-Aktivität (mit Fortschritt in %), Fläche leicht in der
     * Mitteilungsfarbe leuchtend. Tippen: Details der Bezugs-Entität (entity_id) als Pop-up, ohne Entität die Aktivität
     * wieder aufklappen. data.badge_text kürzt den Text, siehe [badgeText].
     */
    private fun dynBadge(a: MainActivity, n: JSONObject, inSaver: Boolean = false, compact: Boolean = false): View {
        val d = data(n)
        val col = accent(d)
        val tag = n.optString("tag")
        val pill = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dpi(36)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = a.dpf(18f); setColor(surface()); setStroke(a.dpi(2), HaUi.alpha(col, 0.8f))
            }
            elevation = a.dpf(6f)
            if (android.os.Build.VERSION.SDK_INT >= 28) { outlineAmbientShadowColor = col; outlineSpotShadowColor = col }
        }
        pill.addView(IconView(a, 20, false).apply { set(icon(d), col, false); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(a.dpi(20), a.dpi(20)))
        val label = TextView(a).apply { haFont("m", 12f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        pill.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = a.dpi(8) })
        // ab 3.4.7b8: Sekunden-Countdown (Timer) mit Ziffern gleicher Breite und fester Feldbreite je Stellenzahl –
        // das sekündliche setText zeichnet dann nur das Feld neu statt die Badge-Reihe neu zu layouten
        val secs = truthy(d.opt("badge_seconds"))
        if (secs) label.fontFeatureSettings = "tnum"
        fun bindText() {
            val t = if (compact) "" else badgeText(n)
            if (label.tag == t) return
            label.tag = t
            if (secs && t.isNotEmpty()) {
                val w = kotlin.math.ceil(label.paint.measureText(t.replace(Regex("[0-9]"), "0"))).toInt() + 1
                if (label.layoutParams.width != w) label.layoutParams = label.layoutParams.apply { width = w }
            }
            label.text = t
            label.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
            pill.setPadding(a.dpi(10), 0, a.dpi(if (t.isEmpty()) 10 else 12), 0)
        }
        bindText()
        pill.contentDescription = n.optString("title").ifEmpty { n.optString("message") }
        // Restzeit nachführen, solange das Badge zu sehen ist: Minuten alle 10 s, Sekunden-Countdown auf die volle Sekunde
        if (d.optString("badge_text") == "auto" && truthy(d.opt("chronometer")) && n.has("when_ms")) {
            val step = object : Runnable { override fun run() {
                bindText()
                val left = n.optLong("when_ms") - System.currentTimeMillis()
                if (!secs) pill.postDelayed(this, 10_000) else if (left > 0) pill.postDelayed(this, (left % 1000).let { if (it < 20) it + 1000 else it } + 5)
            } }
            pill.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { pill.removeCallbacks(step); pill.post(step) }
                override fun onViewDetachedFromWindow(v: View) { pill.removeCallbacks(step) }
            })
        }
        // sanftes Leuchten (Rahmen pulsiert), solange die Aktivität läuft
        android.animation.ValueAnimator.ofFloat(0.35f, 1f).apply {
            duration = 1600; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { v -> (pill.background as? android.graphics.drawable.GradientDrawable)?.setStroke(a.dpi(2), HaUi.alpha(col, v.animatedValue as Float)) }
            pill.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { start() }
                override fun onViewDetachedFromWindow(v: View) { cancel() }
            })
        }
        val ent = d.optString("entity_id").ifEmpty { d.optString("entity") }.ifEmpty { null }
        // im Schoner nimmt Screen.onTouch die Berührung (saverTargetAt), hier keine eigenen Rückrufe
        if (inSaver) return pill
        pill.isClickable = true
        fun open() { if (asBadge(tag)) expanded.add(tag) else collapsed.remove(tag); refresh() }
        val entFirst = badgeTap() == "entity"
        val detail = hasDetail(n, ent)
        pill.setOnClickListener { if (detail && entFirst) detailPopup(n, ent) else if (!timerTap(d)) open() }
        pill.setOnLongClickListener { if (detail && !entFirst) detailPopup(n, ent) else open(); true }
        return pill
    }

    /**
     * Text eines Live-Badges. Ohne data.badge_text: Titel und Fortschritt in %. badge_text: "auto" = nur der Wert
     * (Restzeit des Countdowns, sonst Fortschritt in %, sonst nichts), leer = nur das Symbol, sonst dieser Text.
     * data.badge_seconds (ab 3.4.7b8, Timer): Restzeit des Countdowns als m:ss bzw. h:mm:ss statt „42 min“.
     */
    internal fun badgeText(n: JSONObject, now: Long = System.currentTimeMillis()): String {
        val d = data(n)
        val max = d.optInt("progress_max", 0)
        val prog = d.optInt("progress", Int.MIN_VALUE)
        val pct = if (max > 0 && prog >= 0) "${prog.coerceIn(0, max) * 100 / max} %" else ""
        if (!d.has("badge_text") || d.isNull("badge_text")) {
            val title = n.optString("title").ifEmpty { d.optString("subject").ifEmpty { n.optString("message") } }
            return title.take(40) + if (pct.isEmpty()) "" else " · $pct"
        }
        val own = d.optString("badge_text")
        if (own != "auto") return own.take(40)
        val left = if (truthy(d.opt("chronometer")) && n.has("when_ms")) n.optLong("when_ms") - now else 0L
        if (left > 0 && truthy(d.opt("badge_seconds"))) return clockLeft(left)
        return if (left > 0) remaining(left) else if (prog > 0) pct else ""
    }

    /** ab 3.4.7b8: Restzeit mit Sekunden wie bei angehaltenen Timern, auf volle Sekunden aufgerundet: „4:05“, „1:02:03“. */
    internal fun clockLeft(ms: Long): String {
        val s = (ms + 999) / 1000; val h = s / 3600; val m = s % 3600 / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** Restzeit kurz, auf volle Minuten aufgerundet: „42 min“, ab einer Stunde „1:05 h“. */
    internal fun remaining(ms: Long): String {
        val m = (ms + 59_999) / 60_000
        return if (m >= 60) "%d:%02d h".format(m / 60, m % 60) else "$m min"
    }

    private fun accent(d: JSONObject): Int =
        d.optString("color").ifEmpty { null }?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: C.PRIMARY

    private fun icon(d: JSONObject): String =
        (d.optString("notification_icon").ifEmpty { null } ?: d.optString("icon").takeIf { it.startsWith("mdi:") })
            ?: "mdi:bell-outline"

    private val hideLater = Runnable { hideBanner() }

    private fun hideBanner() {
        handler.removeCallbacks(hideLater)
        bannerTag = null
        listTags = emptyList()
        glow?.touchable = true
        val b = bannerBox ?: return
        val v = b.getChildAt(0) ?: return
        v.animate().cancel()
        v.animate().translationY(swipeDir() * (v.height + a0dp(v, 64f))).alpha(0f).setDuration(180).withEndAction { b.removeView(v) }.start()
    }

    // --- Stapel (ab 2.08): mehrere Mitteilungen wie iOS gestapelt, erstes Tippen klappt sie untereinander auf ---------

    /** bannerTag, solange der Stapel aufgeklappt ist. */
    private const val LIST = "\u0000list"
    private var listTags: List<String> = emptyList()
    private const val PEEK_DP = 8

    /** Mitteilungen für Stapel/Liste: offen, nicht live, nicht stumm; neueste zuerst. */
    private fun stackItems(): List<JSONObject> = items.filter { !isLive(it) && !muted(it.optString("tag")) }.asReversed()

    private fun bannerWidth(a: MainActivity) = minOf(a.resources.displayMetrics.widthPixels - a.dpi(24), a.dpi(560))

    /** Neueste vorn, dahinter bis zu zwei Kartenränder; Tippen klappt auf. */
    private fun stackView(a: MainActivity, n: JSONObject, more: Int): View {
        val peek = a.dpi(PEEK_DP)
        val layers = minOf(2, more)
        val down = swipeDir() < 0   // Mitteilungen oben: Ränder schauen unten heraus
        val box = StackBox(a, peek, layers, down)
        for (i in layers downTo 1) box.addView(View(a).apply {
            background = cardBg(a, surface())  // ohne elevation: sonst läge der Rand über der vordersten Karte (Z vor Reihenfolge)
            scaleX = 1f - 0.05f * i; alpha = 1f - 0.25f * i
        })
        box.addView(bannerView(a, n, tap = { expandStack() }))
        return box
    }

    /**
     * Stapel: letztes Kind = vorderste Karte (Höhe nach Inhalt), davor die Ränder in derselben Höhe, je peek versetzt.
     * 2.08 nahm MATCH_PARENT – die Ränder reichten bis zum unteren Bildrand.
     */
    private class StackBox(ctx: android.content.Context, val peek: Int, val layers: Int, val down: Boolean) : FrameLayout(ctx) {
        init { clipChildren = false; clipToPadding = false }
        override fun onMeasure(ws: Int, hs: Int) {
            val w = View.MeasureSpec.getSize(ws)
            val front = getChildAt(childCount - 1) ?: return super.onMeasure(ws, hs)
            front.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val fh = front.measuredHeight
            for (i in 0 until childCount - 1) getChildAt(i).measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(fh, View.MeasureSpec.EXACTLY))
            setMeasuredDimension(w, fh + peek * layers)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                // Kind i (0 = hinterster Rand) liegt layers - i Stufen hinter der vordersten Karte
                val depth = if (i == childCount - 1) 0 else layers - i
                val top = if (down) peek * depth else peek * (layers - depth)
                c.layout(0, top, w, top + c.measuredHeight)
            }
        }
    }

    /** Stapel aufklappen (auch vom Leuchtbalken): alle offenen Mitteilungen untereinander. */
    private fun expandStack() { if (stackItems().size > 1) showList() else stackItems().firstOrNull()?.let { showBanner(it) } }

    private fun showList() {
        val a = host ?: return
        val b = bannerBox ?: return
        val list = stackItems()
        if (list.isEmpty()) { hideBanner(); return }
        handler.removeCallbacks(hideLater)
        val reuse = bannerTag != null
        b.removeAllViews()
        bannerTag = LIST
        listTags = list.map { it.optString("tag") }
        glow?.touchable = false
        val dm = a.resources.displayMetrics
        val inner = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false; setPadding(0, 0, 0, a.dpi(8)) }
        // Kopf wie iOS: Anzahl, Weniger anzeigen, Alle löschen
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(a.dpi(8), 0, 0, 0) }
        head.addView(TextView(a).apply { text = "${list.size} Mitteilungen"; haFont("l", 16f, "medium", 500); setTextColor(C.TEXT); setShadowLayer(a.dpf(4f), 0f, 0f, 0x99000000.toInt()) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun pill(label: String, f: () -> Unit) = head.addView(TextView(a).apply {
            text = label; haFont("m", 14f, "medium", 500); setTextColor(C.TEXT); gravity = Gravity.CENTER
            minHeight = a.dpi(32); setPadding(a.dpi(14), 0, a.dpi(14), 0)
            background = cardBg(a, surface(), false, 16f); isClickable = true; setOnClickListener { f() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = a.dpi(8) })
        pill(I18n.s(R.string.ntf_less)) { hideBanner() }
        pill(I18n.s(R.string.ntf_clear_all)) { dismissAll() }
        inner.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dpi(4) })
        for (n in list) inner.addView(bannerView(a, n, inList = true), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dpi(8) })
        val maxH = (dm.heightPixels * 0.8f).toInt()
        val sv = object : android.widget.ScrollView(a) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
        }.apply { isVerticalScrollBarEnabled = false; clipToPadding = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(inner) }
        b.addView(sv, FrameLayout.LayoutParams(bannerWidth(a), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL).apply { topMargin = a.dpi(12) })
        if (!reuse) { sv.translationY = swipeDir() * a.dpf(80f); sv.alpha = 0f; sv.animate().translationY(0f).alpha(1f).setDuration(200).start() }
        // aufgeklappt länger stehen lassen
        handler.postDelayed(hideLater, maxOf(30_000L, bannerSeconds() * 3000L))
    }

    private fun showBanner(n: JSONObject) {
        val a = host ?: return
        val b = bannerBox ?: return
        // aufgeklappter Stapel bleibt offen, neue Mitteilung kommt oben dazu
        if (bannerTag == LIST) { showList(); return }
        handler.removeCallbacks(hideLater)
        val reuse = bannerTag != null
        b.removeAllViews()
        bannerTag = n.optString("tag")
        glow?.touchable = false
        val more = if (isLive(n)) 0 else stackItems().count { it.optString("tag") != n.optString("tag") }
        val v = if (more > 0) stackView(a, n, more) else bannerView(a, n)
        val w = bannerWidth(a)
        b.addView(v, FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL).apply { topMargin = a.dpi(12) })
        if (!reuse) { v.translationY = swipeDir() * a.dpf(80f); v.alpha = 0f; v.animate().translationY(0f).alpha(1f).setDuration(200).start() }
        val d = data(n)
        if (!isSticky(n)) {
            val t = d.optDouble("timeout", 0.0)
            val banner = bannerSeconds() * 1000L
            val ms = if (t > 0) minOf(banner, (t * 1000).toLong()) else banner
            handler.postDelayed(hideLater, if (d.optJSONArray("actions") != null) ms * 2 else ms)
        }
    }

    /** tap: ab 2.08 eigenes Tippen (Stapel aufklappen) statt der Aktion der Mitteilung. */
    private fun bannerView(a: MainActivity, n: JSONObject, tap: (() -> Unit)? = null, inList: Boolean = false): View {
        val d = data(n)
        val col = accent(d)
        val live = isLive(n)
        val tag = n.optString("tag")
        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(a, surface())
            elevation = a.dpf(8f)
            setPadding(a.dpi(16), a.dpi(12), a.dpi(8), a.dpi(12))
        }
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(IconView(a, 40, true).apply { set(icon(d), col) }, LinearLayout.LayoutParams(a.dpi(40), a.dpi(40)))
        val texts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        n.optString("title").ifEmpty { null }?.let { t ->
            texts.addView(TextView(a).apply { text = t; haFont("l", 16f, "medium", 500); setTextColor(C.TEXT); maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        }
        val body = d.optString("subject").ifEmpty { null } ?: n.optString("message")
        texts.addView(TextView(a).apply { text = body; haFont("m", 14f); setTextColor(if (n.optString("title").isEmpty()) C.TEXT else C.DIM); maxLines = 6; ellipsize = TextUtils.TruncateAt.END })
        head.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = a.dpi(12) })
        card.addView(head)
        val img = d.optString("image").ifEmpty { null } ?: d.optString("icon_url").takeIf { it.isNotEmpty() && !it.startsWith("mdi:") }
        if (img != null) {
            val iv = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = cardBg(a, C.TILE, false) }
            card.addView(iv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dpi(180)).apply { topMargin = a.dpi(12); marginEnd = a.dpi(8) })
            Images.load(img, iv, a.dpi(560), useCache = false)
        }
        if (live) card.addView(liveExtras(a, n, col), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dpi(8); marginEnd = a.dpi(8) })
        // ab 1.84: Tasten wie iOS erst beim Halten
        var actRow: View? = null
        d.optJSONArray("actions")?.takeIf { it.length() > 0 }?.let { acts ->
            // ab 3.4.6rc2: data.actions_visible = Tasten gleich zeigen (z. B. Timer-Ende), sonst erst beim Halten
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
                // ab 3.4.6rc3: im Schoner aufgeklappt gleich sichtbar (dort ist Halten unpraktisch)
                visibility = if (truthy(d.opt("actions_visible")) || tag in openActs || (Screen.saverShown && peekTag == tag)) View.VISIBLE else View.GONE }
            actRow = row
            // ab 3.4.7b7: eigene Timer tragen 4 Tasten (+5, Restzeit, Pause/Fortsetzen, Stopp), sonst wie Companion max. 3
            val count = minOf(if (d.has("voice_timer_id")) 4 else 3, acts.length())
            // vier Tasten teilen sich die Breite (kleine Displays wie X2), sonst wie bisher rechtsbündig
            val shared = count > 3
            for (i in 0 until count) {
                val act = acts.optJSONObject(i) ?: continue
                row.addView(TextView(a).apply {
                    text = act.optString("title").ifEmpty { act.optString("action") }
                    haFont("m", 14f, "medium", 500); setTextColor(col); gravity = Gravity.CENTER
                    minHeight = a.dpi(36); minWidth = if (shared) 0 else a.dpi(64)
                    setPadding(a.dpi(if (shared) 4 else 12), 0, a.dpi(if (shared) 4 else 12), 0)
                    if (shared) { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                    background = HaUi.pressable(a, col, 0f); isClickable = true
                    setOnClickListener { action(n, act) }
                }, LinearLayout.LayoutParams(if (shared) 0 else ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, if (shared) 1f else 0f).apply { marginStart = a.dpi(4) })
            }
            card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dpi(8) })
        }
        // Tippen/Halten (ab 1.79): tap_action/hold_action wie im Dashboard, sonst clickAction/longClickAction.
        // ab 1.84 (iOS): Halten zeigt die Tasten; Löschen/Stumm durch halbes Wischen nach links (kein X, kein Stumm-Menü beim Halten)
        val outer = SwipeCard(a)
        val mute = mutePanel(a, n, col)
        card.addView(mute, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dpi(8); marginEnd = a.dpi(8) })
        val under = revealButtons(a, n) {
            outer.swipe?.close()
            mute.visibility = if (mute.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            handler.removeCallbacks(hideLater)
        }
        outer.addView(under, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        outer.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.setOnLongClickListener {
            if (!runAction(n, true)) actRow?.let { r -> toggleActs(r, tag); if (!live) handler.removeCallbacks(hideLater) }
            true
        }
        if (live) {
            // Live-Aktivität (ab 1.83) in voller Größe in der Live-Leiste; Tippen ohne Aktion: nichts
            // ab 2.54 (HP-130): ohne eigene Aktion zeigt Tippen die Entität als Pop-up
            card.setOnClickListener {
                // ab 3.0b7: im Schoner wie bisher (2.54b5) – „Schoner schließen“ beendet ihn beim Tippen
                if (Screen.saverShown && peekTag == tag && saverTap() != "keep") Screen.hideSaver("Berührung")
                // ab 3.4.6rc3: ohne Aktion und Entität blendet Tippen die Tasten ein/aus (z. B. laufender Timer)
                // ab 3.4.6rc3: Ablaufmeldung eines Sprach-Timers (ohne Tasten) – Antippen = bestätigen, verschwindet überall
                // ab 3.4.7b5: Timer mit Timer-Liste – „Tippen auf den Timer“ (Karte/Seite/Mehr-Infos), Standard Tasten
                if (!runAction(n, false, popup = true)) entOf(d)?.let { entityPopup(it) }
                    ?: d.optString("timer_entity").takeIf { timerTap(d) }
                    ?: actRow?.let { r -> toggleActs(r, tag) }
                    ?: run { if (truthy(d.opt("voice_timer")) && (!n.optBoolean("local") || n.optBoolean("local_alert"))) dismiss(tag) }
            }
            // nach oben, rechts und ab 2.27b5 auch ganz links: einklappen, läuft als Dynamic Badge weiter;
            // löschen nur über halbes Wischen nach links und „Löschen“
            outer.swipe = SwipeAway(card, under, a.dpf(REVEAL_DP), { swipeDir() }, { collapse(tag) }, { collapse(tag) }, { collapse(tag) })
        } else {
            card.setOnClickListener { if (tap != null) tap() else if (runAction(n, false)) hideBanner() else if (!isSticky(n)) hideBanner() }
            // ab 1.85: nach oben/unten bzw. rechts nur ausblenden (Balken/Randwischen zeigt sie wieder), ganz links löscht
            outer.swipe = if (inList) SwipeAway(card, under, a.dpf(REVEAL_DP), { swipeDir() }, {}, { dismiss(tag) }, { dismiss(tag) }).apply { vertical = false }
                else SwipeAway(card, under, a.dpf(REVEAL_DP), { swipeDir() }, { hideBanner() }, { hideBanner() }, { dismiss(tag) })
        }
        return outer
    }

    /** Stumm-Auswahl direkt in der Mitteilung (ab 1.87, statt Dialog): Diese/Alle laufenden/Zeit/Aufheben. */
    private fun mutePanel(a: MainActivity, n: JSONObject, col: Int): View {
        val tag = n.optString("tag")
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        fun row() = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }.also {
            box.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dpi(6) })
        }
        fun chip(r: LinearLayout, label: String, f: () -> Unit) {
            r.addView(TextView(a).apply {
                text = label; haFont("m", 13f, "medium", 500); setTextColor(col); gravity = Gravity.CENTER; maxLines = 1
                minHeight = a.dpi(36); setPadding(a.dpi(8), 0, a.dpi(8), 0)
                background = cardBg(a, over(surface(), col, 0.12f), false, 18f); isClickable = true
                setOnClickListener { f() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = a.dpi(6) })
        }
        box.addView(TextView(a).apply { text = I18n.s(R.string.settings_muted); haFont("s", 12f); setTextColor(C.DIM) })
        val r1 = row()
        if (tag in mutedTags) chip(r1, I18n.s(R.string.ntf_unmute_short)) { mutedTags.remove(tag); refresh() }
        else chip(r1, I18n.s(R.string.ntf_this)) { mutedTags.add(tag); if (bannerTag == tag) hideBanner(); refresh() }
        if (items.size > 1) chip(r1, I18n.s(R.string.ntf_all_running, items.size)) { mutedTags.addAll(items.map { it.optString("tag") }); hideBanner(); refresh() }
        if (allMuted() || mutedTags.isNotEmpty()) chip(r1, I18n.s(R.string.ntf_lift)) { unmuteAll() }
        val r2 = row()
        for ((label, ms) in listOf(I18n.s(R.string.ntf_15min) to 15 * 60_000L, I18n.s(R.string.ntf_1h) to 3_600_000L, I18n.s(R.string.ntf_4h) to 4 * 3_600_000L, I18n.s(R.string.ntf_until7) to -1L))
            chip(r2, label) { muteFor(if (ms < 0) untilMorning() else ms); hideBanner() }
        return box
    }

    private const val REVEAL_DP = 176f

    /** Hinter der Karte (ab 1.84): „Stumm“ (Auswahl) und „Löschen“, sichtbar beim halben Wischen nach links. */
    private fun revealButtons(a: MainActivity, n: JSONObject, onMute: () -> Unit): View {
        val box = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL; visibility = View.INVISIBLE }
        fun btn(icon: String, label: String, fill: Int, f: () -> Unit) {
            val b = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = cardBg(a, fill, false, 20f); isClickable = true
                setOnClickListener { f() }
            }
            b.addView(IconView(a, 24, false).apply { set(icon, Color.WHITE, false) }, LinearLayout.LayoutParams(a.dpi(24), a.dpi(24)))
            b.addView(TextView(a).apply { text = label; haFont("s", 12f, "medium", 500); setTextColor(Color.WHITE); gravity = Gravity.CENTER })
            box.addView(b, LinearLayout.LayoutParams(a.dpi(80), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = a.dpi(8); topMargin = a.dpi(4); bottomMargin = a.dpi(4) })
        }
        val tag = n.optString("tag")
        btn(if (tag in mutedTags) "mdi:bell-ring-outline" else "mdi:bell-off-outline", I18n.s(R.string.settings_muted), 0xFF6E6E73.toInt()) { onMute() }
        btn("mdi:trash-can-outline", I18n.s(R.string.settings_delete), 0xFFE5484D.toInt()) { dismiss(tag) }
        return box
    }

    /** Fortschritt und Uhr einer Live-Aktivität. */
    private fun liveExtras(a: MainActivity, n: JSONObject, col: Int): View {
        val d = data(n)
        val box = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val max = d.optInt("progress_max", 0)
        val prog = d.optInt("progress", if (d.has("progress")) 0 else Int.MIN_VALUE)
        if (prog != Int.MIN_VALUE && (max > 0 || prog == -1)) {
            val pb = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = prog == -1 || truthy(d.opt("progress_indeterminate"))
                if (!isIndeterminate) { this.max = max; progress = prog.coerceIn(0, max) }
                progressTintList = ColorStateList.valueOf(col); indeterminateTintList = ColorStateList.valueOf(col)
                progressBackgroundTintList = ColorStateList.valueOf(C.DISABLED)
            }
            box.addView(pb, LinearLayout.LayoutParams(0, a.dpi(8), 1f))
            if (!pb.isIndeterminate) box.addView(TextView(a).apply { text = "${prog * 100 / maxOf(1, max)} %"; haFont("s", 12f); setTextColor(C.DIM) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = a.dpi(8) })
        }
        if (truthy(d.opt("chronometer")) && n.has("when_ms")) {
            val tv = TextView(a).apply { haFont("m", 14f, "medium", 500); setTextColor(C.TEXT); tag = n.optLong("when_ms") }
            tv.text = clock(n.optLong("when_ms"))
            box.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = a.dpi(8) })
            clocks.add(tv); startTick()
        }
        return box
    }

    /** Laufende Uhren (Countdown bis `when`, danach Zeit seitdem). */
    private val clocks = ArrayList<TextView>()
    private val tick = object : Runnable {
        override fun run() {
            clocks.removeAll { !it.isAttachedToWindow && it.parent == null }
            for (c in clocks) (c.tag as? Long)?.let { c.text = clock(it) }
            if (clocks.isNotEmpty()) handler.postDelayed(this, 1000)
        }
    }
    private fun startTick() { handler.removeCallbacks(tick); handler.postDelayed(tick, 1000) }

    internal fun clock(whenMs: Long, now: Long = System.currentTimeMillis()): String {
        val s = abs(whenMs - now) / 1000
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** Live-Leiste neu aufbauen und Einstellungsseite benachrichtigen. */
    private fun refresh() {
        val a = host
        val box = liveBox
        // abgelaufene (timeout) entfernen; die Integration meldet sie ebenfalls
        val now = System.currentTimeMillis()
        items.removeAll { it.has("expires") && it.optLong("expires") <= now }
        mutedTags.retainAll(items.map { it.optString("tag") }.toSet())
        // ab 3.4.6rc2: data.edge_glow (Farbe oder true) = Bildschirmrand pulsiert, solange die Mitteilung da ist
        a0edge()
        // ab 3.3.2b2 (Int#47): Karten-Pop-up einer Mitteilung schließt mit ihr (timeout abgelaufen, clear_notification, in HA entfernt)
        cardPopups.keys.filter { t -> items.none { it.optString("tag") == t } }.forEach { t ->
            cardPopups.remove(t)?.close?.invoke(null); AppLog.add("Mitteilung: Karten-Pop-up geschlossen (Mitteilung weg): $t") }
        if (a != null && box != null) {
            clocks.clear()
            box.removeAllViews()
            val running = items.filter { isLive(it) }
            collapsed.retainAll(running.map { it.optString("tag") }.toSet())
            expanded.retainAll(running.map { it.optString("tag") }.toSet())
            // ab 2.47: niemand da → verborgen; im Schoner mit Live-Badges nur die angetippte (peek)
            val inSaver = saverLiveOn()
            val live = if (!liveVisible()) emptyList() else if (inSaver) running.filter { it.optString("tag") == peekTag }
                else running.filter { !isCollapsed(it.optString("tag")) }.takeLast(5)
            // ab 1.83: Balken, solange Mitteilungen offen sind (live oder normal); stummgeschaltete leuchten nicht (1.82)
            // ab 2.27 (HP-079): eingeklappte Live-Aktivitäten stehen als Dynamic Badge da, der Balken nur für neue Mitteilungen
            val glowing = items.filter { !muted(it.optString("tag")) && !(isLive(it) && (!liveVisible() || inSaver || (dynEnabled() && isCollapsed(it.optString("tag"))))) }
            glow?.let { g ->
                if (glowing.isEmpty()) { g.stop(); g.visibility = View.GONE }
                else {
                    g.visibility = View.VISIBLE; g.show(glowing.map { accent(data(it)) }.distinct().takeLast(3), glowStyle())
                    // nur antippbar, wenn darunter nichts liegt (sonst fängt er das Wischen am Banner ab)
                    g.touchable = bannerTag == null
                }
            }
            val header = if (a.prefs.getBoolean("header", true)) a.dpf(HeaderBar.heightDp()).toInt() else 0
            (box.layoutParams as? LinearLayout.LayoutParams)?.let { it.topMargin = if (bannerTag == null && position() == "top") header else 0; box.layoutParams = it }
            for (n in live) box.addView(bannerView(a, n), LinearLayout.LayoutParams(minOf(a.resources.displayMetrics.widthPixels - a.dpi(24), a.dpi(560)),
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dpi(8) })
            // ab 2.27b7: Dynamic Badges stehen in der Badge-Leiste der Ansicht (fillHeaders), nicht mehr darüber
            dynBox?.visibility = View.GONE
        }
        fillHeaders()
        fillSaver()
        handler.removeCallbacks(expire)
        (items.mapNotNull { if (it.has("expires")) it.optLong("expires") else null } + listOf(mutedUntil()).filter { it > now })
            .minOrNull()?.let { handler.postDelayed(expire, maxOf(500L, it - now)) }
        // ab 2.08: aufgeklappter Stapel folgt der Liste (nur bei geänderten Mitteilungen neu aufbauen)
        if (bannerTag == LIST) {
            val now2 = stackItems()
            if (now2.isEmpty()) hideBanner() else if (now2.map { it.optString("tag") } != listTags) showList()
        }
        onChange?.invoke()
        SettingsUi.update()
    }
    private val expire = Runnable { val t = bannerTag; refresh(); if (t != null && t != LIST && items.none { it.optString("tag") == t }) hideBanner() }

    /**
     * Leuchtbalken am oberen Displayrand für eingeklappte Live-Aktivitäten: Farbe der Mitteilung (`color`), sonst
     * primary-color; mehrere Farben als Verlauf. Stile: pulse (pulsiert), glow (leuchtet), line (schmale Linie), off.
     */
    private class GlowBar(ctx: android.content.Context, val onOpen: () -> Unit) : View(ctx) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private var colors = intArrayOf(C.PRIMARY)
        private var style = "pulse"
        private var level = 1f
        private var y0 = 0f; private var fired = false
        /** Balken am unteren Rand (Wegschieben nach unten): gespiegelt, Öffnen durch Wischen nach oben. */
        var atBottom = false
        /** ab 1.83: nur antippbar, wenn kein Banner/keine Live-Aktivität darunter liegt. */
        var touchable = true

        fun show(cols: List<Int>, st: String) {
            colors = (if (cols.isEmpty()) listOf(C.PRIMARY) else cols).toIntArray()
            if (st != style) { style = st; level = 1f }
            invalidate()
        }

        fun stop() { level = 1f; removeCallbacks(pulseTick) }

        override fun onDetachedFromWindow() { removeCallbacks(pulseTick); super.onDetachedFromWindow() }

        // ab 3.4.1b2: Pulsieren aus der Zeit (0,25 ↔ 1 in 1,4 s, weich) mit 10 Bildern/s auf dem Raster von IdleAnim, unter
        // dem Schoner jede Sekunde. Vorher ein ValueAnimator in jedem Bild (60/s): solange eine Mitteilung offen war,
        // zeichnete das Display im Leerlauf dauernd neu (XL ~40 Bilder/s, ~110 % CPU).
        private val pulseTick = Runnable { invalidate() }

        private fun pulse() {
            val t = (android.os.SystemClock.uptimeMillis() % 2800L) / 1400f
            val k = if (t <= 1f) t else 2f - t
            level = 0.25f + 0.75f * (0.5f - 0.5f * kotlin.math.cos(Math.PI.toFloat() * k))
            removeCallbacks(pulseTick)
            if (isShown) postDelayed(pulseTick, if (IdleAnim.covered(this)) 1000L else IdleAnim.delayToGrid(100.0))
        }

        private fun withAlpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

        override fun onDraw(c: android.graphics.Canvas) {
            if (style == "off") return
            if (style == "pulse") pulse() else level = 1f
            if (atBottom) { c.save(); c.scale(1f, -1f, width / 2f, height / 2f); draw0(c); c.restore() } else draw0(c)
        }

        private fun draw0(c: android.graphics.Canvas) {
            val w = width.toFloat()
            val line = context.dpf(3f)
            val horiz = if (colors.size > 1) android.graphics.LinearGradient(0f, 0f, w, 0f, colors, null, android.graphics.Shader.TileMode.CLAMP) else null
            // Linie am Rand
            paint.shader = horiz; paint.color = colors[0]; paint.alpha = (255 * level).toInt()
            c.drawRect(0f, 0f, w, line, paint)
            if (style == "line") return
            // Schein nach unten auslaufend
            val h = height.toFloat()
            paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, withAlpha(colors[0], 0.55f * level), withAlpha(colors[0], 0f), android.graphics.Shader.TileMode.CLAMP)
            paint.alpha = 255
            c.drawRect(0f, 0f, w, h, paint)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!touchable) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y0 = e.rawY; fired = false }
                MotionEvent.ACTION_MOVE -> if (!fired && (e.rawY - y0) * (if (atBottom) -1 else 1) > context.dpf(16f)) { fired = true; onOpen() }
                MotionEvent.ACTION_UP -> if (!fired) onOpen()
            }
            return true
        }
    }

    /**
     * Karte, die das Wischen vor ihren Kindern auswertet (ab 1.83): Wischen auf Tasten, Bild oder X wirkt ebenso; sobald
     * ein Wischen erkannt ist, bekommen die Kinder ein CANCEL. Tippen/Halten bleiben unverändert.
     */
    private class SwipeCard(ctx: android.content.Context) : FrameLayout(ctx) {
        var swipe: SwipeAway? = null
        private var stolen = false
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            val s = swipe ?: return super.dispatchTouchEvent(e)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) stolen = false
            val handled = s.onTouch(this, e)
            if (stolen) return true
            if (handled) {
                stolen = true
                val c = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(c); c.recycle()
                return true
            }
            return super.dispatchTouchEvent(e)
        }
    }

    /**
     * Wischen an Banner und Live-Leiste (ab 1.80 robuster, ab 1.84 wie iOS): Richtung nach wenigen dp festgelegt.
     * Hoch/runter (dir: -1 oben, +1 unten): kurzer Weg oder Schwung → `along`. Nach links: halb → Tasten `under`
     * (Stumm/Löschen) bleiben offen, ganz/schnell → `side` (löschen). Nach rechts (falls erlaubt): ganz → `right` (ausblenden).
     * Tippen bei offenen Tasten schließt sie. Kurzes Tippen und Halten bleiben Klick bzw. Long-Click.
     */
    private class SwipeAway(val v: View, val under: View, val reveal: Float, val dir: () -> Int, val along: () -> Unit, val right: () -> Unit, val side: () -> Unit) {
        /** ab 2.08: im aufgeklappten Stapel (Liste mit Rollen) kein Wegschieben nach oben/unten. */
        var vertical = true
        private var x0 = 0f; private var y0 = 0f; private var axis = 0
        private var base = 0f
        private var onButtons = false
        private var vt: android.view.VelocityTracker? = null

        private fun setX(t: Float) { v.translationX = t; under.visibility = if (t < -1f) View.VISIBLE else View.INVISIBLE }

        fun close() {
            base = 0f
            v.animate().translationX(0f).setDuration(150).setUpdateListener { setX(v.translationX) }.withEndAction { setX(0f) }.start()
        }

        fun onTouch(view: View, e: MotionEvent): Boolean {
            val ctx = view.context
            val slop = ctx.dpf(8f)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX; y0 = e.rawY; axis = 0; onButtons = false
                    v.animate().cancel()
                    vt?.recycle(); vt = android.view.VelocityTracker.obtain()
                    vt?.addMovement(MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) })
                    // Tasten offen: Tipp auf die Tasten selbst durchlassen
                    if (base != 0f && e.rawX > v.let { val l = IntArray(2); it.getLocationOnScreen(l); l[0] + it.width }) { onButtons = true; return false }
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) })
                    val dx = e.rawX - x0; val dy = e.rawY - y0
                    if (axis == 0) {
                        axis = when { vertical && base == 0f && abs(dy) > slop && abs(dy) >= abs(dx) * 0.7f -> 1; abs(dx) > slop * 1.5f -> 2; else -> 0 }
                        if (axis != 0) { view.parent?.requestDisallowInterceptTouchEvent(true) }
                    }
                    when (axis) {
                        1 -> { val t = if (dy * dir() > 0) dy else dy * 0.25f; v.translationY = t; v.alpha = 1f - minOf(0.7f, abs(t) / maxOf(1, v.height) * 0.7f) }
                        2 -> { val p = base + dx; setX(if (p > 0 && !sideAllowed(1f)) p * 0.25f else p) }
                    }
                    return axis != 0
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val t = vt; vt = null
                    val up = e.actionMasked == MotionEvent.ACTION_UP
                    if (axis == 0) {
                        t?.recycle()
                        // Tipp auf die Karte bei offenen Tasten: nur schließen
                        if (up && base != 0f && !onButtons) { close(); return true }
                        return false
                    }
                    t?.addMovement(MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) })
                    t?.computeCurrentVelocity(1000)
                    val vx = t?.xVelocity ?: 0f; val vy = t?.yVelocity ?: 0f
                    t?.recycle()
                    val dy = e.rawY - y0
                    val pos = v.translationX
                    val fling = ctx.dpf(400f)
                    val w = v.width.toFloat()
                    if (axis == 1 && up && (dy * dir() > ctx.dpf(20f) || vy * dir() > fling)) {
                        v.animate().translationY(dir() * (v.height + ctx.dpf(64f))).alpha(0f).setDuration(160).withEndAction { along() }.start()
                    } else if (axis == 1) {
                        v.animate().translationY(0f).alpha(1f).setDuration(150).start()
                    } else if (up && (pos < -w * 0.6f || (vx < -fling * 3 && pos < -reveal))) {
                        v.animate().translationX(-w).setDuration(160).setUpdateListener { setX(v.translationX) }.withEndAction { side() }.start()
                    } else if (up && pos > 0 && sideAllowed(1f) && (pos > w / 4f || vx > fling * 2)) {
                        v.animate().translationX(w).alpha(0f).setDuration(160).withEndAction { right() }.start()
                    } else if (up && (pos < -reveal / 2 || vx < -fling)) {
                        base = -reveal
                        v.animate().translationX(-reveal).setDuration(150).setUpdateListener { setX(v.translationX) }.start()
                    } else close()
                    axis = 0
                    return true
                }
            }
            return false
        }
    }
}
