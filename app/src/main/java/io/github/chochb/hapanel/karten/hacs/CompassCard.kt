package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * custom:compass-card (tomvanswam/compass-card v4.0.0, ab 3.4.8b1, HA-Panel#96): Richtungsanzeiger auf einem Kompass.
 *
 * Wie das Original: Kompass im 152er-SVG-Raster (Kreis r 62, Striche, N/O/S/W, Hintergrundbild im Kreis, Nordversatz),
 * je `indicator_sensors`-Eintrag ein Zeiger (arrow_outward, arrow_inward, circle, mdi:-Symbol oder Bild) und eine Textzeile
 * (Himmelsrichtung, Grad, Einheit), darunter `value_sensors` (Wert groß, Einheit klein). Kopf mit Titel/Symbol.
 * `dynamic_style` (Bänder ab `from_value`, `unknown`) für Farbe, Sichtbarkeit, Bild, Größe, Radius, Deckkraft, Hintergrund.
 * `unknown_direction` north|last|hide, `language` für die Richtungsnamen (sonst HA-Sprache), `scale` (0 = passend).
 * Tippen: `tap_action` der Karte und der Textzeilen je Sensor (nur wenn gesetzt, wie im Original).
 * Nicht nachgebaut: Tippen auf den Zeiger selbst (nur seine Textzeile), animierte GIF-Hintergründe (Standbild), `debug`.
 */
object CompassCard : CardType {
    const val TYPE = "custom:compass-card"
    override val types = setOf(TYPE)

    override val specs = mapOf(
        TYPE to """
            {
              "keys": [
                "indicator_sensors", "value_sensors", "header", "header.title", "header.title.value", "header.title.color", "header.title.show",
                "header.title.dynamic_style", "header.icon", "header.icon.value", "header.icon.color", "header.icon.show", "header.icon.dynamic_style",
                "compass", "compass.circle", "compass.circle.color", "compass.circle.show", "compass.circle.background_image",
                "compass.circle.background_opacity", "compass.circle.offset_background", "compass.circle.stroke_width", "compass.circle.dynamic_style",
                "compass.north", "compass.north.show", "compass.north.color", "compass.north.offset", "compass.north.dynamic_style",
                "compass.east", "compass.east.show", "compass.east.color", "compass.east.dynamic_style",
                "compass.south", "compass.south.show", "compass.south.color", "compass.south.dynamic_style",
                "compass.west", "compass.west.show", "compass.west.color", "compass.west.dynamic_style",
                "compass.ticks", "compass.ticks.show", "compass.ticks.color", "compass.ticks.radius", "compass.ticks.step", "compass.ticks.dynamic_style",
                "compass.scale", "language", "unknown_direction", "tap_action", "debug", "test_gui"
              ],
              "values": {"unknown_direction": {"allowed": ["north", "last", "hide"]}},
              "superfluous": ["debug", "test_gui"]
            }
        """.trimIndent(),
    )

    // ---- Konstanten wie const.ts ----
    const val CENTER = 76.0
    const val RADIUS = 62.0
    private const val ART_HEIGHT = 30.664
    private const val ART_RADIUS = 9.1809
    private const val ART_SIZE = 18.361
    private const val ART_TOP = 5.8262
    private val POINTS = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")

    /** Richtungsnamen (16 Punkte) + „ungültig“ je Sprache aus localize/languages (JSON). */
    private val TR: Map<String, Array<String>> = mapOf(
        "bg" to arrayOf("С", "ССИ", "СИ", "ИСИ", "И", "ИЮИ", "ЮИ", "ЮЮИ", "Ю", "ЮЮЗ", "ЮЗ", "ЗЮЗ", "З", "ЗСЗ", "СЗ", "ССЗ", "грешно"),
        "ca" to arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSO", "SO", "OSO", "O", "ONO", "NO", "NNO", "invàlid"),
        "cz" to arrayOf("S", "SSV", "SV", "VSV", "V", "VJV", "JV", "JJV", "J", "JJZ", "JZ", "ZJZ", "Z", "ZSZ", "SZ", "SSZ", "Neplatné"),
        "da" to arrayOf("N", "NNØ", "NØ", "ØNØ", "Ø", "ØSØ", "SØ", "SSØ", "S", "SSV", "SV", "VSV", "V", "VNV", "NV", "NNV", "Ugyldig"),
        "de" to arrayOf("N", "NNO", "NO", "ONO", "O", "OSO", "SO", "SSO", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW", "ungültig"),
        "en" to arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW", "invalid"),
        "es" to arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSO", "SO", "OSO", "O", "ONO", "NO", "NNO", "inválido"),
        "fr" to arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSO", "SO", "OSO", "O", "ONO", "NO", "NNO", "invalide"),
        "hu" to arrayOf("É", "ÉÉK", "ÉK", "ÉKÉ", "K", "KDK", "DK", "DDK", "D", "DDNy", "DNy", "NyDNy", "Ny", "NyÉNy", "ÉNy", "ÉÉNy", "nem megfelelő"),
        "is" to arrayOf("N", "NNA", "NA", "ANA", "A", "ASA", "SA", "SSA", "S", "SSV", "SV", "VSV", "V", "VNV", "NV", "NNV", "ógild"),
        "it" to arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSO", "SO", "OSO", "O", "ONO", "NO", "NNO", "invalido"),
        "nl" to arrayOf("N", "NNO", "NO", "ONO", "O", "OZO", "ZO", "ZZO", "Z", "ZZW", "ZW", "WZW", "W", "WNW", "NW", "NNW", "ongeldig"),
        "no" to arrayOf("N", "NNØ", "NØ", "ØNØ", "Ø", "ØSØ", "SØ", "SSØ", "S", "SSV", "SV", "VSV", "V", "VNV", "NV", "NNV", "Ugyldig"),
        "pl" to arrayOf("Pn.", "Pn. Pn. Wsch.", "Pn. Wsch.", "Wsch. Pn. Wsch.", "Wsch.", "Wsch. Pd. Wsch.", "Pd. Wsch.", "Pd. Pd. Wsch.", "Pd.", "Pd. Pd. Zach.", "Pd. Zach.", "Zach. Pd. Zach.", "Zach.", "Zach. Pn. Zach.", "Pn. Zach.", "Pn. Pn. Zach.", "Nieprawidłowy"),
        "pt" to arrayOf("N", "NNE", "NE", "ENE", "L", "ESE", "SE", "SSE", "S", "SSO", "SO", "OSO", "O", "ONO", "NO", "NNO", "inválido"),
        "ru" to arrayOf("С", "ССВ", "СВ", "ВСВ", "В", "ВЮВ", "ЮВ", "ЮЮВ", "Ю", "ЮЮЗ", "ЮЗ", "ЗЮЗ", "З", "ЗСЗ", "СЗ", "ССЗ", "ошибка"),
        "sk" to arrayOf("S", "SSV", "SV", "VSV", "V", "VJV", "JV", "JJV", "J", "JJZ", "JZ", "ZJZ", "Z", "ZSZ", "SZ", "SSZ", "neplatný"),
        "sl" to arrayOf("S", "SSV", "SV", "VSV", "V", "VJV", "JV", "JJV", "J", "JJZ", "JZ", "ZJZ", "Z", "ZSZ", "SZ", "SSZ", "neveljavno"),
        "sr_latn" to arrayOf("S", "SSI", "SI", "ISI", "I", "IJI", "JI", "JJI", "J", "JJZ", "JZ", "ZJZ", "Z", "ZSZ", "SZ", "SSZ", "neispravno"),
        "sr" to arrayOf("С", "ССИ", "СИ", "ИСИ", "И", "ИЈИ", "ЈИ", "ЈЈИ", "Ј", "ЈЈЗ", "ЈЗ", "ЗЈЗ", "З", "ЗСЗ", "СЗ", "ССЗ", "неисправно"),
        "sv" to arrayOf("N", "NNÖ", "NÖ", "ÖNÖ", "Ö", "ÖSÖ", "SÖ", "SSÖ", "S", "SSV", "SV", "VSV", "V", "VNV", "NV", "NNV", "felaktig"),
        "tw" to arrayOf("北", "北北偏東", "東北", "東北偏東", "東", "東南偏東", "東南", "南南偏東", "南", "南南偏西", "西南", "西南偏西", "西", "西北偏西", "西北", "北北偏西", "無效"),
        "uk" to arrayOf("Пн", "ПнПнСх", "ПнСх", "СхПнСх", "Сх", "СхПдСх", "ПдСх", "ПдПдСх", "Пд", "ПдПдЗх", "ПдЗх", "ЗхПдЗх", "Зх", "ЗхПнЗх", "ПнЗх", "ПнПнЗх", "помилка"),
    )

    /** Sprachcode wie resolveLanguage: zh-Hant-TW → zh_hant_tw, dann kürzer; Aliase cs→cz, nb/nn→no, zh_hant/zh_tw→tw. */
    fun resolveLanguage(code: String?): String? {
        if (code.isNullOrBlank()) return null
        var p = code.replace("\"", "").replace("'", "").replace('-', '_').lowercase(Locale.ROOT)
        val aliases = mapOf("cs" to "cz", "nb" to "no", "nn" to "no", "zh_hant" to "tw", "zh_tw" to "tw")
        while (p.isNotEmpty()) {
            if (TR.containsKey(p)) return p
            aliases[p]?.let { if (TR.containsKey(it)) return it }
            p = if (p.contains('_')) p.substringBeforeLast('_') else ""
        }
        return null
    }

    private fun tr(lang: String?, index: Int): String {
        val l = resolveLanguage(lang) ?: "en"
        return TR[l]?.getOrNull(index)?.ifEmpty { null } ?: TR.getValue("en")[index]
    }

    fun abbreviation(degrees: Double, lang: String?): String {
        val i = Math.round(positiveDegrees(degrees) / 22.5).toInt()
        return tr(lang, if (i >= 16) 0 else i)
    }

    fun invalid(lang: String?): String = tr(lang, 16)

    // ---- Werte und Richtungen (direction.ts) ----

    fun positiveDegrees(d: Double): Double =
        if (d < 0) d + (abs(ceil(d / 360.0)) + 1) * 360.0 else d % 360.0

    /** isNumeric: Zahl oder Text, den Number() und parseFloat() beide als Zahl lesen. */
    fun isNumeric(v: Any?): Boolean = when (v) {
        is Number -> !v.toDouble().isNaN()
        is String -> v.trim().let { it.isNotEmpty() && it.toDoubleOrNull() != null }
        else -> false
    }

    class Dir(val abbreviation: String, val degrees: Int, val unknown: Boolean)

    fun parseDirection(value: String, lang: String?): Dir {
        var unknown = false
        val asNum = value.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() }
        var degrees: Double
        if (asNum == null) {
            val i = POINTS.indexOf(value.uppercase(Locale.ROOT))
            if (i >= 0) degrees = i * 22.5
            else {
                val m = Regex("[+-]?\\d+(?:\\.\\d)?").find(value.replace(Regex("\\s+"), ""))
                if (m != null) degrees = positiveDegrees(m.value.toDouble())
                else { degrees = 0.0; unknown = true }
            }
        } else degrees = if (value.trim().isEmpty()) 0.0 else positiveDegrees(asNum)
        if (value.lowercase(Locale.ROOT) in listOf("unknown", "unavailable", "")) unknown = true
        return Dir(abbreviation(degrees, lang), Math.round(degrees).toInt(), unknown)
    }

    /** resolveAttrPath: a.b.c, [0], ["x"]. */
    fun resolveAttr(obj: Any?, path: String): Any? {
        var cur: Any? = obj
        for (m in Regex("[^.\\[\\]]+|\\[\\d+]|\\[([\"'])(.*?)\\1]").findAll(path)) {
            val tok = m.value
            cur = when {
                cur == null || cur == JSONObject.NULL -> return null
                tok.startsWith("[\"") || tok.startsWith("['") -> (cur as? JSONObject)?.opt(m.groupValues[2])
                tok.startsWith("[") -> tok.trim('[', ']').toIntOrNull()?.let { i -> (cur as? JSONArray)?.opt(i) ?: (cur as? JSONObject)?.opt(i.toString()) }
                cur is JSONArray -> tok.toIntOrNull()?.let { cur.opt(it) }
                else -> (cur as? JSONObject)?.opt(tok)
            }
        }
        return cur?.takeUnless { it == JSONObject.NULL }
    }

    // ---- Konfiguration aufblasen (objectHelpers.ts) ----

    /** Ein Stil (Band oder unknown) mit allen Werten gefüllt. */
    class Style(val from: Double, val color: String, val bg: String, val show: Boolean, val image: String,
                val size: Double, val radius: Double, val opacity: Double) {
        val scale: Double get() = indicatorScale(image, size, radius)
    }

    /** Quelle eines dynamic_style: Sensor (mit .attribut), Bänder (sortiert), unknown. */
    class Dyn(val sensor: String, val isAttr: Boolean, val bands: List<Style>, val unknown: Style)

    open class Props(val color: String, val show: Boolean, val dyn: Dyn)
    class Indicator(color: String, show: Boolean, dyn: Dyn, val image: String, val size: Double, val radius: Double, val opacity: Double) : Props(color, show, dyn) {
        val scale: Double get() = indicatorScale(image, size, radius)
    }
    class Circle(color: String, show: Boolean, dyn: Dyn, val bg: String, val bgOpacity: Double, val offsetBg: Boolean, val strokeWidth: Double) : Props(color, show, dyn)
    class Ticks(color: String, show: Boolean, dyn: Dyn, val radius: Double, val step: Double) : Props(color, show, dyn)
    class HeaderItem(color: String, show: Boolean, dyn: Dyn, val value: String) : Props(color, show, dyn)

    class Sensor(val entity: String, val sensor: String, val isAttr: Boolean, val units: String, val decimals: Int,
                 val value: Props, val units_: Props, val cfg: JSONObject,
                 val indicator: Indicator? = null, val abbr: Props? = null)

    const val ACCENT = "var(--accent-color, #ff9800)"
    const val PRIMARY = "var(--primary-color, #03a9f4)"
    const val TEXT = "var(--primary-text-color, #212121)"
    const val TEXT2 = "var(--secondary-text-color, #727272)"
    const val STATE_ICON = "var(--state-icon-color, #44739e)"

    fun indicatorScale(image: String, size: Double, radius: Double): Double {
        var extent = radius + size * 0.5
        if (image == "arrow_outward" || image == "arrow_inward") {
            val s = min(radius / ART_RADIUS, size / ART_SIZE)
            val tip = extent + s * ART_TOP
            val tail = s * (ART_HEIGHT - ART_TOP) - extent
            extent = max(tip, tail)
        }
        return RADIUS / max(RADIUS, extent)
    }

    private fun JSONObject?.str(k: String): String? = this?.opt(k)?.takeUnless { it == JSONObject.NULL }?.toString()?.ifEmpty { null }
    private fun JSONObject?.num(k: String): Double? = this?.opt(k)?.let { (it as? Number)?.toDouble() ?: (it as? String)?.toDoubleOrNull() }
    private fun JSONObject?.bool(k: String): Boolean? = this?.opt(k)?.let { if (it is Boolean) it else if (it == JSONObject.NULL) null else it.toString() != "false" && it.toString() != "0" && it.toString().isNotEmpty() }

    /** Rechenkern ohne Android (Tests): Zustände über [state]. */
    class Model(val cfg: JSONObject, val state: (String) -> EntityState?, haLang: String?) {
        val lang: String? = cfg.str("language") ?: haLang
        val invalidText = invalid(lang)

        private fun exists(id: String?) = !id.isNullOrEmpty() && state(id) != null

        /** Quelle eines Stils: eigener Sensor, sonst der des Elements, sonst erster Wert-, sonst erster Richtungssensor. */
        private fun dyn(ds: JSONObject?, start: Style, own: JSONObject?): Dyn {
            val (sens, attr) = when {
                ds.str("sensor") != null -> ds.str("sensor")!! to (ds.str("attribute") ?: "")
                own.str("sensor") != null -> own.str("sensor")!! to (ds.str("attribute") ?: own.str("attribute") ?: "")
                else -> {
                    val fv = cfg.optJSONArray("value_sensors")?.optJSONObject(0)
                    val src = if (fv != null && exists(fv.str("sensor"))) fv else cfg.optJSONArray("indicator_sensors")?.optJSONObject(0)
                    (src.str("sensor") ?: "") to (ds.str("attribute") ?: src.str("attribute") ?: "")
                }
            }
            val raw = ds?.optJSONArray("bands")
            val list = (0 until (raw?.length() ?: 0)).mapNotNull { raw?.optJSONObject(it) }.filter { it.num("from_value") != null }
                .sortedBy { it.num("from_value") }
            val bands = ArrayList<Style>()
            for (b in list) {
                val prev = bands.lastOrNull() ?: start
                bands += Style(b.num("from_value")!!, b.str("color") ?: prev.color.ifEmpty { start.color },
                    b.str("background_image") ?: prev.bg.ifEmpty { start.bg }, b.bool("show") ?: prev.show,
                    b.str("image") ?: prev.image.ifEmpty { start.image }, b.num("size") ?: prev.size, b.num("radius") ?: prev.radius,
                    b.num("opacity") ?: prev.opacity)
            }
            val u = ds?.optJSONObject("unknown")
            val unknown = Style(0.0, u.str("color") ?: start.color, u.str("background_image") ?: start.bg, u.bool("show") ?: start.show,
                u.str("image") ?: start.image, u.num("size") ?: start.size, u.num("radius") ?: start.radius, u.num("opacity") ?: start.opacity)
            return Dyn(if (attr.isEmpty()) sens else "$sens.$attr", attr.isNotEmpty(), bands, unknown)
        }

        private fun start(color: String, show: Boolean, bg: String = "", image: String = "", size: Double = 0.0, radius: Double = 62.0, opacity: Double = 1.0) =
            Style(0.0, color, bg, show, image, size, radius, opacity)

        private fun props(o: JSONObject?, defColor: String, defShow: Boolean, own: JSONObject?, ind: Indicator? = null): Props {
            val c = o.str("color") ?: defColor
            val s = o.bool("show") ?: defShow
            val st = if (ind != null) start(c, s, image = ind.image, size = ind.size, radius = ind.radius, opacity = ind.opacity) else start(c, s)
            return Props(c, s, dyn(o?.optJSONObject("dynamic_style"), st, own))
        }

        val header: Pair<HeaderItem, HeaderItem>
        val circle: Circle
        val north: Props; val east: Props; val south: Props; val west: Props
        val northOffset: Double
        val ticks: Ticks
        val compassScale: Double
        val indicators: List<Sensor>
        val values: List<Sensor>

        init {
            val h = cfg.optJSONObject("header")
            val t = h?.optJSONObject("title"); val i = h?.optJSONObject("icon")
            val titleValue = t.str("value")
            val firstId = cfg.optJSONArray("indicator_sensors")?.optJSONObject(0).str("sensor")
            val first = firstId?.let(state)
            val tc = t.str("color") ?: TEXT2; val ts = t.bool("show") ?: (titleValue != null)
            val ic = i.str("color") ?: STATE_ICON; val iShow = i.bool("show") ?: (i.str("value") != null || titleValue != null)
            header = HeaderItem(tc, ts, dyn(t?.optJSONObject("dynamic_style"), start(tc, ts), null), titleValue ?: "") to
                HeaderItem(ic, iShow, dyn(i?.optJSONObject("dynamic_style"), start(ic, iShow), null),
                    i.str("value") ?: first?.attrs?.optString("icon")?.ifEmpty { null } ?: "mdi:compass")
            val cp = cfg.optJSONObject("compass")
            val ci = cp?.optJSONObject("circle")
            val bg = ci.str("background_image") ?: ""
            val cc = ci.str("color") ?: PRIMARY; val cs = ci.bool("show") ?: true
            circle = Circle(cc, cs, dyn(ci?.optJSONObject("dynamic_style"), start(cc, cs, bg = bg), null), bg,
                ci.num("background_opacity") ?: if (bg.isNotEmpty()) 1.0 else 0.0, ci.bool("offset_background") ?: true, ci.num("stroke_width") ?: 2.0)
            north = props(cp?.optJSONObject("north"), PRIMARY, false, null)
            east = props(cp?.optJSONObject("east"), PRIMARY, false, null)
            south = props(cp?.optJSONObject("south"), PRIMARY, false, null)
            west = props(cp?.optJSONObject("west"), PRIMARY, false, null)
            northOffset = cp?.optJSONObject("north").num("offset") ?: 0.0
            val tk = cp?.optJSONObject("ticks")
            val tkc = tk.str("color") ?: PRIMARY; val tks = tk.bool("show") ?: false
            ticks = Ticks(tkc, tks, dyn(tk?.optJSONObject("dynamic_style"), start(tkc, tks), null), tk.num("radius") ?: RADIUS, (tk.num("step") ?: 15.0).coerceIn(1.0, 180.0))
            compassScale = cp.num("scale") ?: 0.0

            val inds = ArrayList<Sensor>()
            cfg.optJSONArray("indicator_sensors")?.let { a -> for (k in 0 until a.length()) {
                val s = a.optJSONObject(k) ?: continue
                val id = s.str("sensor") ?: continue
                if (!exists(id)) continue
                val attr = s.str("attribute") ?: ""
                val io = s.optJSONObject("indicator")
                val img = io.str("image") ?: "arrow_outward"
                val size = io.num("size") ?: 19.0; val radius = io.num("radius") ?: 62.0; val op = io.num("opacity") ?: 1.0
                val color = io.str("color") ?: ACCENT; val show = io.bool("show") ?: true
                val ind = Indicator(color, show, dyn(io?.optJSONObject("dynamic_style"), start(color, show, image = img, size = size, radius = radius, opacity = op), s),
                    img, size, radius, op)
                val units = s.str("units") ?: if (attr.isEmpty()) state(id)?.attrs?.optString("unit_of_measurement").orEmpty() else ""
                inds += Sensor(id, if (attr.isEmpty()) id else "$id.$attr", attr.isNotEmpty(), units, s.num("decimals")?.toInt() ?: 0,
                    props(s.optJSONObject("state_value"), TEXT2, false, s, ind), props(s.optJSONObject("state_units"), TEXT2, false, s, ind), s,
                    ind, props(s.optJSONObject("state_abbreviation"), TEXT2, inds.isEmpty(), s, ind))
            } }
            indicators = inds
            val vals = ArrayList<Sensor>()
            cfg.optJSONArray("value_sensors")?.let { a -> for (k in 0 until a.length()) {
                val s = a.optJSONObject(k) ?: continue
                val id = s.str("sensor") ?: continue
                if (!exists(id)) continue
                val attr = s.str("attribute") ?: ""
                val units = s.str("units") ?: if (attr.isEmpty()) state(id)?.attrs?.optString("unit_of_measurement").orEmpty() else ""
                vals += Sensor(id, if (attr.isEmpty()) id else "$id.$attr", attr.isNotEmpty(), units, s.num("decimals")?.toInt() ?: 0,
                    props(s.optJSONObject("state_value"), TEXT, true, s), props(s.optJSONObject("state_units"), TEXT2, true, s), s)
            } }
            values = vals
        }

        /** getValue: Zustand oder Attribut (Pfad), Zahlen mit decimals (außer raw). */
        fun value(sensor: String, isAttr: Boolean, decimals: Int, raw: Boolean = false): String {
            fun fmt(v: Any?): String = when {
                isNumeric(v) -> if (raw) (if (v is Number) jsNum(v.toDouble()) else v.toString()) else String.format(Locale.ROOT, "%.${max(decimals, 0)}f", v.toString().trim().toDouble())
                v is String -> v
                v is JSONObject || v is JSONArray -> v.toString()
                else -> v.toString()
            }
            if (isAttr) {
                val parts = sensor.split('.')
                val st = state(parts.take(2).joinToString(".")) ?: return invalidText
                return fmt(resolveAttr(st.attrs, parts.drop(2).joinToString(".")) ?: invalidText)
            }
            return fmt(state(sensor)?.state?.ifEmpty { null } ?: invalidText)
        }

        private fun jsNum(d: Double): String = if (d == Math.floor(d) && !d.isInfinite() && abs(d) < 1e15) d.toLong().toString() else d.toString()

        /** getActiveStyle: Band zum Zahlenwert (höchstes from_value ≤ Wert), unknown bei Nicht-Zahl ohne Richtung, sonst null. */
        fun active(p: Props): Style? {
            val v = value(p.dyn.sensor, p.dyn.isAttr, 0, raw = true)
            if (!isNumeric(v)) return if (parseDirection(v, null).unknown) p.dyn.unknown else null
            val n = v.trim().toDouble()
            return p.dyn.bands.lastOrNull { it.from <= n }
        }

        fun visible(p: Props) = active(p)?.show ?: p.show
        fun color(p: Props) = active(p)?.color?.ifEmpty { null } ?: p.color
        fun size(p: Indicator) = active(p)?.size ?: p.size
        fun radius(p: Indicator) = active(p)?.radius ?: p.radius
        fun opacity(p: Indicator) = active(p)?.opacity ?: p.opacity
        fun image(p: Indicator) = active(p)?.image?.ifEmpty { null } ?: p.image
        fun background(p: Circle) = active(p)?.bg?.ifEmpty { null } ?: p.bg

        fun showHeader() = visible(header.first) || visible(header.second)

        /** svgScale: compass.scale, bei 0 die kleinste Zeigerskala (inkl. Bänder und unknown), ohne Zeiger 1. */
        fun svgScale(): Double {
            if (compassScale != 0.0) return compassScale
            val all = indicators.flatMap { s -> val i = s.indicator!!; listOf(i.scale) + i.dyn.bands.map { it.scale } + listOf(i.dyn.unknown.scale) }
                .filter { it != 0.0 }
            return all.minOrNull() ?: 1.0
        }

        private val last = HashMap<String, Dir>()

        /** Richtung eines Zeigers; unbekannt → letzte bekannte (last) bzw. null (hide). */
        fun direction(s: Sensor, mode: String = cfg.optString("unknown_direction", "north"), memory: MutableMap<String, Dir> = last): Dir? {
            val d = parseDirection(value(s.sensor, s.isAttr, s.decimals), lang)
            var r = d
            if (!d.unknown) memory[s.sensor] = d
            else if (mode == "last") memory[s.sensor]?.let { r = Dir(it.abbreviation, it.degrees, true) }
            return if (r.unknown && mode == "hide") null else r
        }
    }

    fun headerRows(card: JSONObject): Int {
        val h = card.optJSONObject("header")
        val title = h?.optJSONObject("title")
        val icon = h?.optJSONObject("icon")
        val ts = title.bool("show") ?: (title.str("value") != null)
        val iShow = icon.bool("show") ?: (icon.str("value") != null || title.str("value") != null)
        return if (ts || iShow) 1 else 0
    }

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 3 + headerRows(card))
    override fun minSize(card: JSONObject) = SectionGrid.LP(3, 1)

    override fun create(card: JSONObject, p: Panel): View? {
        val first = card.optJSONArray("indicator_sensors")?.optJSONObject(0)?.optString("sensor").orEmpty()
        if (first.isEmpty()) return null
        return CardView(p, card)
    }

    /** Sensoren der Karte (alle `sensor`-Schlüssel, auch in dynamic_style) für das Abo. */
    fun watched(o: Any?, out: MutableSet<String> = LinkedHashSet()): Set<String> {
        when (o) {
            is JSONObject -> for (k in o.keys()) {
                val v = o.opt(k)
                if (k == "sensor" && v is String) { if (EntityIds.valid(v)) out += v } else watched(v, out)
            }
            is JSONArray -> for (i in 0 until o.length()) watched(o.opt(i), out)
        }
        return out
    }

    private fun color(css: String, def: Int): Int = Theme.parse(css) ?: def

    @SuppressLint("ViewConstructor")
    class CardView(private val p: Panel, private val cfg: JSONObject) : FrameLayout(p.act) {
        private val memory = HashMap<String, Dir>()
        private var model = Model(cfg, { p.state(it) }, I18n.lang)
        private val headerRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        private val title = TextView(context).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16f); typeface = Theme.typeface(500); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
        }
        private val icon = IconView(context, 24, false)
        private val compass = Dial(context)
        private val sensors = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        private var sensorKey = ""

        init {
            background = cardBg(context)
            clipChildren = true
            headerRow.setPadding(context.dpi(16), context.dpi(8), context.dpi(16), 0)
            headerRow.addView(title, LinearLayout.LayoutParams(0, context.dpi(50), 1f))
            headerRow.addView(icon, LinearLayout.LayoutParams(context.dpi(24), context.dpi(24)).apply { topMargin = context.dpi(8) })
            addView(compass, LayoutParams(MATCH, MATCH))
            addView(sensors, LayoutParams(MATCH, MATCH))
            addView(headerRow, LayoutParams(MATCH, WRAP))
            if (cfg.has("tap_action")) attachActions(this, p, cfg, model.indicators.firstOrNull()?.entity, "none", defHold = "none")
            val ids = watched(cfg)
            for (id in ids) p.bind(id) { refresh() }
            if (ids.isEmpty()) refresh()
        }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            // ha-card min-height wie in Masonry: 4 × 50 px, mit Kopf 5 × 50 px (Sections: feste Zeilenhöhe vom Raster)
            val minH = context.dpi(if (model.showHeader()) 250 else 200)
            val h = if (MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(hSpec) else minH
            super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            // .compass/.sensors: padding 16, mit Kopf top 58 und Höhe 100 % − 74
            val pad = context.dpi(16)
            val top = if (headerRow.visibility == View.VISIBLE) context.dpi(58) else pad
            val w = r - l; val h = b - t
            headerRow.layout(0, 0, w, headerRow.measuredHeight)
            for (v in listOf(compass, sensors)) {
                val cw = max(0, w - 2 * pad); val ch = max(0, h - top - pad)
                v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
                v.layout(pad, top, pad + cw, top + ch)
            }
        }

        fun refresh() {
            model = Model(cfg, { p.state(it) }, I18n.lang)
            val m = model
            // Kopf
            val showHeader = m.showHeader()
            headerRow.visibility = if (showHeader) View.VISIBLE else View.GONE
            title.text = if (m.visible(m.header.first)) m.header.first.value else " "
            title.setTextColor(color(m.color(m.header.first), C.DIM))
            icon.visibility = if (m.visible(m.header.second)) View.VISIBLE else View.INVISIBLE
            icon.set(m.header.second.value, color(m.color(m.header.second), C.TEXT), false)
            icon.setTextColor(color(m.color(m.header.second), C.TEXT))
            // Textzeilen
            val dirs = m.indicators.associateWith { m.direction(it, memory = memory) }
            buildSensors(m, dirs)
            compass.set(m, dirs)
            requestLayout()
        }

        private fun buildSensors(m: Model, dirs: Map<Sensor, Dir?>) {
            sensors.removeAllViews()
            val px = context.resources.displayMetrics.density
            fun span(text: String, sizeDp: Float, color: Int, weight: Int = 400, padLeft: Boolean = false) = TextView(context).apply {
                this.text = text; setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, sizeDp); setTextColor(color)
                typeface = Theme.typeface(weight); includeFontPadding = false; maxLines = 1
                // line-height wie HA (body: --ha-line-height-normal 1.6): halber Zeilenabstand oben/unten,
                // sonst rückt die Wertzeile mit margin-top −0.8rem zu nah an die Richtungszeile (Compat 30.12.)
                val fm = paint.fontMetrics
                val lead = ((1.6f * sizeDp * px - (fm.descent - fm.ascent)) / 2).coerceAtLeast(0f).toInt()
                setPadding(if (padLeft) (3.2f * px).toInt() else 0, lead, 0, lead)
            }
            fun row(): LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL; isBaselineAligned = true }
            for (s in m.indicators) {
                if (!(m.visible(s.abbr!!) || m.visible(s.value))) continue
                val d = dirs[s]
                val r = row()
                if (m.visible(s.abbr)) r.addView(span(d?.abbreviation ?: "", 32f, color(m.color(s.abbr), C.DIM), 600))
                if (m.visible(s.value)) r.addView(span(d?.degrees?.let { String.format(Locale.ROOT, "%.${max(s.decimals, 0)}f", it.toDouble()) } ?: "", 16f, color(m.color(s.value), C.DIM), padLeft = true))
                if (m.visible(s.units_)) r.addView(span(s.units, 16f, color(m.color(s.units_), C.DIM), padLeft = true))
                if (s.cfg.has("tap_action")) attachActions(r, p, s.cfg, s.entity, "more-info", defHold = "none")
                sensors.addView(r, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
            }
            var firstValue = true
            for (s in m.values) {
                if (!m.visible(s.value)) continue
                val r = row()
                r.addView(span(m.value(s.sensor, s.isAttr, s.decimals), 32f, color(m.color(s.value), C.TEXT)))
                r.addView(span(if (m.visible(s.units_)) s.units else "", 16f, color(m.color(s.units_), C.DIM), padLeft = true))
                if (s.cfg.has("tap_action")) attachActions(r, p, s.cfg, s.entity, "more-info", defHold = "none")
                // .value-sensor:not(:first-child) margin-top −0.8rem (erste Zeile der Liste ist die erste Richtungszeile, falls da)
                val lp = LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL }
                if (!(firstValue && sensors.childCount == 0)) lp.topMargin = -(12.8f * px).toInt()
                firstValue = false
                sensors.addView(r, lp)
            }
        }
    }

    /** Kompass im 152er-Raster (viewBox, preserveAspectRatio meet) mit transform scale(svgScale) um die Mitte. */
    @SuppressLint("ViewConstructor")
    class Dial(ctx: Context) : View(ctx) {
        private var m: Model? = null
        private var dirs: Map<Sensor, Dir?> = emptyMap()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bgView = ImageView(ctx)
        private var bgUrl: String? = null
        private val images = HashMap<String, ImageView>()
        private val path = Path()

        fun set(model: Model, d: Map<Sensor, Dir?>) {
            m = model; dirs = d
            val bg = model.background(model.circle).takeIf { it.isNotEmpty() }
            if (bg != bgUrl) {
                bgUrl = bg
                if (bg == null) bgView.setImageDrawable(null)
                else Images.load(bg, bgView, context.dpi(300)) { invalidate() }
            }
            for (s in model.indicators) {
                val img = model.image(s.indicator!!)
                if (img.startsWith("/") || img.startsWith("http")) images.getOrPut(img) {
                    ImageView(context).also { iv -> Images.load(img, iv, context.dpi(96)) { invalidate() } }
                }
            }
            invalidate()
        }

        private fun col(css: String, def: Int) = Theme.parse(css) ?: def

        override fun onDraw(c: Canvas) {
            val m = m ?: return
            val box = min(width, height).toFloat()
            if (box <= 0f) return
            val s = box / 152f
            c.save()
            c.translate((width - box) / 2f, (height - box) / 2f)
            c.scale(s, s)
            val k = m.svgScale().toFloat()
            c.scale(k, k, 76f, 76f)
            val offset = m.northOffset.toFloat()
            val circleRot = if (m.circle.offsetBg) offset else 0f
            // Hintergrund im Kreis (slice), mit dem Kompass gedreht
            val d = bgView.drawable
            if (d != null && m.circle.bgOpacity > 0) {
                c.save()
                c.rotate(circleRot, 76f, 76f)
                path.reset(); path.addCircle(76f, 76f, 62f, Path.Direction.CW); c.clipPath(path)
                val iw = d.intrinsicWidth.coerceAtLeast(1).toFloat(); val ih = d.intrinsicHeight.coerceAtLeast(1).toFloat()
                val sc = max(124f / iw, 124f / ih)
                val dw = iw * sc; val dh = ih * sc
                d.setBounds(((76f - dw / 2)).roundToInt(), ((76f - dh / 2)).roundToInt(), (76f + dw / 2).roundToInt(), (76f + dh / 2).roundToInt())
                d.alpha = (m.circle.bgOpacity.coerceIn(0.0, 1.0) * 255).toInt()
                d.draw(c)
                c.restore()
            }
            if (m.visible(m.circle)) {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = m.circle.strokeWidth.toFloat(); paint.color = col(m.color(m.circle), C.PRIMARY)
                c.drawCircle(76f, 76f, 62f, paint)
            }
            c.save()
            c.rotate(offset, 76f, 76f)
            if (m.visible(m.ticks)) drawTicks(c, m.ticks, col(m.color(m.ticks), C.PRIMARY))
            paint.style = Paint.Style.FILL
            paint.typeface = android.graphics.Typeface.SANS_SERIF
            paint.textSize = 13.333f
            fun letter(p: Props, idx: Int, x: Float, y: Float, center: Boolean) {
                if (!m.visible(p)) return
                paint.color = col(m.color(p), C.PRIMARY)
                paint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
                c.drawText(tr(m.lang, idx), x, y, paint)
            }
            letter(m.north, 0, 76f, 11f, true)
            letter(m.east, 4, 140f, 81f, false)
            letter(m.south, 8, 76f, 151f, true)
            letter(m.west, 12, -2f, 81f, false)
            paint.textAlign = Paint.Align.LEFT
            for (sens in m.indicators) {
                val ind = sens.indicator!!
                if (!m.visible(ind)) continue
                val dir = dirs[sens] ?: continue
                c.save()
                c.rotate(dir.degrees.toFloat(), 76f, 76f)
                drawIndicator(c, m.image(ind), m.size(ind).toFloat(), m.radius(ind).toFloat(), m.opacity(ind).toFloat().coerceIn(0f, 1f), col(m.color(ind), 0xFFFF9800.toInt()))
                c.restore()
            }
            c.restore()
            c.restore()
        }

        private fun drawTicks(c: Canvas, t: Ticks, color: Int) {
            paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.color = color
            paint.alpha = (Color.alpha(color) * 0.7f).toInt()
            var a = 0.0
            while (a < 360.0) {
                val n = positiveDegrees(a)
                val level = if (n % 90.0 == 0.0) 0 else if (abs(n - Math.round(n / 22.5) * 22.5) <= 1.0) 1 else 2
                val inner = t.radius - when (level) { 0 -> 10; 1 -> 8; else -> 6 }
                val outer = t.radius + 2
                val r = Math.toRadians(n)
                paint.strokeWidth = when (level) { 0 -> 2f; 1 -> 1f; else -> 0.5f }
                c.drawLine((76 + inner * sin(r)).toFloat(), (76 - inner * cos(r)).toFloat(), (76 + outer * sin(r)).toFloat(), (76 - outer * cos(r)).toFloat(), paint)
                a += t.step
            }
            paint.strokeCap = Paint.Cap.BUTT
        }

        private fun drawIndicator(c: Canvas, image: String, size: Float, radius: Float, opacity: Float, color: Int) {
            val a = (opacity * 255).toInt()
            when (image) {
                "arrow_outward", "arrow_inward" -> {
                    val sc = min(radius / ART_RADIUS.toFloat(), size / ART_SIZE.toFloat())
                    val x = 76f - size * 0.5f - sc * (76f - ART_RADIUS.toFloat())
                    val y = 76f - radius - size * 0.5f - sc * ART_TOP.toFloat()
                    c.saveLayerAlpha(null, a)
                    c.translate(x, y); c.scale(sc, sc)
                    val out = image == "arrow_outward"
                    fun half(dx: Float) = Path().apply {
                        if (out) { moveTo(76f, 0f); lineTo(76f, 23f); lineTo(76f + dx, 30f) }
                        else { moveTo(76f, 30.664f); lineTo(76f, 7.664f); lineTo(76f + dx, 0.664f) }
                        close()
                    }
                    paint.style = Paint.Style.FILL_AND_STROKE; paint.strokeWidth = 0.5f; paint.color = color
                    c.drawPath(half(-8f), paint)
                    paint.style = Paint.Style.FILL; c.drawPath(half(8f), paint)
                    paint.style = Paint.Style.FILL_AND_STROKE; paint.color = 0x80FFFFFF.toInt(); c.drawPath(half(8f), paint)
                    c.restore()
                }
                "circle" -> {
                    val sc = size / ART_SIZE.toFloat()
                    c.saveLayerAlpha(null, a)
                    c.translate(76f - sc * 76f, 76f - radius - sc * (ART_TOP + ART_RADIUS).toFloat()); c.scale(sc, sc)
                    val cy = (ART_TOP + ART_RADIUS).toFloat(); val r = ART_RADIUS.toFloat()
                    paint.style = Paint.Style.FILL; paint.color = color
                    c.drawCircle(76f, cy, r, paint)
                    paint.color = 0x80FFFFFF.toInt()
                    c.drawArc(RectF(76f - r, cy - r, 76f + r, cy + r), -90f, 180f, true, paint)
                    c.restore()
                }
                else -> if (image.startsWith("/") || image.startsWith("http")) {
                    val d = images[image]?.drawable ?: return
                    val iw = d.intrinsicWidth.coerceAtLeast(1).toFloat(); val ih = d.intrinsicHeight.coerceAtLeast(1).toFloat()
                    val sc = min(size / iw, size / ih); val dw = iw * sc; val dh = ih * sc
                    val cx = 76f; val cy = 76f - radius
                    c.save(); c.translate(cx - dw / 2, cy - dh / 2); c.scale(dw / iw, dh / ih)
                    d.setBounds(0, 0, iw.toInt(), ih.toInt()); d.alpha = a; d.draw(c); c.restore()
                } else {
                    // mdi:-Symbol (24er-Raster) auf size skaliert, mittig radius über der Mitte
                    val glyph = Mdi.glyph(image) ?: Mdi.glyph("mdi:compass") ?: return
                    paint.style = Paint.Style.FILL; paint.typeface = Mdi.typeface; paint.textSize = size
                    paint.color = color; paint.alpha = (Color.alpha(color) * opacity).toInt()
                    paint.textAlign = Paint.Align.CENTER
                    val fm = paint.fontMetrics
                    c.drawText(glyph, 76f, 76f - radius - (fm.ascent + fm.descent) / 2f, paint)
                    paint.textAlign = Paint.Align.LEFT
                }
            }
        }
    }

    private object Color { fun alpha(c: Int) = (c ushr 24) and 0xFF }
}
