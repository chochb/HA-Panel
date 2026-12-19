package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Kachelfunktionen: Schloss, Sauger, Mäher, Alarm

object LockCommandsFeature : FeatureType {
    override val types = setOf("lock-commands")
    override val specs = mapOf(
        "lock-commands" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // canLock/canUnlock (data/lock.ts): gesperrt → Abschließen aus, offen → Aufschließen aus, während Wartens beide aus
            val g = buttons(listOf("mdi:lock" to { call("lock.lock") }, "mdi:lock-open-variant" to { call("lock.unlock") }))
            fun paint() {
                val st = st(); val s = st?.state
                val assumed = st?.attrs?.optBoolean("assumed_state") == true
                val waiting = s in setOf("opening", "unlocking", "locking")
                val canLock = s != null && s != "unavailable" && (assumed || (s != "locked" && !waiting))
                val canUnlock = s != null && s != "unavailable" && (assumed || (s != "unlocked" && !waiting))
                (g as? android.view.ViewGroup)?.let { vg -> vg.getChildAt(0)?.let { setDisabled(it, !canLock) }; vg.getChildAt(1)?.let { setDisabled(it, !canUnlock) } }
            }
            p.bind(id, own) { paint() }
            g
    } }
}

object LockOpenDoorFeature : FeatureType {
    override val types = setOf("lock-open-door")
    override val specs = mapOf(
        "lock-open-door" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            HaUi.group(ctx, listOf(HaUi.button(ctx, null, I18n.s(R.string.open_door)) { call("lock.open") }))
    } }
}

object VacuumCommandsFeature : FeatureType {
    override val types = setOf("vacuum-commands")
    override val specs = mapOf(
        "vacuum-commands" to """["commands"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val cmds = cfgList("commands") ?: listOf("start_pause", "stop", "return_home")
            val views = cmds.mapNotNull { c ->
                when (c) {
                    "start_pause" -> HaUi.button(ctx, "mdi:play") { call(if (st()?.state == "cleaning") "vacuum.pause" else "vacuum.start") }.also { b ->
                        p.bind(id, own) { b.text = Mdi.glyph(if (st()?.state == "cleaning") "mdi:pause" else "mdi:play") }
                    }
                    "stop" -> HaUi.button(ctx, "mdi:stop") { call("vacuum.stop") }
                    "clean_spot" -> HaUi.button(ctx, "mdi:target-variant") { call("vacuum.clean_spot") }
                    "locate" -> HaUi.button(ctx, "mdi:map-marker") { call("vacuum.locate") }
                    "return_home" -> HaUi.button(ctx, "mdi:home-map-marker") { call("vacuum.return_to_base") }
                    else -> null
                }
            }
            HaUi.group(ctx, views)
    } }
}

object VacuumFanSpeedFeature : FeatureType {
    override val types = setOf("vacuum-fan-speed")
    override val specs = mapOf(
        "vacuum-fan-speed" to """["style", "fan_speeds"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.fan_speed), "fan_speed_list", { a().optString("fan_speed").ifEmpty { null } }, "fan_speeds", false,
            emptyMap(), emptyMap(), "mdi:fan") { call("vacuum.set_fan_speed", JSONObject().put("fan_speed", it)) }
    } }
}

object LawnMowerCommandsFeature : FeatureType {
    override val types = setOf("lawn-mower-commands")
    override val specs = mapOf(
        "lawn-mower-commands" to """["commands"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val cmds = cfgList("commands") ?: listOf("start_pause", "dock")
            HaUi.group(ctx, cmds.mapNotNull { c ->
                when (c) {
                    "start_pause" -> HaUi.button(ctx, "mdi:play") { call(if (st()?.state == "mowing") "lawn_mower.pause" else "lawn_mower.start_mowing") }.also { b ->
                        p.bind(id, own) { b.text = Mdi.glyph(if (st()?.state == "mowing") "mdi:pause" else "mdi:play"); setDisabled(b, st()?.state in setOf("unavailable", null)) }
                    }
                    // ab 3.3.6b4 wie HA canDock(): angedockt (oder nicht verfügbar) ist „Andocken“ ausgegraut
                    "dock" -> HaUi.button(ctx, "mdi:home-import-outline") { call("lawn_mower.dock") }.also { b ->
                        p.bind(id, own) { setDisabled(b, st()?.state in setOf("docked", "unavailable", null)) }
                    }
                    else -> null
                }
            })
    } }
}

object AlarmModesFeature : FeatureType {
    override val types = setOf("alarm-modes")
    override val specs = mapOf(
        "alarm-modes" to """["modes"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val modes = cfgList("modes") ?: listOf("armed_home", "armed_away", "disarmed")
            HaSegmented(ctx).also { seg ->
                p.bind(id, own) {
                    seg.set(modes.mapNotNull { m -> ALARM[m]?.let { Triple(m, it.first, Registry.translateState(id, m, "") ?: if (I18n.de) it.second else m) } }, st()?.state,
                        { m -> StateColor.stateColor(id, EntityState(m, a())) ?: col() }) { m -> ALARM[m]?.let { call("alarm_control_panel.${it.third}") } }
                }
            }
    } }
}
