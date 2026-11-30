package com.mwmods.wardio.tools

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import com.mwmods.wardio.ui.activities.ExternalPlayerActivity

/**
 * Closes the whole app for good, and does it by itself after a period of nothing happening.
 *
 * Two ways in:
 *  - [quit]: the X button of the player notification / media controls, the task being swiped
 *    away from Recents while nothing plays.
 *  - the idle timer: [IDLE_TIMEOUT_MS] (3 minutes) with no music playing AND no touch or key
 *    press on any of the app's screens. Any of those resets it, so using the app (browsing,
 *    searching, settings) never gets it closed under the user's fingers.
 *
 * "Closing for good" means: the session is saved, the player and notification are taken down,
 * every screen is finished and removed from Recents, and the process ends.
 *
 * It only ever acts on the main thread. It is installed once from [com.mwmods.wardio.WardioApplication].
 */
object AppExit {
    /** Nothing playing and nobody touching the app for this long: the app closes. */
    const val IDLE_TIMEOUT_MS = 3 * 60 * 1000L

    private const val CHECK_INTERVAL_MS = 5_000L

    // Time given to the service to take the notification and the widget state down before the
    // process ends.
    private const val KILL_DELAY_MS = 700L

    private val handler = Handler(Looper.getMainLooper())

    private var installed = false
    private var exiting = false
    private var appRef: Application? = null

    // SystemClock.elapsedRealtime() of the last moment something was going on.
    @Volatile
    private var lastActiveAt = SystemClock.elapsedRealtime()

    // Screens of the app that are alive (created, not destroyed yet).
    private val activities = ArrayList<Activity>()

    // The "Open with" popup plays through its own player that PlaybackManager knows nothing
    // about: while it is open the app is not idle.
    private var externalPlayersAlive = 0

    fun install(app: Application) {
        if (installed) return
        installed = true
        appRef = app
        lastActiveAt = SystemClock.elapsedRealtime()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                activities.add(activity)
                if (activity is ExternalPlayerActivity) externalPlayersAlive++
                markActive()
                // Counts every touch / key press on this screen as "someone is using the app".
                val window = activity.window
                val current = window.callback
                if (current != null && current !is ActivityWatcher) {
                    window.callback = ActivityWatcher(current)
                }
            }

            override fun onActivityResumed(activity: Activity) = markActive()

            override fun onActivityDestroyed(activity: Activity) {
                activities.remove(activity)
                if (activity is ExternalPlayerActivity && externalPlayersAlive > 0) externalPlayersAlive--
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        })
        handler.postDelayed(idleCheck, CHECK_INTERVAL_MS)
    }

    /** Something is going on (touch, key press, a screen came back): restarts the idle countdown. */
    fun markActive() {
        lastActiveAt = SystemClock.elapsedRealtime()
    }

    private fun isBusy(): Boolean {
        if (externalPlayersAlive > 0) return true
        // peekInstance(): never creates PlaybackManager (which would also start and bind the
        // service) just to find out that nothing is playing.
        return PlaybackManager.peekInstance()?.isPlaying == true
    }

    private val idleCheck = object : Runnable {
        override fun run() {
            if (exiting) return
            val now = SystemClock.elapsedRealtime()
            if (isBusy()) lastActiveAt = now
            val idleFor = now - lastActiveAt
            if (idleFor >= IDLE_TIMEOUT_MS) {
                PlaybackLog.log("AppExit: idle for ${idleFor / 1000}s, nothing playing -> closing the app")
                quit()
            } else {
                handler.postDelayed(this, CHECK_INTERVAL_MS)
            }
        }
    }

    /**
     * Closes the app completely. The service (when there is one) saves the session and takes its
     * notification down first and then calls [exitNow]; with no service it goes straight there.
     */
    fun quit() {
        if (exiting) return
        val pm = PlaybackManager.peekInstance()
        if (pm != null && pm.quitService()) return
        exitNow()
    }

    /** Finishes every screen, removes the notification and ends the process. Main thread only. */
    fun exitNow() {
        if (exiting) return
        exiting = true
        handler.removeCallbacks(idleCheck)
        for (activity in activities.toList()) {
            try { activity.finishAndRemoveTask() } catch (_: Exception) { }
        }
        // The process is about to end, so no notification of the app may stay behind (a dead
        // process cannot answer its buttons).
        try {
            appRef?.getSystemService(NotificationManager::class.java)?.cancelAll()
        } catch (_: Exception) { }
        handler.postDelayed({ Process.killProcess(Process.myPid()) }, KILL_DELAY_MS)
    }

    /** Passes everything through to the screen's own callback, noting that someone is using it. */
    private class ActivityWatcher(private val base: Window.Callback) : Window.Callback by base {
        override fun dispatchTouchEvent(event: MotionEvent?): Boolean {
            markActive()
            return base.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
            markActive()
            return base.dispatchKeyEvent(event)
        }
    }
}
