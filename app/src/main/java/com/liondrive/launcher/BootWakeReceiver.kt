package com.liondrive.launcher

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import android.util.Log

class BootWakeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        // MainActivity uses credential-protected preferences. Wait for BOOT_COMPLETED.
        if (action == Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        if (action != Intent.ACTION_BOOT_COMPLETED && action !in LEGACY_WAKE_ACTIONS) return
        val appContext = context.applicationContext
        if (action == Intent.ACTION_BOOT_COMPLETED) {
            launchIfDefaultHome(appContext)
            return
        }

        // Allow the head unit to restore its services, but never launch twice for one wake.
        val pendingResult = goAsync() ?: return
        val posted = Handler(Looper.getMainLooper()).postDelayed({
            try {
                launchIfDefaultHome(appContext)
            } finally {
                pendingResult.finish()
            }
        }, WAKE_DELAY_MS)
        if (!posted) {
            pendingResult.finish()
            Log.w(TAG, "Could not schedule launcher wake")
        }
    }

    private fun launchIfDefaultHome(context: Context) {
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !Settings.canDrawOverlays(context)) {
            Log.i(TAG, "Leaving Home startup to Android's background launch policy")
            return
        }
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        try {
            val preferred = context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            if (preferred?.activityInfo?.packageName != context.packageName) return
            home.setClass(context, MainActivity::class.java)
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            context.startActivity(home)
        } catch (error: ActivityNotFoundException) {
            Log.w(TAG, "Home activity unavailable at wake", error)
        } catch (error: SecurityException) {
            Log.w(TAG, "Android did not allow Home startup", error)
        }
    }

    private companion object {
        const val TAG = "BootWakeReceiver"
        const val WAKE_DELAY_MS = 1500L
        val LEGACY_WAKE_ACTIONS = setOf(
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
            "com.autochips.quickboot.POWERON"
        )
    }
}
