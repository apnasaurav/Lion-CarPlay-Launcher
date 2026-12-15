package com.liondrive.launcher

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.liondrive.launcher.PrefsManager.AppSlot

/**
 * Safe activity discovery and launching helper tailored for Maruti/HCN/AutoChips Android 9
 * head units: tries exact component class names, falls back to enabled && exported activities,
 * catches SecurityException / ActivityNotFoundException safely, and surfaces com.hcn.* / com.autochips.* apps.
 */
object AppLauncherHelper {

    data class AppEntry(
        val label: String,
        val packageName: String,
        val activityName: String,
        val icon: Drawable
    )

    private const val MEDIA_PACKAGE = "com.hcn.AutoMediaPlayer"
    private const val BLUETOOTH_PACKAGE = "com.autochips.bluetooth"
    private const val GOOGLE_MAPS = "com.google.android.apps.maps"
    private const val WAZE = "com.waze"
    private const val OEM_CARPLAY = "com.hcn.carplayapp"
    private const val CARPLAY_DEVICES = "com.hcn.carplayapp.activity.CarplayAppDevicesActivity"
    private const val OEM_ANDROID_AUTO = "com.autochips.aautoapp"

    // Manual choices only. A launchable app is not evidence of an active projection session.
    private val CARPLAY_PACKAGES = listOf(
        OEM_CARPLAY,
        "com.zjinnova.zlink",
        "com.zjinnova.zlink5",
        "cn.carlink",
        "com.carletter.car",
        "com.suding.speedplay"
    )

    private val ANDROID_AUTO_PACKAGES = listOf(
        OEM_ANDROID_AUTO,
        "com.google.android.projection.gearhead",
        "com.zjinnova.zlink",
        "com.zjinnova.zlink5",
        "cn.carlink"
    )

    fun loadLaunchableApps(
        context: Context,
        excludeSelf: Boolean = true,
        forSlot: AppSlot? = null
    ): List<AppEntry> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val selfPackage = context.packageName
        val seenPackages = HashSet<String>()
        val entries = ArrayList<AppEntry>(resolveInfos.size + 16)

        for (info in resolveInfos) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (excludeSelf && pkg == selfPackage) continue
            if (!isAccessible(context, activityInfo)) continue
            if (!seenPackages.add(pkg)) continue

