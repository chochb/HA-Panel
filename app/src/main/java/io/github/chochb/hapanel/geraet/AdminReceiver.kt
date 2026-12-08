package io.github.chochb.hapanel

import android.app.admin.DeviceAdminReceiver

/**
 * ab 2.50b2 (#15): Geräteadministrator nur für „force-lock“. Darf die App nicht goToSleep rufen (NSPanel Pro 120 Gen1),
 * schaltet DevicePolicyManager.lockNow() das Display sofort ab – ohne die 10 s Mindest-Timeout ab der letzten Berührung.
 * Aktiv setzt es die Integration per adb (dpm set-active-admin); vor der Deinstallation gibt die App es per Broadcast
 * io.github.chochb.hapanel.ADMIN_OFF selbst ab (dpm remove-active-admin geht nur bei Test-Apps).
 */
class AdminReceiver : DeviceAdminReceiver() {
    companion object {
        fun component(ctx: android.content.Context) = android.content.ComponentName(ctx, AdminReceiver::class.java)

        fun active(ctx: android.content.Context): Boolean = runCatching {
            (ctx.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager)
                .isAdminActive(component(ctx))
        }.getOrDefault(false)
    }
}
