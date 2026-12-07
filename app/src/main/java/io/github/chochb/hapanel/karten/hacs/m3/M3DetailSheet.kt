package io.github.chochb.hapanel

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/**
 * Detail-Blatt der M3 Cards (shared/entity-detail.ts, detail-sheet.ts, sheet-base.ts).
 *
 * Die eine Tür zur Detailansicht: jede M3-Karte öffnet „Details“ über [open]. Mit `detail_mode: sheet` erscheint die
 * m3-detail-card als Blatt (Telefon: von unten, Griff, Ziehen schließt; ab 600×600 dp mittig mit Einblenden),
 * Glas wie die Karte (glass_background: false = Vollton). Entitäten ohne Layout (update, Taste, Skript, Szene …)
 * und alle Karten ohne detail_mode öffnen weiter den Mehr-Infos-Dialog.
 * Ist das Blatt offen, bleiben Detail-Tipps darin: gleiche Entität = nichts, darstellbare = Wechsel im Blatt,
 * sonst schließt das Blatt und dann öffnet der Dialog (nie zwei übereinander).
 */
object M3DetailSheet {
    private const val SLIDE_MS = 400L
    private const val RADIUS = 30f
    private const val MAX_W = 440
    private const val CLICK_GUARD_MS = 250L
    private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)

    /** Die Detail-Karte im offenen Blatt: welche Entität sie zeigt, Wechsel zu einer anderen. */
    class Host(val current: () -> String, val switchTo: (String) -> Unit)

    private var dialog: Dialog? = null
    private var closeFn: ((() -> Unit)?) -> Unit = { it?.invoke() }
    private var toTopFn: () -> Unit = {}
    var host: Host? = null

    val isOpen: Boolean get() = dialog?.isShowing == true

    fun sheetMode(card: JSONObject?): Boolean = card?.optString("detail_mode") == "sheet"

    /** openEntityDetail: Blatt oder Mehr-Infos. */
    fun open(p: Panel, card: JSONObject?, id: String?) {
        if (id.isNullOrEmpty()) return
        if (isOpen) { route(p, id); return }
        if (card != null && sheetMode(card) && M3DetailCard.kind(id, p.state(id)) != null) show(p, id, card)
        else MoreInfo.show(p, id)
    }

    /** _onInnerMoreInfo: Tipp im offenen Blatt. */
    private fun route(p: Panel, id: String) {
        val h = host
        if (h != null && id == h.current()) return
        if (h != null && M3DetailCard.kind(id, p.state(id)) != null) { h.switchTo(id); return }
        close { MoreInfo.show(p, id) }
    }

    /** Blatt schließen (animiert), danach [then]. */
    fun close(then: (() -> Unit)? = null) { if (isOpen) closeFn(then) else then?.invoke() }

    /** Nach einem Wechsel zur Nachbar-Entität an den Anfang rollen. */
    fun toTop() = toTopFn()

    private fun show(p: Panel, id: String, opener: JSONObject) {
        val ctx = p.act
        val dm = ctx.resources.displayMetrics
        val wDp = dm.widthPixels / dm.density; val hDp = dm.heightPixels / dm.density
        val centered = wDp >= 600f && hDp >= 600f
        val still = opener.optString("animation") == "off" || android.provider.Settings.Global.getFloat(ctx.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val glass = M3.bool(opener, "glass_background", true)
        val r = ctx.dpf(RADIUS)
        val radii = if (centered) FloatArray(8) { r } else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        val fill = if (glass) HaUi.alpha(M3.surface, 0.55f) else C.TILE
        val own = ArrayList<() -> Unit>()

        val root = FrameLayout(ctx)
        val scrim = View(ctx).apply { setBackgroundColor(0x80000000.toInt()); alpha = 0f }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val maxH = (dm.heightPixels * 0.92f).toInt()
        val sheet = object : LinearLayout(ctx) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
        }.apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            background = if (glass && Backdrop.glass(fill)) Backdrop.dialogSurface(fill, radii, Backdrop.Filter(20f, 1f, 1f, 1f), useDialogFilter = false)
                else GradientDrawable().apply { setColor(if (glass) M3.surface else fill); cornerRadii = radii }
            elevation = ctx.dpf(16f)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) {
                    if (centered) o.setRoundRect(0, 0, v.width, v.height, r) else o.setRoundRect(0, 0, v.width, v.height + r.toInt(), r) }
            }
        }
        val sw = minOf(ctx.dpi(MAX_W), dm.widthPixels)
        root.addView(sheet, FrameLayout.LayoutParams(sw, -2, if (centered) Gravity.CENTER else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))

        // Griff (Telefon 22 hoch mit Strich 42×4; mittig nur 14 Abstand)
        val grip = FrameLayout(ctx)
        if (!centered) grip.addView(View(ctx).apply { background = GradientDrawable().apply { setColor(C.TEXT); cornerRadius = ctx.dpf(2f) }; alpha = 0.3f },
            FrameLayout.LayoutParams(ctx.dpi(42), ctx.dpi(4), Gravity.CENTER))
        sheet.addView(grip, LinearLayout.LayoutParams(-1, ctx.dpi(if (centered) 14 else 22)))

        var dragY0 = 0f; var dragging = false; var vt: VelocityTracker? = null
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        lateinit var dismiss: (Boolean, (() -> Unit)?) -> Unit
        fun place(f: Float) { // 1 = offen, 0 = weg
            if (centered) { sheet.alpha = f; sheet.translationY = (1 - f) * ctx.dpf(24f) }
            else sheet.translationY = (1 - f) * sheet.height.coerceAtLeast(1)
            scrim.alpha = f
        }
        fun dragStart(e: MotionEvent) { dragY0 = e.rawY; vt?.recycle(); vt = VelocityTracker.obtain().also { it.addMovement(e) }; sheet.animate().cancel() }
        fun dragMove(e: MotionEvent) { vt?.addMovement(e); val dy = (e.rawY - dragY0).coerceAtLeast(0f)
            sheet.translationY = dy; scrim.alpha = 1f - dy / sheet.height.coerceAtLeast(1) }
        fun dragEnd(e: MotionEvent) {
            vt?.addMovement(e); vt?.computeCurrentVelocity(1000); val vy = vt?.yVelocity ?: 0f; vt?.recycle(); vt = null
            dragging = false
            if (e.actionMasked == MotionEvent.ACTION_UP && (sheet.translationY > sheet.height / 4f || vy > 1000f)) dismiss(false, null)
            else { sheet.animate().translationY(0f).setDuration(200).setInterpolator(EASE).start(); scrim.animate().alpha(1f).setDuration(200).start() }
        }
        if (!centered) grip.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dragStart(e); dragging = true }
                MotionEvent.ACTION_MOVE -> dragMove(e)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragEnd(e)
            }
            true
        }

        // Inhalt: rollt; ganz oben zieht ein Wischen nach unten das Blatt mit (SheetGesture.attachContent)
        val scroll = object : ScrollView(ctx) {
            private var y0 = 0f
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (centered) return super.onInterceptTouchEvent(e)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { y0 = e.rawY; dragStart(e) }
                    MotionEvent.ACTION_MOVE -> if (!dragging && scrollY == 0 && e.rawY - y0 > slop) { dragging = true; dragY0 = e.rawY; return true }
                }
                return super.onInterceptTouchEvent(e)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (dragging) { when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> dragMove(e)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragEnd(e) }
                    return true }
                return super.onTouchEvent(e)
            }
        }.apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = false }
        val body = FrameLayout(ctx).apply { setPadding(ctx.dpi(18), 0, ctx.dpi(18), ctx.dpi(20)) }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { height = ViewGroup.LayoutParams.WRAP_CONTENT; weight = 0f })

        val cfg = JSONObject().put("type", "custom:m3-detail-card").put("entity", id).put("_in_sheet", true)
            .put("glass_background", glass)
        opener.opt("animation")?.let { cfg.put("animation", it) }
        val prev = p.scope
        p.scope = own
        val card = try { M3DetailCard.create(cfg, p) } catch (e: Exception) { null } finally { p.scope = prev }
        if (card == null) { own.forEach { it() }; MoreInfo.show(p, id); return }
        body.addView(card, FrameLayout.LayoutParams(-1, -2))

        val openedAt = System.currentTimeMillis()
        scrim.setOnClickListener { if (System.currentTimeMillis() - openedAt >= CLICK_GUARD_MS) dismiss(false, null) }

        val d = object : Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar) {
            override fun onBackPressed() { dismiss(false, null) }
        }
        var closing = false
        dismiss = { immediate, then ->
            if (!closing) {
                closing = true
                val end = { try { d.dismiss() } catch (_: Exception) {}; then?.invoke(); Unit }
                if (immediate || still) end()
                else {
                    val a = android.animation.ValueAnimator.ofFloat(if (centered) sheet.alpha else 1f - sheet.translationY / sheet.height.coerceAtLeast(1), 0f)
                    a.duration = SLIDE_MS; a.interpolator = EASE
                    a.addUpdateListener { place(it.animatedValue as Float) }
                    a.addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(x: android.animation.Animator) { end() } })
                    a.start()
                }
            } else then?.invoke()
        }
        d.setContentView(root)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // Vollbild der App beibehalten: Fenster bis an die Ränder, beim Zeigen nicht fokussierbar (sonst holt
            // Android die Systemleisten zurück), Leisten-Flags der Activity übernehmen; Fokus nach show() zurück
            addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            @Suppress("DEPRECATION")
            p.act.window?.decorView?.systemUiVisibility?.let { decorView.systemUiVisibility = it }
        }
        d.setOnDismissListener {
            own.forEach { it() }; own.clear()
            if (dialog === d) { dialog = null; host = null; closeFn = { it?.invoke() }; toTopFn = {} }
        }
        dialog = d
        closeFn = { then -> dismiss(false, then) }
        toTopFn = { scroll.smoothScrollTo(0, 0) }
        // Bildschirm-Aus/Ansichtswechsel: Blatt geht mit (closeSheetOf)
        own += { host = null }
        d.show()
        d.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        if (still) place(1f)
        else {
            place(0f); sheet.visibility = View.INVISIBLE
            sheet.post {
                place(0f); sheet.visibility = View.VISIBLE
                android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = SLIDE_MS; interpolator = EASE
                    addUpdateListener { place(it.animatedValue as Float) }
                    start()
                }
            }
        }
        // Glasfläche richtet sich nach der Bildschirmlage
        for (ms in longArrayOf(120, 450, 800)) sheet.postDelayed({ sheet.invalidate() }, ms)
        sheet.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.invalidate() }
    }
}
