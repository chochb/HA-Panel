package io.github.chochb.hapanel

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.glassworks.sendspin.SendspinPlayer
import dev.glassworks.sendspin.SsIdentity
import dev.glassworks.sendspin.SsPairingRecord
import dev.glassworks.sendspin.SsStore
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** ab 3.4.11b2: Server-Angabe wie in der Integration – leer (automatisch), host[:port][/pfad] oder ws(s)://… */
internal fun sendspinServer(value: String): Boolean =
    value.isEmpty() || (value.length <= 200 && Regex("(wss?://)?([A-Za-z0-9.\\-]+|\\[[0-9A-Fa-f:.]+\\])(:[0-9]{1,5})?(/[A-Za-z0-9._~/\\-]*)?").matches(value))

/** ab 3.4.11b2: Geheimnisse des Sendspin-Players (Identität, Kopplungs-PSK, Kopplungen) AES-GCM-verschlüsselt mit
 *  einem Schlüssel im Android Keystore. Ohne Keystore (defekte Firmware) null → der Player koppelt nicht. */
internal object SecretBox {
    private const val ALIAS = "hapanel_sendspin"
    private val key: SecretKey? by lazy {
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }.onFailure { AppLog.add("Sendspin: Keystore nicht verfügbar ${it.javaClass.simpleName}") }.getOrNull()
    }
    val available get() = key != null

    fun seal(plain: ByteArray): String? = key?.let { k ->
        runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
            Base64.encodeToString(c.iv + c.doFinal(plain), Base64.NO_WRAP)
        }.getOrNull()
    }

    fun open(sealed: String?): ByteArray? {
        val k = key ?: return null
        val raw = sealed?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } ?: return null
        if (raw.size <= 12) return null
        return runCatching {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, raw, 0, 12)) }
                .doFinal(raw, 12, raw.size - 12)
        }.getOrNull()
    }
}

/** Speicher des Players in eigenen Prefs „sendspin“. Geheimnisse nur verschlüsselt (*_enc); Klartext der Alpha
 *  3.4.11a3 wird beim ersten Lesen übernommen und gelöscht, damit eine bestehende Kopplung erhalten bleibt. */
private class PrefsStore(private val p: SharedPreferences) : SsStore {
    private fun secret(key: String): ByteArray? {
        SecretBox.open(p.getString("${key}_enc", null))?.takeIf { it.size == 32 }?.let { return it }
        if (!SecretBox.available) return null
        val old = p.getString(key, null)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }?.takeIf { it.size == 32 }
        val v = old ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
        val sealed = SecretBox.seal(v) ?: return null
        p.edit().putString("${key}_enc", sealed).remove(key).commit()
        return v
    }

    private val id by lazy { SsIdentity(secret("identity") ?: ByteArray(32).also { SecureRandom().nextBytes(it) }) }
    private val psk by lazy { secret("pairing_psk") }
    override fun identity(): SsIdentity = id
    override fun pairingPsk(): ByteArray = psk ?: ByteArray(32)
    override fun secretsReadable(): Boolean = psk != null

    @Synchronized override fun records(): List<SsPairingRecord> {
        SecretBox.open(p.getString("records_enc", null))?.let { return SsStore.decodeRecords(String(it, Charsets.UTF_8)) }
        val old = p.getString("records", null) ?: return emptyList()
        return SsStore.decodeRecords(old).also { save(it) }
    }
    private fun save(list: List<SsPairingRecord>) {
        val sealed = SecretBox.seal(SsStore.encodeRecords(list).toByteArray(Charsets.UTF_8)) ?: return
        p.edit().putString("records_enc", sealed).remove("records").apply()
    }
    @Synchronized override fun putRecord(r: SsPairingRecord, protectedServerIds: Set<String>) = save(SsStore.merge(records(), r, protectedServerIds))
    @Synchronized override fun removeRecord(serverId: String) = save(records().filter { it.serverId != serverId })
    @Synchronized override fun touchRecord(serverId: String, nowMs: Long) =
        save(records().map { if (it.serverId == serverId) it.copy(lastUsedMs = nowMs) else it })
    override var outputDelayMs: Int
        get() = p.getInt("delay", 0)
        set(v) { p.edit().putInt("delay", v).apply() }
    override var volume: Int
        get() = p.getInt("volume", 25)
        set(v) { p.edit().putInt("volume", v).apply() }
    override var muted: Boolean
        get() = p.getBoolean("muted", false)
        set(v) { p.edit().putBoolean("muted", v).apply() }
    override var lastPlaybackServerId: String?
        get() = p.getString("last_server", null)
        set(v) { p.edit().putString("last_server", v).apply() }
}

/** ab 3.4.11b2: Display als Sendspin-Player für Music Assistant (dev.glassworks:sendspin, MIT; ersetzt den
 *  WebView-Weg aus HA-Panel#108). Gesteuert von der Integration (Register-Antwort „sendspin“ und Auftrag
 *  set_sendspin: enabled, unpaired, server, name); meldet Status, Server und Kopplungs-Token zurück.
 *  Während Assist zuhört oder antwortet, ist die Musik stumm (setDucked). */
