package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * custom:horizon-card (rejuvenate/lovelace-horizon-card v1.5.3, ab 3.4.8b1, HA-Panel#97): Lauf von Sonne und Mond über
 * dem Horizont mit Zeiten.
 *
 * Wie das Original: Sonnenbahn (Bezierkurve im 550×150-Raster, gestaucht so dass der Horizont mittig liegt), Tag-/Nachtfläche
 * bis zur Sonne, Auf-/Untergangsmarken, Sonne mit Farbe nach Höhe, Mond mit Phase, Drehung und Flecken. Kopf Sonnenauf-/
 * -untergang, Fuß Dämmerung/Mittag, Azimut/Höhe, Mondauf-/-untergang und Mondphase (`fields`). Berechnung mit einem
 * Nachbau von suncalc3 2.0.5 (inkl. Patch „dateAsIs“ der Karte). Ort/Zeitzone aus HA oder `latitude`/`longitude`/
 * `elevation`/`time_zone`, `southern_flip`, `moon_phase_rotation`, `now`, `refresh_period` (Standard 20 s), `dark_mode`,
 * `language`, `time_format`.
 * Nicht nachgebaut: `debug_level` (rote Hilfslinien), `number_format` (Zahlen nach Sprache), Weichzeichnen der Mondschattenkante.
 */
object HorizonCard : CardType {
    const val TYPE = "custom:horizon-card"
    override val types = setOf(TYPE)

    private val FIELDS = listOf("sunrise", "sunset", "dawn", "noon", "dusk", "azimuth", "sun_azimuth", "moon_azimuth", "elevation",
        "sun_elevation", "moon_elevation", "moonrise", "moonset", "moon_phase")

    override val specs = mapOf(
        TYPE to """
            {
              "keys": [
                "title", "language", "dark_mode", "moon", "sun", "graph", "time_format", "number_format", "latitude", "longitude", "elevation",
                "southern_flip", "moon_phase_rotation", "now", "time_zone", "refresh_period", "debug_level", "fields",
                "fields.sunrise", "fields.sunset", "fields.dawn", "fields.noon", "fields.dusk", "fields.azimuth", "fields.sun_azimuth", "fields.moon_azimuth", "fields.elevation", "fields.sun_elevation", "fields.moon_elevation", "fields.moonrise", "fields.moonset", "fields.moon_phase"
              ],
              "values": {"time_format": {"allowed": ["language", "system", "12", "24", 12, 24]}},
              "superfluous": ["debug_level", "number_format"]
            }
        """.trimIndent(),
    )

    const val MS_DAY = 86_400_000.0
    const val HORIZON_Y = 84.0
    const val SUN_RADIUS = 17.0
    const val MOON_RADIUS = 14.0

    /** suncalc3 2.0.5: nur was die Karte braucht. Zeiten in ms seit 1970 (UTC). */
    object SunCalc {
        private const val RAD = PI / 180
        private const val J1970 = 2440587.5
        private const val J2000 = 2451545.0
        private const val J0 = 0.0009
        private val E = RAD * 23.4397
        private const val LUNAR_MS = 2551442778.0
        private const val FIRST_NEW_MOON_2000 = 947178840000.0

        private fun fromJulian(j: Double) = (j - J1970) * MS_DAY
        private fun toDays(ms: Double) = ms / MS_DAY + J1970 - J2000
        private fun rightAscension(l: Double, b: Double) = atan2(sin(l) * cos(E) - tan(b) * sin(E), cos(l))
        private fun declination(l: Double, b: Double) = asin(sin(b) * cos(E) + cos(b) * sin(E) * sin(l))
        private fun azimuth(h: Double, phi: Double, dec: Double) = atan2(sin(h), cos(h) * sin(phi) - tan(dec) * cos(phi)) + PI
        private fun altitude(h: Double, phi: Double, dec: Double) = asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(h))
        private fun sidereal(d: Double, lw: Double) = RAD * (280.16 + 360.9856235 * d) - lw
        private fun refraction(h0: Double): Double { val h = if (h0 < 0) 0.0 else h0; return 0.0002967 / tan(h + 0.00312536 / (h + 0.08901179)) }
        private fun solarMeanAnomaly(d: Double) = RAD * (357.5291 + 0.98560028 * d)
        private fun eclipticLongitude(m: Double): Double {
            val c = RAD * (1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m))
            return m + c + RAD * 102.9372 + PI
        }
        private class Coords(val ra: Double, val dec: Double, val dist: Double = 0.0)
        private fun sunCoords(d: Double): Coords { val l = eclipticLongitude(solarMeanAnomaly(d)); return Coords(rightAscension(l, 0.0), declination(l, 0.0)) }

        /** Azimut und Höhe der Sonne in Grad. */
        fun sunPosition(ms: Double, lat: Double, lng: Double): DoubleArray {
            val lw = RAD * -lng; val phi = RAD * lat; val d = toDays(ms)
            val c = sunCoords(d); val h = sidereal(d, lw) - c.ra
            return doubleArrayOf(azimuth(h, phi, c.dec) / RAD, altitude(h, phi, c.dec) / RAD)
        }

        /** Zeiten eines Tages (getSunTimes mit dateAsIs): null = kommt nicht vor (Polartag/-nacht). */
        class SunTimes(val noon: Double?, val nadir: Double?, val dawn: Double?, val dusk: Double?, val sunrise: Double?, val sunset: Double?)

        fun sunTimes(ms: Double, lat: Double, lng: Double, height: Double): SunTimes {
            val lw = RAD * -lng; val phi = RAD * lat
            val dh = -2.076 * sqrt(height) / 60
            val d = toDays(ms)
            val n = Math.round(d - J0 - lw / (2 * PI)).toDouble()
            val ds = J0 + (0 + lw) / (2 * PI) + n
            val m = solarMeanAnomaly(ds); val l = eclipticLongitude(m); val dec = declination(l, 0.0)
            val jNoon = J2000 + ds + 0.0053 * sin(m) - 0.0069 * sin(2 * l)
            fun pair(angle: Double): Pair<Double?, Double?> {
                val h0 = (angle + dh) * RAD
                val w = acos((sin(h0) - sin(phi) * sin(dec)) / (cos(phi) * cos(dec)))
                val a = J0 + (w + lw) / (2 * PI) + n
                val jSet = J2000 + a + 0.0053 * sin(m) - 0.0069 * sin(2 * l)
                if (jSet.isNaN()) return null to null
                val jRise = jNoon - (jSet - jNoon)
                return fromJulian(jRise) to fromJulian(jSet)
            }
            val ok = !jNoon.isNaN()
            val (rise, set) = pair(-0.833)
            val (dawn, dusk) = pair(-6.0)
            return SunTimes(if (ok) fromJulian(jNoon) else null, if (ok) fromJulian(jNoon + 0.5) else null, dawn, dusk, rise, set)
        }

        private fun moonCoords(d: Double): Coords {
            val l0 = RAD * (218.316 + 13.176396 * d); val m = RAD * (134.963 + 13.064993 * d); val f = RAD * (93.272 + 13.229350 * d)
            val l = l0 + RAD * 6.289 * sin(m); val b = RAD * 5.128 * sin(f); val dt = 385001 - 20905 * cos(m)
            return Coords(rightAscension(l, b), declination(l, b), dt)
        }

        /** Mond: Azimut, Höhe (mit Refraktion, rad), parallaktischer Winkel (rad). */
        fun moonPosition(ms: Double, lat: Double, lng: Double): DoubleArray {
            val lw = RAD * -lng; val phi = RAD * lat; val d = toDays(ms)
            val c = moonCoords(d); val h = sidereal(d, lw) - c.ra
            var alt = altitude(h, phi, c.dec); alt += refraction(alt)
            val pa = atan2(sin(h), tan(phi) * cos(c.dec) - sin(c.dec) * cos(h))
            return doubleArrayOf(azimuth(h, phi, c.dec), alt, pa)
        }

        private val CYCLE = listOf(0.033863193308711 to "newMoon", 0.216136806691289 to "waxingCrescentMoon", 0.283863193308711 to "firstQuarterMoon",
            0.466136806691289 to "waxingGibbousMoon", 0.533863193308711 to "fullMoon", 0.716136806691289 to "waningGibbousMoon",
            0.783863193308711 to "thirdQuarterMoon", 0.966136806691289 to "waningCrescentMoon", 1.0 to "newMoon")

        /** Beleuchtung: Anteil, Phasenwert 0–1, Winkel (rad), Phase (suncalc3-id). */
        class Illum(val fraction: Double, val phaseValue: Double, val angle: Double, val phase: String)

        fun moonIllumination(ms: Double): Illum {
            val d = toDays(ms); val s = sunCoords(d); val m = moonCoords(d)
            val sdist = 149598000.0
            val phi = acos(sin(s.dec) * sin(m.dec) + cos(s.dec) * cos(m.dec) * cos(s.ra - m.ra))
            val inc = atan2(sdist * sin(phi), m.dist - sdist * cos(phi))
            val angle = atan2(cos(s.dec) * sin(s.ra - m.ra), sin(s.dec) * cos(m.dec) - cos(s.dec) * sin(m.dec) * cos(s.ra - m.ra))
            val pv = 0.5 + 0.5 * inc * (if (angle < 0) -1 else 1) / PI
            val phase = CYCLE.firstOrNull { pv <= it.first }?.second ?: "newMoon"
            return Illum((1 + cos(inc)) / 2, pv, angle, phase)
        }

        /** Mondauf-/-untergang ab [ms] (dateAsIs) über 24 h, null = keiner. */
        fun moonTimes(ms: Double, lat: Double, lng: Double): Pair<Double?, Double?> {
            val hc = 0.133 * RAD
            fun later(h: Double) = ms + h * MS_DAY / 24
            var h0 = moonPosition(ms, lat, lng)[1] - hc
            var rise: Double? = null; var set: Double? = null
            var i = 1
            while (i <= 26) {
                val h1 = moonPosition(later(i.toDouble()), lat, lng)[1] - hc
                val h2 = moonPosition(later(i + 1.0), lat, lng)[1] - hc
                val a = (h0 + h2) / 2 - h1; val b = (h2 - h0) / 2
                val xe = -b / (2 * a); val ye = (a * xe + b) * xe + h1
                val dd = b * b - 4 * a * h1
                var roots = 0; var x1 = 0.0; var x2 = 0.0
                if (dd >= 0) {
                    val dx = sqrt(dd) / (abs(a) * 2)
                    x1 = xe - dx; x2 = xe + dx
                    if (abs(x1) <= 1) roots++
                    if (abs(x2) <= 1) roots++
                    if (x1 < -1) x1 = x2
                }
                if (roots == 1) { if (h0 < 0) rise = i + x1 else set = i + x1 }
                else if (roots == 2) { rise = i + (if (ye < 0) x2 else x1); set = i + (if (ye < 0) x1 else x2) }
                if (rise != null && rise != 0.0 && set != null && set != 0.0) break
                h0 = h2
                i += 2
            }
            return rise?.takeIf { it != 0.0 }?.let { later(it) } to set?.takeIf { it != 0.0 }?.let { later(it) }
        }
    }

    /** Sonnenbahn „M5,146 C103.334,146 176.666,20 275,20 S446.666,146 545,146“ mit y × scale; Punkt nach Bogenlänge. */
    class Curve(val scale: Double) {
        private val n = 300
        private val xs = DoubleArray(2 * n + 1); private val ys = DoubleArray(2 * n + 1); private val cum = DoubleArray(2 * n + 1)
        val length: Double

        init {
            val segs = arrayOf(
                doubleArrayOf(5.0, 146.0, 103.334, 146.0, 176.666, 20.0, 275.0, 20.0),
                doubleArrayOf(275.0, 20.0, 373.334, 20.0, 446.666, 146.0, 545.0, 146.0))
            var k = 0
            for ((si, s) in segs.withIndex()) {
                for (j in (if (si == 0) 0 else 1)..n) {
                    val t = j.toDouble() / n; val u = 1 - t
                    xs[k] = u * u * u * s[0] + 3 * u * u * t * s[2] + 3 * u * t * t * s[4] + t * t * t * s[6]
                    ys[k] = (u * u * u * s[1] + 3 * u * u * t * s[3] + 3 * u * t * t * s[5] + t * t * t * s[7]) * scale
                    if (k > 0) cum[k] = cum[k - 1] + Math.hypot(xs[k] - xs[k - 1], ys[k] - ys[k - 1])
                    k++
                }
            }
            length = cum[2 * n]
        }

        /** getPointAtLength (auf 0…Länge begrenzt). */
        fun at(len: Double): DoubleArray {
            val l = len.coerceIn(0.0, length)
            var lo = 0; var hi = 2 * n
            while (hi - lo > 1) { val mid = (lo + hi) / 2; if (cum[mid] < l) lo = mid else hi = mid }
            val seg = cum[hi] - cum[lo]
            val f = if (seg > 0) (l - cum[lo]) / seg else 0.0
            return doubleArrayOf(xs[lo] + (xs[hi] - xs[lo]) * f, ys[lo] + (ys[hi] - ys[lo]) * f)
        }

        fun point(time: Double, noon: Double): DoubleArray = at(length / 2 - length * ((noon - time) / MS_DAY))

        fun path(): Path = Path().apply {
            moveTo(5f, (146 * scale).toFloat())
            cubicTo(103.334f, (146 * scale).toFloat(), 176.666f, (20 * scale).toFloat(), 275f, (20 * scale).toFloat())
            cubicTo(373.334f, (20 * scale).toFloat(), 446.666f, (146 * scale).toFloat(), 545f, (146 * scale).toFloat())
        }
    }

    class Times(val now: Double, val dawn: Double?, val dusk: Double?, val noon: Double, val sunrise: Double?, val sunset: Double?)

    class Data(
        val times: Times, val sunAzimuth: Double, val sunElevation: Double,
        val hueReduce: Double, val satReduce: Double, val lightReduce: Double,
        val scaleY: Double, val offsetY: Double, val horizonY: Double, val sunriseX: Double, val sunsetX: Double, val sunX: Double, val sunY: Double,
        val moonAzimuth: Double, val moonElevation: Double, val moonFraction: Double, val moonPhase: String, val phaseRotation: Double,
        val zenithAngle: Double, val parallacticAngle: Double, val moonrise: Double?, val moonset: Double?,
        val moonSatReduce: Double, val moonLightReduce: Double, val moonX: Double, val moonY: Double,
    )

    /** HA-Mondphase (Zustand, Symbol) je suncalc3-Phase. */
    val MOON_PHASES = mapOf(
        "newMoon" to ("new_moon" to "moon-new"), "waxingCrescentMoon" to ("waxing_crescent" to "moon-waxing-crescent"),
        "firstQuarterMoon" to ("first_quarter" to "moon-first-quarter"), "waxingGibbousMoon" to ("waxing_gibbous" to "moon-waxing-gibbous"),
        "fullMoon" to ("full_moon" to "moon-full"), "waningGibbousMoon" to ("waning_gibbous" to "moon-waning-gibbous"),
        "thirdQuarterMoon" to ("last_quarter" to "moon-last-quarter"), "waningCrescentMoon" to ("waning_crescent" to "moon-waning-crescent"))

    fun round1(v: Double): Double = Math.round(v * 10) / 10.0
    fun clamp(lo: Double, hi: Double, v: Double) = min(max(v, lo), hi)
    fun rangeScale(lo: Double, hi: Double, range: Double, value: Double) = (1 - (clamp(lo, hi, range) - lo) / (hi - lo)) * value

    /** Rechenkern ohne Android (Tests). [zone] = Zeitzone für den Tagesbezug (time_zone der Karte bzw. von HA). */
    class Calc(val cfg: JSONObject, val lat: Double, val lon: Double, elevation: Double, val zone: ZoneId, val now: Double) {
        private val elev = max(0.0, elevation)
        private val useLongitude = cfg.has("longitude") && !cfg.has("time_zone")
        val southernFlip: Boolean = if (cfg.has("southern_flip")) cfg.optBoolean("southern_flip") else lat < 0

        private fun atZone(ms: Double, hour: Int): Double =
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms.toLong()), zone).let { z ->
                // wie getTimeInTimeZone: Datum in der Zone, Uhrzeit mit dem Versatz zum Zeitpunkt [ms]
                z.toLocalDate().atTime(hour, 0).atOffset(z.offset).toInstant().toEpochMilli().toDouble()
            }

        private fun atLongitude(ms: Double, hour: Int): Double {
            val off = lon / 15 * 3_600_000
            val local = Instant.ofEpochMilli((ms + off).toLong()).atZone(ZoneId.of("UTC")).toLocalDate()
            return local.atTime(hour, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli() - off
        }

        private fun noonRef(ms: Double) = if (useLongitude) atLongitude(ms, 12) else atZone(ms, 12)
        private fun midnightRef(ms: Double) = if (useLongitude) atLongitude(ms, 0) else atZone(ms, 0)

        fun sunTimes(): Times {
            val today = SunCalc.sunTimes(noonRef(now), lat, lon, elev)
            val before = SunCalc.sunTimes(noonRef(now - MS_DAY), lat, lon, elev)
            // nach Mitternacht, aber der letzte Sonnenmittag liegt keine 12 h zurück → Daten des Vortags
            val t = if (before.noon != null && now - before.noon < MS_DAY / 2) before else today
            return Times(now, t.dawn, t.dusk, t.noon ?: now, t.sunrise, t.sunset)
        }

        fun winterDarkness(): Boolean {
            val month = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now.toLong()), zone).monthValue - 1
            val northernWinter = month < 2 || month > 8
            return northernWinter && lat > 0 || !northernWinter && lat < 0
        }

        fun compute(withSun: Boolean = cfg.optBoolean("graph", true)): Data {
            val t = sunTimes()
            val pos = SunCalc.sunPosition(now, lat, lon)
            val az = round1(pos[0]); val el = round1(pos[1])
            val winter = winterDarkness()
            val riseComp = t.sunrise ?: if (winter) t.noon else t.noon - MS_DAY / 2
            var scaleY = 1.0; var offsetY = 0.0; var horizonY = 0.0; var riseX = 0.0; var setX = 0.0; var sx = 0.0; var sy = 0.0
            if (withSun) {
                // erster Lauf (ungestauchte Kurve): Stauchung, so dass der Horizont mittig liegt
                val p0 = Curve(1.0).point(riseComp, t.noon)
                val diff = abs((p0[1] - 20) - 63)
                scaleY = 63 / (diff + 63)
                // zweiter Lauf auf der gestauchten Kurve
                val curve = Curve(scaleY)
                val sun = curve.point(now, t.noon); sx = sun[0]; sy = sun[1]
                val rp = curve.point(riseComp, t.noon)
                riseX = -10.0; setX = -10.0
                if (t.sunrise != null && t.sunset != null) { riseX = rp[0]; setX = curve.point(t.sunset, t.noon)[0] }
                horizonY = rp[1]
                offsetY = HORIZON_Y - horizonY
            }
            val mp = SunCalc.moonPosition(now, lat, lon)
            val ill = SunCalc.moonIllumination(now)
            val maz = round1(mp[0] * 180 / PI); val mel = round1(mp[1] * 180 / PI)
            val (rise, set) = SunCalc.moonTimes(midnightRef(now), lat, lon)
            val clampedLat = clamp(-66.0, 66.0, lat)
            val phaseRot = if (cfg.has("moon_phase_rotation")) cfg.optDouble("moon_phase_rotation") else 90 * clampedLat / 66 - 90
            // Mond: links 0°, Mitte 180°, mit Abstand; Höhe logarithmisch zum Horizont, mit der Stauchung der Sonnenbahn
            val span = 550 - 2 * (MOON_RADIUS + 5)
            val x0 = 5 + MOON_RADIUS + span * maz / 360
            val mx = if (southernFlip) 550 - x0 else x0
            val yLimit = HORIZON_Y - MOON_RADIUS
            val off = yLimit * ln(abs(mel) / 2 + 1) / ln(90.0 / 2 + 1) * sign(mel) * scaleY
            return Data(t, az, el, rangeScale(-10.0, 10.0, el, 15.0), rangeScale(-23.0, 10.0, el, 50.0), rangeScale(-10.0, 10.0, el, 12.0),
                scaleY, offsetY, horizonY, riseX, setX, sx, sy,
                maz, mel, ill.fraction, ill.phase, phaseRot, -(ill.angle - mp[2]) * 180 / PI, mp[2] * 180 / PI, rise, set,
                rangeScale(-33.0, 10.0, mel, 60.0), rangeScale(-10.0, 0.0, mel, 15.0), mx, HORIZON_Y - off)
        }
    }

    /** fields mit Standardwerten; fields: false blendet alles aus; azimuth/elevation gelten für Sonne und Mond. */
    fun fields(cfg: JSONObject): Map<String, Boolean> {
        if (cfg.opt("fields") == false) return FIELDS.associateWith { false }
        val f = cfg.optJSONObject("fields")
        val def = mapOf("sunrise" to true, "sunset" to true, "dawn" to true, "noon" to true, "dusk" to true, "azimuth" to false,
            "elevation" to false, "moonrise" to false, "moonset" to false, "moon_phase" to false)
        fun v(k: String): Boolean? = f?.opt(k)?.let { it as? Boolean ?: (it.toString() == "true") }
        val m = HashMap<String, Boolean>()
        for (k in FIELDS) (v(k) ?: def[k])?.let { m[k] = it }
        m["sun_elevation"] = v("sun_elevation") ?: m.getValue("elevation")
        m["moon_elevation"] = v("moon_elevation") ?: m.getValue("elevation")
        m["sun_azimuth"] = v("sun_azimuth") ?: m.getValue("azimuth")
        m["moon_azimuth"] = v("moon_azimuth") ?: m.getValue("azimuth")
        return m
    }

    private val TR_KEYS = listOf("azimuth", "dawn", "dusk", "elevation", "moonrise", "moonset", "noon", "sunrise", "sunset", "new_moon",
        "waxing_crescent", "first_quarter", "waxing_gibbous", "full_moon", "waning_gibbous", "last_quarter", "waning_crescent")

    /** Texte je Sprache aus assets/localization/languages (JSON) (Reihenfolge [TR_KEYS]). */
    private val TR: Map<String, Array<String>> = mapOf(
        "bg" to arrayOf("Азимут", "Зора", "Здрач", "Височина", "Лунен изгрев", "Лунен залез", "Пладне", "Изгрев", "Залез", "Новолуние", "Изгряващ полумесец", "Първа четвърт", "Растяща луна", "Пълнолуние", "Намаляваща луна", "Последна четвърт", "Залязващ полумесец"),
        "ca" to arrayOf("Azimut", "Alba", "Capvespre", "Elevació", "Sortida de la lluna", "Posta de lluna", "Migdia solar", "Sortida del sol", "Posta del sol", "Lluna nova", "Lluna creixent", "Quart creixent", "Lluna creixent gibosa", "Lluna plena", "Lluna minvant gibosa", "Quart minvant", "Lluna minvant"),
        "cs" to arrayOf("Azimut", "Svítání", "Soumrak", "Výška", "Východ měsíce", "Západ měsíce", "Sluneční poledne", "Východ slunce", "Západ slunce", "Nov", "Dorůstající srpek", "První čtvrt", "Dorůstající Měsíc", "Úplněk", "Couvající Měsíc", "Poslední čtvrt", "Ubývající srpek"),
        "da" to arrayOf("Azimut", "Daggry", "Skumring", "Højde", "Måneopgang", "Månenedgang", "Middag", "Solopgang", "Solnedgang", "Nymåne", "Tiltagende halvmåne", "Første kvarter", "Tiltagende måne", "Fuldmåne", "Aftagende måne", "Sidste kvarter", "Aftagende halvmåne"),
        "de" to arrayOf("Azimut", "Morgendämmerung", "Abenddämmerung", "Höhenwinkel", "Mondaufgang", "Monduntergang", "Mittag", "Sonnenaufgang", "Sonnenuntergang", "Neumond", "Zunehmende Sichel", "Erstes Viertel", "Zunehmender Dreiviertelmond", "Vollmond", "Abnehmender Dreiviertelmond", "Letztes Viertel", "Abnehmende Sichel"),
        "el" to arrayOf("Αζιμούθιο", "Αυγή", "Σούρουπο", "Υψόμετρο", "Aνατολή σελήνης", "Δύση σελήνης", "Μεσημέρι", "Ανατολή", "Δύση", "Νέα Σελήνη", "Αύξων Μηνίσκος", "Πρώτο Τέταρτο", "Αύξων Αμφίκυρτος", "Πανσέληνος", "Φθίνων Αμφίκυρτος", "Τελευταίο Τέταρτο", "Φθίνων Μηνίσκος"),
        "en" to arrayOf("Azimuth", "Dawn", "Dusk", "Elevation", "Moonrise", "Moonset", "Solar noon", "Sunrise", "Sunset", "New moon", "Waxing crescent", "First quarter", "Waxing gibbous", "Full moon", "Waning gibbous", "Last quarter", "Waning crescent"),
        "es" to arrayOf("Azimut", "Amanecer", "Anochecer", "Elevación", "Salida de la luna", "Puesta de la luna", "Mediodía solar", "Salida del sol", "Puesta del sol", "Luna nueva", "Luna creciente", "Cuarto creciente", "Luna gibosa creciente", "Luna llena", "Luna gibosa menguante", "Cuarto menguante", "Luna menguante"),
        "et" to arrayOf("Asimuut", "Koidik", "Hämarik", "Kõrgus", "Kuutõus", "Kuuloojang", "Keskpäev", "Päikesetõus", "Päikeseloojang", "Kuu loomine", "Noorkuu", "Esimene veerand", "Kasvav kuu", "Täiskuu", "Kahanev kuu", "Viimane veerand", "Vanakuu"),
        "fa" to arrayOf("جهت", "سحرگاه", "شامگاه", "ارتفاع", "طلوع ماه", "غروب ماه", "ظهر", "طلوع آفتاب", "غروب آفتاب", "ماه نو", "هلال افزاینده", "تربیع اول", "محدب افزاینده", "ماه کامل", "محدب کاهنده", "تربیع سوم", "هلال کاهنده"),
        "fi" to arrayOf("Atsimuutti", "Sarastus", "Hämärä", "Korkeus", "Kuunnousu", "Kuunlasku", "Keskipäivä", "Auringonnousu", "Auringonlasku", "Uusikuu", "Kasvava sirppi", "Ensimmäinen neljännes", "Kasvava kupera", "Täysikuu", "Vähenevä kupera", "Viimeinen neljännes", "Vähenevä sirppi"),
        "fr" to arrayOf("Azimut", "Aube", "Crépuscule", "Élévation", "Lever de lune", "Coucher de lune", "Midi solaire", "Lever du soleil", "Coucher du soleil", "Nouvelle lune", "Premier croissant", "Premier quartier", "Lune gibbeuse croissante", "Pleine lune", "Lune gibbeuse décroissante", "Dernier quartier", "Dernier croissant"),
        "gl" to arrayOf("Acimut", "Amencer", "Luscofusco", "Elevación", "Saída da lúa", "Posta da lúa", "Mediodía solar", "Saída do sol", "Atardecer", "Lúa nova", "Lúa crecente", "Cuarto crecente", "Lúa xibosa crecente", "Lúa chea", "Lúa xibosa minguante", "Cuarto minguante", "Lúa minguante"),
        "he" to arrayOf("אזימוט", "עלות השחר", "בין הערבים", "גובה", "זריחה ירח", "שקיעה ירח", "אמצע היום", "זריחה", "שקיעה", "מולד הירח", "סהר מתמלא", "רבע ראשון", "לקראת מילוא", "ירח מלא", "אחרי מילוא", "רבע אחרון", "סהר מחסיר"),
        "hr" to arrayOf("Azimut", "Zora", "Sumrak", "Visina", "Izlazak mjeseca", "Zalazak mjeseca", "Sunčano podne", "Izlazak sunca", "Zalazak sunca", "Mladi Mjesec", "Rastući polumjesec", "Prva četvrt", "Rastući ispupčeni Mjesec", "Pun Mjesec", "Opadajući ispupčeni Mjesec", "Posljednja četvrt", "Opadajući polumjesec"),
        "hu" to arrayOf("Azimut", "Hajnal", "Szürkület", "Magasság", "Holdkelte", "Holdnyugta", "Dél", "Napkelte", "Napnyugta", "Újhold", "Növekvő sarló", "Első negyed", "Növekvő hold", "Telihold", "Fogyó hold", "Utolsó negyed", "Fogyó sarló"),
        "is" to arrayOf("Áttarhorn", "Dögun", "Rökkur", "Hækkun", "Tunglupprás", "Tunglsetur", "Sólarhádegi", "Sólarupprás", "Sólsetur", "Nýtt tungl", "Sigðmána", "Fyrsta kvartil", "Vaxandi gleiðmána", "Fullt tungl", "Minnkandi gleiðmána", "Síðasta kvartil", "Minnkandi sigðmána"),
        "it" to arrayOf("Azimut", "Aurora", "Crepuscolo", "Elevazione", "Levata", "Calata", "Mezzogiorno", "Alba", "Tramonto", "Luna nuova", "Luna crescente", "Primo quarto", "Luna gibbosa crescente", "Luna piena", "Luna gibbosa calante", "Ultimo quarto", "Luna calante"),
        "ja" to arrayOf("方位角", "明け方", "夕方", "高度", "月の出", "月の入り", "南中", "日の出", "日没", "新月", "三日月", "上弦の月", "十三夜の月", "満月", "十六夜の月", "下弦の月", "有明の月"),
        "ko" to arrayOf("방위각", "새벽녘", "해질녘", "고도", "달돋이", "달넘이", "태양 남중", "해돋이", "해넘이", "신월", "초승달", "상현달", "차오르는 볼록달", "보름달", "기우는 볼록달", "하현달", "그믐달"),
        "lt" to arrayOf("Azimutas", "Aušra", "Prieblanda", "Pakilimas", "Mėnulio kilimas", "Mėnulio leidimasis", "Vidurdienis", "Saulėtekis", "Saulėlydis", "Jaunatis", "Jaunas mėnulis", "Priešpilnis", "Pilnėjantis mėnulis", "Pilnatis", "Dylantis mėnulis", "Delčia", "Senas mėnulis"),
        "lv" to arrayOf("Azimuts", "Rītausma", "Krēsla", "Augstums", "Mēness lēkts", "Mēness riets", "Saules kulminācija", "Saullēkts", "Saulriets", "Jauns mēness", "Augošais sirpis", "Pirmais ceturksnis", "Augošais mēness", "Pilnmēness", "Dilstošais mēness", "Pēdējais ceturksnis", "Dilstošais sirpis"),
        "ms" to arrayOf("Azimut", "Fajar", "Senja", "Ketinggian", "Bulan terbit", "Bulan terbenam", "Tengahari", "Matahari terbit", "Matahari terbenam", "Anak bulan", "Bulan sabit", "Perbani awal", "Bulan bunting pelanduk", "Bulan purnama", "Bulan bincul akhir", "Perbani akhir", "Hilal akhir"),
        "nb" to arrayOf("Azimut", "Daggry", "Skumring", "Elevasjon", "Måneoppgang", "Månenedgang", "Middag", "Soloppgang", "Solnedgang", "Nymåne", "Voksende månesigd", "Første kvarter", "Voksende måne", "Fullmåne", "Minkende måne", "Siste kvarter", "Minkende månesigd"),
        "nl" to arrayOf("Azimut", "Dageraad", "Schemer", "Hoogte", "Maanopkomst", "Maanondergang", "Middaguur", "Zonsopkomst", "Zonsondergang", "Nieuwe maan", "Wassende maansikkel", "Eerste kwartier", "Wassende maan", "Volle maan", "Afnemende maan", "Laatste kwartier", "Afnemende maansikkel"),
        "nn" to arrayOf("Asimut", "Daggry", "Skumring", "Høgde", "Måneoppgang", "Månenedgang", "Middag", "Soloppgang", "Solnedgang", "Nymåne", "Veksande månesigd", "Første kvarter", "Veksande måne", "Fullmåne", "Minkande måne", "Siste kvarter", "Minkande månesigd"),
        "pl" to arrayOf("Azymut", "Świt", "Zmierzch", "Wysokość", "Wschód księżyca", "Zachód księżyca", "Górowanie", "Wschód", "Zachód", "Nów", "Sierp przybywający", "Pierwsza kwadra", "Garb przybywający", "Pełnia", "Garb ubywający", "Ostatnia kwadra", "Sierp ubywający"),
        "pt-BR" to arrayOf("Azimute", "Amanhecer", "Anoitecer", "Elevação", "Nascer da lua", "Pôr da lua", "Meio dia solar", "Nascer do sol", "Pôr do sol", "Lua nova", "Lua crescente", "Quarto crescente", "Lua crescente gibosa", "Lua cheia", "Lua minguante gibosa", "Quarto minguante", "Lua minguante"),
        "pt" to arrayOf("Azimute", "Amanhecer", "Anoitecer", "Elevação", "Nascer da lua", "Pôr da lua", "Meio dia", "Nascer do sol", "Pôr do sol", "Lua nova", "Lua crescente", "Quarto crescente", "Lua crescente gibosa", "Lua cheia", "Lua minguante gibosa", "Quarto minguante", "Lua minguante"),
        "ro" to arrayOf("Azimut", "Zori", "Amurg", "Elevație", "Răsărit lunii", "Apus lunii", "Zenit", "Răsărit", "Apus", "Lună nouă", "Lună crescătoare", "Primul pătrar", "Lună gibboasă crescătoare", "Lună plină", "Lună gibboasă descrescătoare", "Ultimul pătrar", "Lună descrescătoare"),
        "rs" to arrayOf("Azimut", "Zora", "Sumrak", "Visina", "Izlazak meseca", "Zalazak meseca", "Sunčano podne", "Izlazak sunca", "Zalazak sunca", "Mlad mesec", "Rastući polumesec", "Prva četvrt", "Rastući ispupčeni Mesec", "Pun mesec", "Opadajući ispupčeni Mesec", "Poslednja četvrt", "Opadajući polumesec"),
        "ru" to arrayOf("Азимут", "Рассвет", "Сумерки", "Высота", "Восход луны", "Закат луны", "Зенит", "Восход", "Закат", "Новолуние", "Растущий серп", "Первая четверть", "Растущая Луна", "Полнолуние", "Убывающая Луна", "Последняя четверть", "Убывающий серп"),
        "sk" to arrayOf("Azimut", "Úsvit", "Súmrak", "Výška", "Východ mesiaca", "Západ mesiaca", "Slnečné poludnie", "Východ slnka", "Západ slnka", "Nov", "Dorastajúci kosáčik", "Prvá štvrť", "Dorastajúci Mesiac", "Spln", "Cúvajúci Mesiac", "Posledná štvrť", "Cúvajúci kosáčik"),
        "sl" to arrayOf("Azimut", "Zora", "Mrak", "Višina", "Lunin vzhod", "Lunin zahod", "Sončno poldne", "Sončni vzhod", "Sončni zahod", "Mlaj", "Rastoči srp", "Prvi krajec", "Rastoča luna", "Ščip", "Upadajoča luna", "Zadnji krajec", "Upadajoči srp"),
        "sv" to arrayOf("Azimut", "Gryning", "Skymning", "Elevation", "Månuppgång", "Månnedgång", "Middag", "Soluppgång", "Solnedgång", "Nymåne", "Tilltagande månskära", "Första kvarteret", "Tilltagande måne", "Fullmåne", "Avtagande måne", "Sista kvarteret", "Avtagande månskära"),
        "tr" to arrayOf("Güney Açısı", "Şafak", "Alacakaranlık", "Yükseklik", "Ayın doğuşu", "Ayın batışı", "Öğle", "Gündoğumu", "Günbatımı", "Yeni ay", "Büyüyen hilal", "İlk dördün", "Büyüyen şişkin ay", "Dolunay", "Küçülen şişkin ay", "Son dördün", "Küçülen hilal"),
        "uk" to arrayOf("Азимут", "Світанок", "Сутінки", "Висота", "Схід місяця", "Захід місяця", "Зеніт", "Схід", "Захід", "Молодик", "Зростаючий серп", "Перша чверть", "Зростаючий Місяць", "Повний Місяць", "Спадаючий Місяць", "Остання чверть", "Старий Місяць"),
        "ur" to arrayOf("سمت الراسی", "سویرا", "شام", "بلندی", "طلوع قمر", "غروب قمر", "دوپہر", "طلوع آفتاب", "غروب آفتاب", "نیا چاند", "بڑھتا ہوا ہلال", "پہلا چوتھائی", "بڑھتا ہوا محدب", "بدر", "گھٹتا ہوا محدب", "تیسرا چوتھائی", "گھٹتا ہوا ہلال"),
        "zh-Hans" to arrayOf("方位角", "拂晓", "傍晚", "仰角", "月出", "月落", "日中", "日出", "日落", "新月", "蛾眉月", "上弦月", "盈凸月", "满月", "亏凸月", "下弦月", "残月"),
        "zh-Hant" to arrayOf("方位", "黎明", "黃昏", "仰角", "月出", "月落", "日正當中", "日昇", "日落", "新月", "蛾眉月", "上弦月", "盈凸月", "滿月", "虧凸月", "下弦月", "殘月"),
    )

    /** I18N.tr: Sprache, sonst Sprachteil vor „-“, sonst Englisch; leere Übersetzung → Englisch. */
    fun tr(lang: String, key: String): String {
        val i = TR_KEYS.indexOf(key)
        val t = TR[lang] ?: TR[lang.split('-').first()] ?: TR.getValue("en")
        return t.getOrNull(i)?.ifEmpty { null } ?: TR.getValue("en")[i]
    }

    fun language(cfg: JSONObject): String =
        cfg.optString("language").ifEmpty { null }?.takeIf { TR.containsKey(it) } ?: I18n.lang.ifEmpty { "en" }

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        if (card.has("latitude") != card.has("longitude")) return null
        return CardView(p, card)
    }

    /** Ohne latitude in der Karte: zone.home als Ersatz für den Standort, falls get_config noch keinen geliefert hat. */
    fun watched(card: JSONObject): Set<String> = if (card.has("latitude")) emptySet() else setOf("zone.home")

    /** Zeilen wie flex justify-content: space-around (gleicher Rand um jedes Element). */
    @SuppressLint("ViewConstructor")
    class AroundRow(ctx: Context) : ViewGroup(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            var hh = 0
            for (i in 0 until childCount) { val c = getChildAt(i); c.measure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)); hh = max(hh, c.measuredHeight) }
            setMeasuredDimension(MeasureSpec.getSize(w), hh)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l
            val used = (0 until childCount).sumOf { getChildAt(it).measuredWidth }
            val gap = max(0, w - used).toFloat() / max(1, childCount)
            var x = gap / 2
            for (i in 0 until childCount) { val c = getChildAt(i); c.layout(x.toInt(), 0, x.toInt() + c.measuredWidth, c.measuredHeight); x += c.measuredWidth + gap }
        }
    }

    @SuppressLint("ViewConstructor")
    class CardView(private val p: Panel, private val cfg: JSONObject) : LinearLayout(p.act) {
        private val em = 14f
        private val graph = Graph(context)
        private val title = TextView(context)
        private val header = LinearLayout(context).apply { orientation = VERTICAL }
        private val footer = LinearLayout(context).apply { orientation = VERTICAL }
        private val tick = Runnable { refresh() }
        private val periodMs = (if (cfg.has("refresh_period")) cfg.optDouble("refresh_period", 20.0) else 20.0) * 1000

        init {
            orientation = VERTICAL
            background = cardBg(context)
            val pad = context.dpf(em * 0.5f).toInt()
            setPadding(pad, pad, pad, pad)
            cfg.optString("title").ifEmpty { null }?.let { t ->
                title.text = t; title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, em * 1.5f); title.setTextColor(C.TEXT)
                val m = context.dpf(em * 1.5f).toInt()
                addView(title, LayoutParams(MATCH, WRAP).apply { setMargins(m, m, m, m) })
            }
            addView(header, LayoutParams(MATCH, WRAP))
            if (cfg.optBoolean("graph", true)) addView(graph, LayoutParams(MATCH, WRAP).apply { topMargin = context.dpf(em).toInt(); bottomMargin = context.dpf(em).toInt() })
            addView(footer, LayoutParams(MATCH, WRAP))
            for (id in watched(cfg)) p.bind(id) { refresh() }
            if (watched(cfg).isEmpty()) refresh()
            addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = refresh()
                override fun onViewDetachedFromWindow(v: View) { removeCallbacks(tick) }
            })
        }

        private fun location(): DoubleArray? {
            if (cfg.has("latitude")) return doubleArrayOf(cfg.optDouble("latitude"), cfg.optDouble("longitude"), cfg.optDouble("elevation", Registry.elevation ?: 0.0))
            val lat = Registry.latitude; val lon = Registry.longitude
            if (lat != null && lon != null) return doubleArrayOf(lat, lon, if (cfg.has("elevation")) cfg.optDouble("elevation") else Registry.elevation ?: 0.0)
            val z = p.state("zone.home") ?: return null
            val la = z.attrs.optDouble("latitude", Double.NaN); val lo = z.attrs.optDouble("longitude", Double.NaN)
            if (la.isNaN() || lo.isNaN()) return null
            return doubleArrayOf(la, lo, cfg.optDouble("elevation", 0.0))
        }

        fun refresh() {
            removeCallbacks(tick)
            val loc = location() ?: return
            val zone = cfg.optString("time_zone").ifEmpty { null }?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: HaTime.serverZone()
            val now = cfg.optString("now").ifEmpty { null }?.let { HaTime.parseMs(it)?.toDouble() } ?: System.currentTimeMillis().toDouble()
            val calc = Calc(cfg, loc[0], loc[1], loc[2], zone, now)
            val d = runCatching { calc.compute() }.getOrNull() ?: return
            val dark = if (cfg.has("dark_mode")) cfg.optBoolean("dark_mode") else Theme.dark
            graph.set(cfg, d, calc.southernFlip, dark)
            buildTexts(d, calc.southernFlip)
            if (periodMs > 0 && isAttachedToWindow) postDelayed(tick, periodMs.toLong())
        }

        private fun buildTexts(d: Data, flip: Boolean) {
            val lang = language(cfg)
            val loc = Locale.forLanguageTag(lang)
            val f = fields(cfg)
            val displayZone = cfg.optString("time_zone").ifEmpty { null }?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: HaTime.zone()
            val h24 = I18n.is24(cfg.opt("time_format")?.toString()?.ifEmpty { null } ?: I18n.timeFormat, loc) { I18n.is24() }
            val fmt = DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm a", loc).withZone(displayZone)
            val nf = java.text.NumberFormat.getInstance(loc).apply { maximumFractionDigits = 3 }

            fun valueText(v: Any?, deg: Boolean): CharSequence = when (v) {
                null -> "-"
                is Long -> {
                    val s = fmt.format(Instant.ofEpochMilli(v))
                    val m = Regex("(.*?)(\\d{1,2}[:.]\\d{2})(.*)").find(s)
                    if (m == null) s else SpannableStringBuilder().apply {
                        fun small(t: String) { if (t.isNotEmpty()) { val st = length; append(t); setSpan(RelativeSizeSpan(0.7f), st, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } }
                        small(m.groupValues[1]); append(m.groupValues[2]); small(m.groupValues[3])
                    }
                }
                is Double -> nf.format(v) + if (deg) "°" else ""
                else -> v.toString()
            }
            fun field(key: String, values: List<CharSequence>, scale: Float): View = LinearLayout(context).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(TextView(context).apply { text = tr(lang, key); setTextColor(C.DIM); setTextSize(TypedValue.COMPLEX_UNIT_DIP, em * scale); gravity = Gravity.CENTER })
                for (v in values) addView(TextView(context).apply {
                    text = v; setTextColor(C.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_DIP, em * scale * 1.2f); gravity = Gravity.CENTER
                    includeFontPadding = false
                    val pad = (context.dpf(em * scale * 1.2f) * 0.05f).toInt(); setPadding(0, pad, 0, pad)
                })
            }
            fun time(ms: Double?): Any? = ms?.toLong()
            fun row(parent: LinearLayout, items: List<View>, scale: Float = 1f) {
                if (items.isEmpty()) return
                val r = AroundRow(context)
                items.forEach { r.addView(it) }
                parent.addView(r, LayoutParams(MATCH, WRAP).apply { topMargin = context.dpf(em * scale).toInt(); bottomMargin = -context.dpf(em * scale * 0.3f).toInt() })
            }
            header.removeAllViews(); footer.removeAllViews()
            // Kopf: Sonnenauf-/-untergang (Schrift 1,2em)
            val rise = if (f["sunrise"] == true) field("sunrise", listOf(valueText(time(d.times.sunrise), false)), 1.2f) else null
            val set = if (f["sunset"] == true) field("sunset", listOf(valueText(time(d.times.sunset), false)), 1.2f) else null
            row(header, listOfNotNull(if (flip) set else rise, if (flip) rise else set), 1.2f)
            // Fuß: Dämmerung/Mittag, Azimut/Höhe, Mond
            val dawn = if (f["dawn"] == true) field("dawn", listOf(valueText(time(d.times.dawn), false)), 1f) else null
            val dusk = if (f["dusk"] == true) field("dusk", listOf(valueText(time(d.times.dusk), false)), 1f) else null
            val noon = if (f["noon"] == true) field("noon", listOf(valueText(d.times.noon.toLong(), false)), 1f) else null
            row(footer, listOfNotNull(if (flip) dusk else dawn, noon, if (flip) dawn else dusk))
            fun pair(sunOn: Boolean, moonOn: Boolean, sun: Double, moon: Double): List<CharSequence> {
                val both = sunOn && moonOn
                return listOfNotNull(if (sunOn) (if (both) "☉ " else "") + valueText(sun, true) else null,
                    if (moonOn) (if (both) "☽ " else "") + valueText(moon, true) else null)
            }
            val azOn = f["sun_azimuth"] == true || f["moon_azimuth"] == true
            val elOn = f["sun_elevation"] == true || f["moon_elevation"] == true
            row(footer, listOfNotNull(
                if (azOn) field("azimuth", pair(f["sun_azimuth"] == true, f["moon_azimuth"] == true, d.sunAzimuth, d.moonAzimuth), 1f) else null,
                if (elOn) field("elevation", pair(f["sun_elevation"] == true, f["moon_elevation"] == true, d.sunElevation, d.moonElevation), 1f) else null))
            val mrise = if (f["moonrise"] == true) field("moonrise", listOf(valueText(time(d.moonrise), false)), 1f) else null
            val mset = if (f["moonset"] == true) field("moonset", listOf(valueText(time(d.moonset), false)), 1f) else null
            val phase = if (f["moon_phase"] == true) MOON_PHASES[d.moonPhase]?.let { (state, icon) ->
                LinearLayout(context).apply {
                    orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    addView(IconView(context, 28, false).apply { set("mdi:$icon", C.PRIMARY, false); setTextColor(C.PRIMARY); rotation = d.phaseRotation.toFloat() },
                        LayoutParams(context.dpi(28), context.dpi(28)))
                    addView(TextView(context).apply { text = tr(lang, state); setTextColor(C.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_DIP, em); gravity = Gravity.CENTER })
                }
            } else null
            row(footer, listOfNotNull(if (flip) mset else mrise, phase, if (flip) mrise else mset))
            footer.setPadding(0, 0, 0, if (footer.childCount > 0) context.dpf(em).toInt() else 0)
        }
    }

    /** Grafik im 550×150-Raster, Breite der Karte. */
    @SuppressLint("ViewConstructor")
    class Graph(ctx: Context) : View(ctx) {
        private var d: Data? = null
        private var flip = false
        private var dark = false
        private var showSun = true
        private var showMoon = true
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun set(cfg: JSONObject, data: Data, southernFlip: Boolean, darkMode: Boolean) {
            d = data; flip = southernFlip; dark = darkMode
            showSun = cfg.optBoolean("sun", true); showMoon = cfg.optBoolean("moon", true)
            invalidate()
        }

        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            setMeasuredDimension(width, Math.round(width * 150f / 550f))
        }

        private fun hsl(h: Double, s: Double, l: Double): Int =
            android.graphics.Color.HSVToColor(FloatArray(3).also {
                // HSL → HSV
                val ss = s / 100; val ll = l / 100
                val v = ll + ss * min(ll, 1 - ll)
                it[0] = (((h % 360) + 360) % 360).toFloat(); it[1] = (if (v == 0.0) 0.0 else 2 * (1 - ll / v)).toFloat(); it[2] = v.toFloat()
            })

        override fun onDraw(c: Canvas) {
            val d = d ?: return
            val s = width / 550f
            c.save(); c.scale(s, s)
            val lines = if (dark) 0xFF464646.toInt() else 0xFFD7D7D7.toInt()
            paint.strokeWidth = 1f
            fun flipX() { if (flip) { c.translate(550f, 0f); c.scale(-1f, 1f) } }
            if (showSun) {
                c.save(); flipX()
                paint.style = Paint.Style.STROKE; paint.color = lines
                c.drawLine(d.sunriseX.toFloat(), 3f, d.sunriseX.toFloat(), 72f, paint)
                c.drawLine(d.sunsetX.toFloat(), 3f, d.sunsetX.toFloat(), 72f, paint)
                c.restore()
            }
            c.save()
            c.translate(0f, d.offsetY.toFloat()); flipX()
            val curve = Curve(d.scaleY)
            val cp = curve.path()
            val hy = d.horizonY.toFloat(); val sx = d.sunX.toFloat()
            if (showSun) {
                paint.style = Paint.Style.STROKE; paint.color = lines
                c.drawPath(cp, paint)
                // Nacht (unter dem Horizont, über der Kurve) links der Sonne
                c.save()
                c.clipPath(Path(cp).apply { lineTo(545f, 0f); lineTo(0f, 0f); close() })
                paint.style = Paint.Style.FILL_AND_STROKE; paint.color = 0xFF393B78.toInt()
                if (sx > 5f) c.drawRect(5f, hy, sx, 150f, paint)
                c.restore()
                // Tag (über dem Horizont, unter der Kurve) ab Sonnenaufgang
                c.save()
                c.clipPath(Path(cp).apply { close() })
                paint.color = 0xFF8EBEEB.toInt()
                val rx = d.sunriseX.toFloat()
                if (sx > rx) c.drawRect(rx, 0f, sx, hy, paint)
                c.restore()
            }
            paint.style = Paint.Style.STROKE; paint.color = lines
            c.drawLine(5f, hy, 545f, hy, paint)
            c.drawPath(Path().apply { moveTo(535f, hy - 5); lineTo(545f, hy); lineTo(535f, hy + 5) }, paint)
            if (showSun) {
                paint.style = Paint.Style.FILL
                paint.color = hsl(44 - d.hueReduce, 93 - d.satReduce, 67 - d.lightReduce)
                c.drawCircle(sx, d.sunY.toFloat(), SUN_RADIUS.toFloat(), paint)
            }
            c.restore()
            if (showMoon) drawMoon(c, d)
            c.restore()
        }

        private fun drawMoon(c: Canvas, d: Data) {
            val x = d.moonX.toFloat(); val y = d.moonY.toFloat(); val r = MOON_RADIUS.toFloat()
            val sign = if (dark) 1 else -1
            val moonColor = hsl(52.0, (if (dark) 80.0 else 77.0) - d.moonSatReduce, (if (dark) 74.0 else 57.0) - d.moonLightReduce * sign)
            val shadow = if (dark) 0xFF272727.toInt() else 0xFFEEEEEE.toInt()
            c.save()
            c.rotate(d.zenithAngle.toFloat(), x, y)
            paint.style = Paint.Style.FILL
            paint.color = shadow
            c.drawCircle(x, y, r, paint)
            // beleuchteter Teil: obere Halbscheibe + halbe Ellipse (ry = |0,5 − Anteil| · 2r) unten (zunehmend voll) oder oben
            val k = (abs(0.5 - d.moonFraction) * 2 * r).toFloat()
            val lit = Path().apply {
                moveTo(x - r, y)
                arcTo(RectF(x - r, y - r, x + r, y + r), 180f, 180f, false)
                arcTo(RectF(x - r, y - k, x + r, y + k), 0f, if (d.moonFraction > 0.5) 180f else -180f, false)
                close()
            }
            c.save()
            c.clipPath(Path().apply { addCircle(x, y, r, Path.Direction.CW) })
            paint.color = moonColor
            c.drawPath(lit, paint)
            c.restore()
            c.restore()
            // Flecken
            c.save()
            c.rotate(d.parallacticAngle.toFloat(), x, y)
            paint.color = android.graphics.Color.argb(26, 170, 170, 170)
            val small = r / 5; val big = r / 4; val huge = r / 3
            c.drawCircle(x - big, y - 1.5f * big, huge, paint)
            c.drawCircle(x + 1.5f * big, y - 2 * big, big, paint)
            c.drawCircle(x - big, y + big, big, paint)
            c.drawCircle(x + big * 2, y, small, paint)
            c.restore()
        }
    }
}
