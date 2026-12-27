package com.odiousapps.btremote

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.media.MediaBrowserService
import android.util.Log
import android.view.KeyEvent

/**
 * A player that can be woken by a media key while it has no media session, so the remote
 * can control it even after it's been closed or another app has played audio since.
 */
data class PreferredPlayer(
    val packageName: String,
    val label: String,
    // A manifest MEDIA_BUTTON receiver, which Android itself uses to wake a player
    val receiver: ComponentName?,
    // A media browser or Media3 session service, which Android uses to resume playback
    val service: ComponentName?,
) {

    /** Hands [keyCode] to this player; must be called on the main thread. */
    fun send(context: Context, keyCode: Int) {
        val service = service ?: return broadcast(context, keyCode)
        Log.i(TAG, "connecting to $service for ${KeyEvent.keyCodeToString(keyCode)}")
        lateinit var browser: MediaBrowser
        browser = MediaBrowser(context, service, object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                val controller = MediaController(context, browser.sessionToken)
                keyEvents(keyCode).forEach { controller.dispatchMediaButtonEvent(it) }
                // Stay bound long enough for the player to start up and go foreground
                Handler(Looper.getMainLooper()).postDelayed({ browser.disconnect() }, DISCONNECT_DELAY_MS)
            }

            override fun onConnectionFailed() {
                Log.w(TAG, "$service refused the connection")
                broadcast(context, keyCode)
            }
        }, null)
        browser.connect()
    }

    private fun broadcast(context: Context, keyCode: Int) {
        val receiver = receiver ?: return
        Log.i(TAG, "sending ${KeyEvent.keyCodeToString(keyCode)} to $receiver")
        keyEvents(keyCode).forEach {
            context.sendBroadcast(
                Intent(Intent.ACTION_MEDIA_BUTTON)
                    .setComponent(receiver)
                    .putExtra(Intent.EXTRA_KEY_EVENT, it)
                    // A player that's been force stopped still needs to wake up
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            )
        }
    }

    private fun keyEvents(keyCode: Int): List<KeyEvent> {
        val now = SystemClock.uptimeMillis()
        return listOf(
            KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0),
            KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0),
        )
    }

    companion object {
        private const val TAG = "BTRemote"
        private const val DISCONNECT_DELAY_MS = 10_000L

        // Media3's services also accept the older MediaBrowser connection
        private val SERVICE_ACTIONS = listOf(
            MediaBrowserService.SERVICE_INTERFACE,
            "androidx.media3.session.MediaSessionService",
            "androidx.media3.session.MediaLibraryService",
        )

        /** Every installed app the remote can wake, by label. */
        fun all(context: Context): List<PreferredPlayer> {
            val pm = context.packageManager
            val receivers = pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
                .associate { it.activityInfo.packageName to ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
            val services = SERVICE_ACTIONS.asSequence()
                .flatMap { pm.queryIntentServices(Intent(it), 0) }
                .map { it.serviceInfo }
                .filter { it.exported }
                .distinctBy { it.packageName }
                .associate { it.packageName to ComponentName(it.packageName, it.name) }
            return (receivers.keys + services.keys)
                // Leaves out system parts like Bluetooth's own browser service
                .filter { it != context.packageName && pm.getLaunchIntentForPackage(it) != null }
                .map { pkg -> PreferredPlayer(pkg, label(pm, pkg), receivers[pkg], services[pkg]) }
                .sortedBy { it.label.lowercase() }
        }

        fun find(context: Context, packageName: String): PreferredPlayer? =
            all(context).firstOrNull { it.packageName == packageName }

        private fun label(pm: PackageManager, pkg: String): String =
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }
}