internal class PanelSendspin(private val host: MainActivity) {
    private val prefs get() = host.prefs
    private val store by lazy { PrefsStore(host.getSharedPreferences("sendspin", Context.MODE_PRIVATE)) }
    @Volatile private var player: SendspinPlayer? = null
    private var reported: JSONObject? = null
    private val reportNow = Runnable { report() }

    val enabled get() = prefs.getBoolean("sendspin_enabled", false)
    private val server get() = prefs.getString("sendspin_url", "").orEmpty()
    private val unpaired get() = prefs.getBoolean("sendspin_unpaired", false)
    private val name get() = prefs.getString("sendspin_name", null)?.takeIf { it.isNotBlank() } ?: ("HA Panel " + Build.MODEL)

    /** Einstellungen der Integration übernehmen; neu starten nur bei Änderung. */
    fun configure(c: JSONObject) {
        val on = c.optBoolean("enabled", false)
        val srv = c.optString("server", "").trim().takeIf { sendspinServer(it) } ?: ""
        val guest = c.optBoolean("unpaired", false)
        val nm = c.optString("name", "").trim().take(64)
        val changed = on != enabled || srv != server || guest != unpaired || (nm.isNotEmpty() && nm != name) || (on && player == null)
        prefs.edit().putBoolean("sendspin_enabled", on).putString("sendspin_url", srv).putBoolean("sendspin_unpaired", guest)
            .apply { if (nm.isNotEmpty()) putString("sendspin_name", nm) }.apply()
        if (changed) restart()
        reported = null
        scheduleReport(500)
    }

    /** Status für die Einstellungsseite und die Integration, in der Sprache der App. */
    fun statusText(): String {
        val p = player ?: return I18n.s(R.string.sendspin_off)
        val s = p.status
        val srv = s.serverName ?: "Music Assistant"
        return when (s.phase) {
            SendspinPlayer.Phase.CONNECTING, SendspinPlayer.Phase.HANDSHAKE -> I18n.s(R.string.sendspin_connecting)
            SendspinPlayer.Phase.CLOSED -> I18n.s(R.string.sendspin_searching)
            SendspinPlayer.Phase.HELD -> I18n.s(R.string.sendspin_waiting, srv)
            SendspinPlayer.Phase.PAIRING -> I18n.s(R.string.sendspin_pairing, srv)
            SendspinPlayer.Phase.READY -> I18n.s(R.string.sendspin_ready, srv)
            SendspinPlayer.Phase.PLAYING -> I18n.s(R.string.sendspin_playing, srv)
        }
    }

    fun close() {
        host.handler.removeCallbacks(reportNow)
        val old = player ?: return
        player = null
        Thread({ runCatching { old.stop("disabled") } }, "sendspin-stop").start()
        SettingsUi.update()
    }

    fun restart() {
        close()
        if (!enabled || SafeMode.active(host)) { scheduleReport(0); return }
        val srv = server.ifEmpty { SendspinPlayer.AUTO }
        val flacOn = prefs.getBoolean("sendspin_flac", true)
        val guest = unpaired
        val haUrl = prefs.getString("url", null)
        player = runCatching {
            SendspinPlayer(
                host.applicationContext, store,
                SendspinPlayer.Identity(name, Hardware.modelId, Build.MANUFACTURER, "HA Panel ${BuildConfigLite.VERSION}"),
                object : SendspinPlayer.Settings {
                    override val server = srv
                    override val flac = flacOn
                    override val unpairedAccess = guest
                },
                homeAssistantUrl = { haUrl },
                onStatusChanged = { host.handler.post { SettingsUi.update(); scheduleReport(1000) } },
            ).also { it.start(); AppLog.add("Sendspin: Start (${if (srv == SendspinPlayer.AUTO) "automatisch" else srv})") }
        }.onFailure { AppLog.add("Sendspin: Start fehlgeschlagen ${it.javaClass.simpleName}") }.getOrNull()
        updateVoice()
        scheduleReport(500)
    }

    fun updateVoice() {
        val duck = Voice.state == Voice.State.STREAM || Voice.state == Voice.State.WAIT || voicePlaybackActive()
        player?.setDucked(duck)
    }

    private fun scheduleReport(delayMs: Long) {
        host.handler.removeCallbacks(reportNow)
        host.handler.postDelayed(reportNow, delayMs)
    }

    /** An die Integration: nur bei Änderung. Das Token ist ein Geheimnis: nie loggen. Ältere Integration lehnt ab. */
    private fun report() {
        val p = player
        val st = JSONObject().put("status", statusText()).put("server", p?.status?.serverName ?: "")
            .put("token", if (p != null && !unpaired && p.pairingReady) p.pairingToken() else "")
        if (st.toString() == reported?.toString()) return
        if (host.reportSendspin(st)) reported = st
    }
}