            val label = info.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: pkg
            entries.add(
                AppEntry(
                    label = label,
                    packageName = pkg,
                    activityName = activityInfo.name,
                    icon = info.loadIcon(pm)
                )
            )
        }

        // Also include com.hcn.* and com.autochips.* system packages with enabled & exported activities
        val installedPackages: List<PackageInfo> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(PackageManager.GET_ACTIVITIES)
            }
        } catch (_: SecurityException) {
            emptyList()
        }

        for (pkgInfo in installedPackages) {
            val pkg = pkgInfo.packageName ?: continue
            if (excludeSelf && pkg == selfPackage) continue
            if (!isOemPackage(pkg)) continue
            if (seenPackages.contains(pkg)) continue

            val targets = oemPickerActivities(context, pkgInfo)
            if (targets.isEmpty() || (targets.size > 1 && forSlot?.isProjection != true)) continue
            val appInfo = pkgInfo.applicationInfo ?: continue
            val label = pm.getApplicationLabel(appInfo).toString().trim()
                .ifEmpty { pkg }
            val icon = try {
                pm.getApplicationIcon(appInfo)
            } catch (_: Resources.NotFoundException) {
                targets.first().loadIcon(pm)
            }
            seenPackages.add(pkg)
            for (target in targets) {
                val title = if (targets.size == 1) label else "$label (${target.name.removePrefix("$pkg.")})"
                entries.add(AppEntry(title, pkg, target.name, icon))
            }
        }

        entries.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        return entries
    }

    fun getAppLabel(context: Context, packageName: String?): String? {
        if (packageName.isNullOrBlank()) return null
        return try {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun launchPackageSafe(
        context: Context,
        packageName: String,
        excludeClassKeywords: List<String> = emptyList(),
        preferClassKeywords: List<String> = emptyList()
    ): Boolean {
        if (excludeClassKeywords.isEmpty() && preferClassKeywords.isEmpty()) {
            val launchIntent = launcherIntent(context, packageName)
            if (launchIntent != null && tryStartActivity(context, launchIntent)) return true
        }

        val pkgInfo = getPackageInfoWithActivities(context, packageName) ?: return false
        val candidate = findFirstExportedActivity(pkgInfo, excludeClassKeywords, preferClassKeywords)
            ?: return false
        return launchComponent(context, packageName, candidate.name)
    }

    private fun componentIntent(packageName: String, className: String): Intent =
        Intent().setClassName(packageName, className)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

    fun launchComponent(context: Context, packageName: String, className: String): Boolean =
        tryStartActivity(context, componentIntent(packageName, className))

    fun launchSlot(
        context: Context,
        prefs: PrefsManager,
        slot: AppSlot,
        onNavPhoneRequired: (() -> Unit)? = null,
        onUnassignedOrMissing: (() -> Unit)? = null
    ) {
        // A package binding cannot distinguish audio from video, or Bluetooth music from pairing.
        val boundPkg = when (slot) {
            AppSlot.MUSIC, AppSlot.BT_MUSIC, AppSlot.MAPS, AppSlot.CARPLAY, AppSlot.ANDROID_AUTO -> null
            AppSlot.VIDEO, AppSlot.BLUETOOTH -> prefs.getBoundPackage(slot)?.takeUnless {
                it == MEDIA_PACKAGE || it == BLUETOOTH_PACKAGE
            }
            else -> prefs.getBoundPackage(slot)
        }

        val launched = if (boundPkg != null) {
            launchPackageSafe(context, boundPkg)
        } else when (slot) {
            AppSlot.MUSIC -> launchComponent(
                context, MEDIA_PACKAGE, "com.hcn.MediaActivity.MusicPlayerUiActivity"
            )
            AppSlot.BT_MUSIC -> launchBtMusic(context)
            AppSlot.CARPLAY, AppSlot.ANDROID_AUTO -> {
                projectionLaunchIntent(context, prefs, slot)?.let { startResolvedActivity(context, it) } == true
            }
            AppSlot.VIDEO -> launchComponent(context, MEDIA_PACKAGE, "com.hcn.MediaActivity.VideoPlayerUiActivity")
            AppSlot.BLUETOOTH -> launchBluetoothDialer(context)
            AppSlot.MAPS -> launchMaps(context, prefs)
            AppSlot.RADIO -> launchRadio(context)
            AppSlot.IMAGES -> launchImages(context)
            AppSlot.DSP -> launchDsp(context)
            AppSlot.COLOR_LED -> launchColorLed(context)
            AppSlot.CAR_SETTINGS -> launchCarSettings(context)
            AppSlot.CONNECTIONS -> launchConnections(context)
        }

        if (!launched) {
            if (slot == AppSlot.MAPS) {
                onNavPhoneRequired?.invoke() ?: Toast.makeText(context, R.string.msg_no_maps, Toast.LENGTH_SHORT).show()
                return
            }
            val unavailable = slot.isProjection && projectionPackages(prefs, slot).any { isInstalled(context, it) }
            val message = when {
                unavailable -> R.string.msg_projection_unavailable
                !slot.isAssignable -> R.string.msg_player_unavailable
                else -> R.string.msg_not_found
            }
            Toast.makeText(context, context.getString(message, slot.displayName), Toast.LENGTH_SHORT).show()
            if (!unavailable) onUnassignedOrMissing?.invoke()
        }
    }

    fun launchHeroMusicPlayer(
        context: Context,
        prefs: PrefsManager,
        onUnassignedOrMissing: (() -> Unit)? = null
    ) {
        launchSlot(
            context = context,
            prefs = prefs,
            slot = if (isA2dpConnected(context)) AppSlot.BT_MUSIC else AppSlot.MUSIC,
            onUnassignedOrMissing = onUnassignedOrMissing
        )
    }

    private fun isA2dpConnected(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return false

        return try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            adapter?.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothAdapter.STATE_CONNECTED
        } catch (_: SecurityException) {
            false
        }
    }

    fun launchNavigation(
        context: Context,
        prefs: PrefsManager,
        destination: String,
        routeLabel: String,
        onMissingDestination: () -> Unit
    ) {
        if (destination.isBlank()) {
            Toast.makeText(
                context,
                context.getString(R.string.msg_nav_not_set, routeLabel),
                Toast.LENGTH_SHORT
            ).show()
            onMissingDestination()
            return
        }

        if (!launchMaps(context, prefs, destination)) {
            Toast.makeText(context, R.string.msg_no_maps, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchRadio(context: Context): Boolean {
        if (launchComponent(context, "com.hcn.autoradio", "com.hcn.autoradio.RadioMain")) {
            return true
        }
        if (launchPackageSafe(context, "com.hcn.autoradio")) return true
        return launchByAppLabel(context, listOf("Radio"))
    }

    private fun projectionPackages(prefs: PrefsManager, slot: AppSlot): List<String> {
        val defaults = when (slot) {
            AppSlot.CARPLAY -> CARPLAY_PACKAGES
            AppSlot.ANDROID_AUTO -> ANDROID_AUTO_PACKAGES
            else -> return emptyList()
        }
        // Never substitute a different bridge for a user's explicit assignment.
        return prefs.getBoundPackage(slot)?.let { listOf(it) } ?: defaults
    }

    internal fun projectionLaunchIntent(context: Context, prefs: PrefsManager, slot: AppSlot): Intent? {
        val selected = prefs.getBoundActivity(slot)
        for (pkg in projectionPackages(prefs, slot)) {
            if (pkg == context.packageName) continue
            val launcher = launcherIntent(context, pkg)?.takeIf { it.component?.packageName == pkg }
            if (selected != null && selected != launcher?.component?.className) {
                val intent = componentIntent(pkg, selected)
                if (canStartActivity(context, intent)) return intent
            }
            if (launcher != null && canStartActivity(context, launcher)) return launcher
            // Rediscover package-only assignments, not a different screen for a blocked selection.
            if (selected != null || !isOemPackage(pkg)) continue
            val info = getPackageInfoWithActivities(context, pkg) ?: continue
            val activity = oemPickerActivities(context, info, projection = true).singleOrNull() ?: continue
            return componentIntent(pkg, activity.name)
        }
        return null
    }

    private fun isOemPackage(pkg: String) = pkg.startsWith("com.hcn.") || pkg.startsWith("com.autochips.")

    private fun oemPickerActivities(
        context: Context,
        info: PackageInfo,
        projection: Boolean = info.packageName == OEM_CARPLAY || info.packageName == OEM_ANDROID_AUTO
    ): List<ActivityInfo> {
        val activities = info.activities ?: return emptyList()
        val pkg = info.packageName
        if (pkg == OEM_CARPLAY && activities.any { it.name == CARPLAY_DEVICES }) {
            return listOfNotNull(accessibleActivity(context, ComponentName(pkg, CARPLAY_DEVICES)))
        }
        // The picker can offer several public screens. Automatic resolution requires just one.
        val accessible = activities.asSequence()
            .filter { it.enabled && it.exported }
            .mapNotNull { accessibleActivity(context, ComponentName(pkg, it.name)) }
        return if (projection) accessible.toList() else accessible.take(1).toList()
    }

    private fun isInstalled(context: Context, pkg: String): Boolean {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: SecurityException) {
            // A denied lookup isn't evidence of a missing app.
            true
        }
    }

    private fun launchImages(context: Context): Boolean {
        if (launchComponent(
                context,
                "com.hcn.gallery",
                "com.hcn.gallery.ui.ImageScanActivity"
            )
        ) return true
        if (launchPackageSafe(context, "com.hcn.gallery")) return true
        if (launchByAppLabel(context, listOf("Images", "Gallery"))) return true

        val galleryIntent = Intent.makeMainSelectorActivity(
            Intent.ACTION_MAIN,
            Intent.CATEGORY_APP_GALLERY
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivity(context, galleryIntent)
    }

    private fun launchDsp(context: Context): Boolean {
        if (launchComponent(context, "com.hcn.autoeq", "com.hcn.autoeq.BlankActivity")) {
            return true
        }
        if (launchComponent(context, "com.hcn.AutoMediaPlayer", "com.hcn.eq.EQMainUI")) {
            return true
        }
        if (launchPackageSafe(context, "com.hcn.autoeq")) return true
        if (launchPackageSafe(context, "com.hcn.eq")) return true

        val eqIntent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, eqIntent)) return true

        return tryStartActivity(
            context,
            Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun launchColorLed(context: Context): Boolean {
        if (launchComponent(
                context,
                "com.hcn.autosetting",
                "com.hcn.autosetting.ui.LedActivity"
            )
        ) return true
        if (launchComponent(
                context,
                "com.hcn.illuminationcolor",
                "com.hcn.illuminationcolor.MainActivity"
            )
        ) return true
        if (launchPackageSafe(context, "com.hcn.illuminationcolor")) return true
        return launchPackageSafe(
            context,
            "com.hcn.autosetting",
            preferClassKeywords = listOf("Led")
        )
    }

    private fun launchMaps(context: Context, prefs: PrefsManager, destination: String? = null): Boolean {
        // StockHome provides no projection connection or navigation contract. Even a saved
        // binding or a matching URI filter must not automatically open a projection app.
        val preferred = prefs.getBoundPackage(AppSlot.MAPS)
        val carPlay = prefs.getBoundPackage(AppSlot.CARPLAY)
        val androidAuto = prefs.getBoundPackage(AppSlot.ANDROID_AUTO)
        val candidates = mutableListOf<Intent>()
        if (destination == null) {
            candidates += launcherIntent(context, GOOGLE_MAPS) ?: Intent()
                .setClassName(GOOGLE_MAPS, "com.google.android.maps.MapsActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launcherIntent(context, WAZE)?.let { candidates.add(it) }
        } else {
            candidates += navigationHandlers(context, "google.navigation:q=${Uri.encode(destination)}")
        }
        val query = if (destination == null) "" else "?q=${Uri.encode(destination)}"
        candidates += navigationHandlers(context, "geo:0,0$query")

        return candidates.sortedByDescending { it.component?.packageName == preferred }.any { intent ->
            val pkg = intent.component?.packageName ?: return@any false
            pkg != context.packageName && pkg != carPlay && pkg != androidAuto &&
                pkg !in CARPLAY_PACKAGES && pkg !in ANDROID_AUTO_PACKAGES &&
                tryStartActivity(context, intent)
        }
    }

    private fun navigationHandlers(context: Context, uri: String): List<Intent> {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val handlers = try {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
        } catch (_: SecurityException) {
            return emptyList()
        }
        return handlers.mapNotNull { result ->
            val info = result.activityInfo ?: return@mapNotNull null
            if (!info.enabled || !info.exported) return@mapNotNull null
            Intent(view).setClassName(info.packageName, info.name)
        }
    }

    private fun launchBluetoothDialer(context: Context): Boolean {
        if (launchComponent(context, BLUETOOTH_PACKAGE, "com.autochips.bluetooth.MainBluetoothActivity")) {
            return true
        }
        return tryStartActivity(
            context,
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun launchBtMusic(context: Context): Boolean {
        val intent = Intent().apply {
            setClassName(BLUETOOTH_PACKAGE, "com.autochips.bluetooth.BtMusicActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivity(context, intent)
    }

    private fun launchCarSettings(context: Context): Boolean {
        if (launchComponent(
                context,
                "com.hcn.autosetting",
                "com.hcn.autosetting.ui.SettingActivity"
            )
        ) return true
        if (launchComponent(
                context,
                "com.hcn.autosetting",
                "com.hcn.autosetting.ui.ScreenConfigActivity"
            )
        ) return true
        if (launchPackageSafe(context, "com.hcn.autosetting")) return true
        return tryStartActivity(
            context,
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun launchConnections(context: Context): Boolean {
        if (tryStartActivity(
                context,
                Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        ) return true
        if (tryStartActivity(
                context,
                Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        ) return true
        return tryStartActivity(
            context,
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun launchByAppLabel(context: Context, targetLabels: List<String>): Boolean {
        val pm = context.packageManager
        val installed = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(PackageManager.GET_ACTIVITIES)
            }
        } catch (_: Exception) {
            emptyList()
        }

        for (target in targetLabels) {
            for (pkgInfo in installed) {
                val appInfo = pkgInfo.applicationInfo ?: continue
                if (pkgInfo.packageName == context.packageName) continue
                val label = pm.getApplicationLabel(appInfo).toString().trim()
                if (label.equals(target, ignoreCase = true)) {
                    val activity = findFirstExportedActivity(pkgInfo) ?: continue
                    if (launchComponent(context, pkgInfo.packageName, activity.name)) return true
                }
            }
        }
        return false
    }

    private fun getPackageInfoWithActivities(context: Context, packageName: String): PackageInfo? {
        return try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun findFirstExportedActivity(
        pkgInfo: PackageInfo,
        excludeClassKeywords: List<String> = emptyList(),
        preferClassKeywords: List<String> = emptyList()
    ): ActivityInfo? {
        val activities = pkgInfo.activities ?: return null
        val eligible = activities.filter { info ->
            info.enabled && info.exported && excludeClassKeywords.none { kw ->
                info.name.contains(kw, ignoreCase = true)
            }
        }
        if (preferClassKeywords.isNotEmpty()) {
            eligible.firstOrNull { info ->
                preferClassKeywords.any { kw -> info.name.contains(kw, ignoreCase = true) }
            }?.let { return it }
        }
        return eligible.firstOrNull()
    }

    private fun launcherIntent(context: Context, packageName: String): Intent? {
        return try {
            context.packageManager.getLaunchIntentForPackage(packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } catch (_: SecurityException) {
            null
        }
    }

    private fun isAccessible(context: Context, info: ActivityInfo): Boolean =
        info.enabled && info.exported && info.applicationInfo?.enabled == true &&
            (info.permission == null || context.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)

    private fun accessibleActivity(context: Context, component: ComponentName): ActivityInfo? {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getActivityInfo(component, 0).takeIf { isAccessible(context, it) }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun canStartActivity(context: Context, intent: Intent): Boolean {
        intent.component?.let { return accessibleActivity(context, it) != null }
        return try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo ?: return false
            isAccessible(context, info)
        } catch (_: SecurityException) {
            false
        }
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean =
        canStartActivity(context, intent) && startResolvedActivity(context, intent)

    private fun startResolvedActivity(context: Context, intent: Intent): Boolean {
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
