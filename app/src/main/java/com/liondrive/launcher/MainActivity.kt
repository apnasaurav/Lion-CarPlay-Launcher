package com.liondrive.launcher

import android.Manifest
import android.animation.ValueAnimator
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.KeyEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.viewpager2.widget.ViewPager2
import com.liondrive.launcher.databinding.ActivityMainBinding
import com.liondrive.launcher.databinding.SlideHeroBinding
import com.liondrive.launcher.databinding.SlideMediaHubBinding
import com.liondrive.launcher.databinding.SlideVehicleHubBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Primary 3-slide automotive HOME launcher activity:
 * - Slide 1: Radial 270° Canvas speedometer, 275x148 low-poly Lion, 86sp clock, detailed weather
 * - Slide 2: Media, FM Radio, Apple CarPlay, Android Auto & Entertainment Dock
 * - Slide 3: Canvas MiniMapRadarView, Bluetooth, BT Music & Vehicle Controls
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager
    private lateinit var weatherService: WeatherService
    private lateinit var gpsController: GpsSpeedController

    private var heroBinding: SlideHeroBinding? = null
    private var mediaHubBinding: SlideMediaHubBinding? = null
    private var vehicleHubBinding: SlideVehicleHubBinding? = null

    private var isAudioPlaying = false
    private var lastPlayPauseClickMs = -PLAY_PAUSE_DEBOUNCE_MS
    private var pagesResumed = false
    private var trackLabel: String? = null

    private var speedDecayAnimator: ValueAnimator? = null
    private var currentDisplayedSpeedKmh: Float = 0f
    private var latestTelemetry: GpsSpeedController.Telemetry? = null
    private var lastCoordinates: Pair<Double, Double>? = null
    private var lastManualWeatherTapMs = 0L
    private var hasPromptedPermission = false
    private var locationPermissionPending = false
    private var overlayExplanation: AlertDialog? = null
    private var networkCallbackRegistered = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat12 = SimpleDateFormat("h:mm", Locale.US)
    private val timeFormat24 = SimpleDateFormat("HH:mm", Locale.US)
    private val stripTimeFormat12 = SimpleDateFormat("h:mm a", Locale.US)
    private val amPmFormat = SimpleDateFormat("a", Locale.US)
    private val dateFormat = SimpleDateFormat("EEEE, dd MMM yyyy", Locale.ENGLISH)

    private val weatherPeriodicRunnable = object : Runnable {
        override fun run() {
            val coords = lastCoordinates ?: gpsController.getBestKnownCoordinates()
            if (coords != null) {
                fetchWeather(coords.first, coords.second, force = false)
            }
            mainHandler.postDelayed(this, WeatherService.REFRESH_INTERVAL_MS)
        }
    }

    private val timeAndBtReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateClock()
            updateConnectivityStrip()
        }
    }

    private val mediaBroadcastReceiver = MediaControlHelper.createMediaBroadcastReceiver { playing ->
        if (playing != null) isAudioPlaying = playing
        updateLiveMediaAndRadioState()
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            mainHandler.post { updateConnectivityStrip() }
        }

        override fun onLost(network: Network) {
            mainHandler.post { updateConnectivityStrip() }
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            mainHandler.post { updateConnectivityStrip() }
        }
    }

    private val overlaySettings = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val message = if (Settings.canDrawOverlays(this)) R.string.overlay_enabled else R.string.overlay_skipped
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        locationPermissionPending = false
        val fineGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (fineGranted) {
            gpsController.start()
        } else {
            renderTelemetry(defaultSearchingTelemetry(GpsSpeedController.GpsState.PERMISSION_REQUIRED))
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) explainOverlayAccessOnce()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemUiHelper.enableImmersiveSticky(this)

        prefs = PrefsManager(this)
        // Session state is only a cold-start hint. Thereafter only controls and explicit events win.
        isAudioPlaying = savedInstanceState?.getBoolean(STATE_AUDIO_PLAYING)
            ?: MediaControlHelper.queryMediaState(this).isPlaying
        weatherService = WeatherService(this, prefs)
        gpsController = GpsSpeedController(this) { telemetry ->
            latestTelemetry = telemetry
            renderTelemetry(telemetry)
            if (telemetry.latitude != null && telemetry.longitude != null) {
                lastCoordinates = telemetry.latitude to telemetry.longitude
                if (weatherService.shouldRefresh()) {
                    fetchWeather(telemetry.latitude, telemetry.longitude, force = false)
                }
            }
        }

        setupBackHandling()
        setupViewPager()
        requestGpsPermissionIfNeeded()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            SystemUiHelper.enableImmersiveSticky(this)
        }
    }

    override fun onStart() {
        super.onStart()
        val systemFilter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            timeAndBtReceiver,
            systemFilter,
            ContextCompat.RECEIVER_EXPORTED
        )
        MediaControlHelper.registerMediaBroadcasts(this, mediaBroadcastReceiver)

        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        } catch (_: Exception) {
            networkCallbackRegistered = false
        }
    }

    override fun onResume() {
        super.onResume()
        binding.viewPager.setCurrentItem(MainPagerAdapter.PAGE_HERO, false)
        SystemUiHelper.enableImmersiveSticky(this)
        updateClock()
        updateConnectivityStrip()
        renderWeather(weatherService.getCachedSnapshot())
        refreshCustomSlotLabels()
        refreshRouteChipLabels()
        pagesResumed = true
        updateLiveMediaAndRadioState()
        gpsController.start()
        heroBinding?.ivLion?.setPageActive(binding.viewPager.currentItem == MainPagerAdapter.PAGE_HERO)

        val coords = lastCoordinates ?: gpsController.getBestKnownCoordinates()
        if (coords != null) {
            lastCoordinates = coords
            if (weatherService.shouldRefresh()) {
                fetchWeather(coords.first, coords.second, force = false)
            }
        }

        mainHandler.removeCallbacks(weatherPeriodicRunnable)
        mainHandler.postDelayed(weatherPeriodicRunnable, WeatherService.REFRESH_INTERVAL_MS)
    }

    override fun onPostResume() {
        super.onPostResume()
        explainOverlayAccessOnce()
    }

    private fun explainOverlayAccessOnce() {
        if (isFinishing || isDestroyed || locationPermissionPending || intent.action == Intent.ACTION_ALL_APPS) return
        if (prefs.hasExplainedOverlayAccess() || Settings.canDrawOverlays(this)) return
        overlayExplanation = AlertDialog.Builder(this)
            .setTitle(R.string.overlay_title)
            .setMessage(R.string.overlay_explanation)
            .setNegativeButton(R.string.overlay_not_now, null)
            .setPositiveButton(R.string.overlay_open_settings) { _, _ ->
                val settings = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", packageName, null))
                try {
                    overlaySettings.launch(settings)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.overlay_unavailable, Toast.LENGTH_LONG).show()
                } catch (_: SecurityException) {
                    Toast.makeText(this, R.string.overlay_unavailable, Toast.LENGTH_LONG).show()
                }
            }
            .setOnDismissListener { overlayExplanation = null }
            .show()
        prefs.markOverlayAccessExplained()
    }

    override fun onPause() {
        super.onPause()
        gpsController.stop()
        cancelSpeedDecayAnimator()
        heroBinding?.ivLion?.setPageActive(false)
        pagesResumed = false
        mediaHubBinding?.s2AudioWave?.setPlaying(false)
        mainHandler.removeCallbacks(weatherPeriodicRunnable)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_AUDIO_PLAYING, isAudioPlaying)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(timeAndBtReceiver)
        } catch (_: IllegalArgumentException) {
        }
        try {
            unregisterReceiver(mediaBroadcastReceiver)
        } catch (_: IllegalArgumentException) {
        }
        if (networkCallbackRegistered) {
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(networkCallback)
            } catch (_: Exception) {
            } finally {
                networkCallbackRegistered = false
            }
        }
    }

    override fun onDestroy() {
        overlayExplanation?.dismiss()
        super.onDestroy()
        gpsController.stop()
        cancelSpeedDecayAnimator()
        mainHandler.removeCallbacksAndMessages(null)
        weatherService.shutdown()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        binding.viewPager.setCurrentItem(MainPagerAdapter.PAGE_HERO, false)
        if (intent?.action == Intent.ACTION_ALL_APPS) openSettings()
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.viewPager.currentItem != MainPagerAdapter.PAGE_HERO) {
                    binding.viewPager.setCurrentItem(MainPagerAdapter.PAGE_HERO, true)
                }
            }
        })
    }

    private fun setupViewPager() {
        val adapter = MainPagerAdapter(
            onHeroCreated = { hero ->
                heroBinding = hero
                setupHeroInteractions(hero)
                updateClock()
                updateConnectivityStrip()
                renderWeather(weatherService.getCachedSnapshot())
                renderTelemetry(latestTelemetry ?: defaultSearchingTelemetry())
            },
            onMediaHubCreated = { mediaHub ->
                mediaHubBinding = mediaHub
                setupMediaHubInteractions(mediaHub)
                updateClock()
                updateConnectivityStrip()
                renderWeather(weatherService.getCachedSnapshot())
                refreshCustomSlotLabels()
                updateLiveMediaAndRadioState()
            },
            onVehicleHubCreated = { vehicleHub ->
                vehicleHubBinding = vehicleHub
                setupVehicleHubInteractions(vehicleHub)
                updateClock()
                updateConnectivityStrip()
                renderWeather(weatherService.getCachedSnapshot())
                refreshCustomSlotLabels()
                refreshRouteChipLabels()
                latestTelemetry?.let { renderTelemetry(it) }
            }
        )

        binding.viewPager.isSaveFromParentEnabled = false
        binding.viewPager.adapter = adapter
        binding.viewPager.offscreenPageLimit = 2
        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updatePageIndicator(position)
            }
        })

        binding.dotSlide1.setOnClickListener {
            binding.viewPager.setCurrentItem(MainPagerAdapter.PAGE_HERO, true)
        }
        binding.dotSlide2.setOnClickListener {
            binding.viewPager.setCurrentItem(MainPagerAdapter.PAGE_MEDIA_HUB, true)
        }
        binding.dotSlide3.setOnClickListener {
            binding.viewPager.setCurrentItem(MainPagerAdapter.PAGE_VEHICLE_HUB, true)
        }
        updatePageIndicator(MainPagerAdapter.PAGE_HERO)
    }

    private fun updatePageIndicator(position: Int) {
        heroBinding?.ivLion?.setPageActive(position == MainPagerAdapter.PAGE_HERO)
        binding.dotSlide1.setBackgroundResource(
            if (position == MainPagerAdapter.PAGE_HERO) R.drawable.dot_active else R.drawable.dot_inactive
        )
        binding.dotSlide2.setBackgroundResource(
            if (position == MainPagerAdapter.PAGE_MEDIA_HUB) R.drawable.dot_active else R.drawable.dot_inactive
        )
        binding.dotSlide3.setBackgroundResource(
            if (position == MainPagerAdapter.PAGE_VEHICLE_HUB) R.drawable.dot_active else R.drawable.dot_inactive
        )
        if (position == MainPagerAdapter.PAGE_MEDIA_HUB) {
            updateLiveMediaAndRadioState()
        } else {
            mediaHubBinding?.s2AudioWave?.setPlaying(false)
        }
    }

    private fun setupHeroInteractions(hero: SlideHeroBinding) {
        hero.ivLion.effects = hero.lionEffects
        hero.ivLion.setPageActive(binding.viewPager.currentItem == MainPagerAdapter.PAGE_HERO)

        hero.cardClock.setOnClickListener {
            prefs.set24HourFormat(!prefs.is24HourFormat())
            updateClock()
        }

        hero.cardWeather.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastManualWeatherTapMs < 5000L) return@setOnClickListener
            lastManualWeatherTapMs = now
            val coords = lastCoordinates ?: gpsController.getBestKnownCoordinates()
            if (coords != null) {
                fetchWeather(coords.first, coords.second, force = true)
            } else {
                requestGpsPermissionIfNeeded(forcePrompt = true)
            }
        }

        hero.pillGpsStatus.setOnClickListener {
            when {
                !gpsController.hasPermission() -> requestGpsPermissionIfNeeded(forcePrompt = true)
                !gpsController.isGpsEnabled() -> {
                    try {
                        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun setupMediaHubInteractions(s2: SlideMediaHubBinding) {
        // Top row 4 hero cards (Music Player routes BT A2DP -> BtMusicActivity, else AutoMediaPlayer)
        s2.cardS2MusicHero.setOnClickListener {
            AppLauncherHelper.launchHeroMusicPlayer(this, prefs)
        }

        fun sendMediaKey(keyCode: Int, playing: Boolean) {
            isAudioPlaying = playing
            applyPlayPauseVisualState(s2)
            MediaControlHelper.sendMediaKey(this, keyCode)
        }
        s2.btnS2Prev.setOnClickListener {
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, playing = true)
        }
        s2.btnS2PlayPause.setOnClickListener {
            val now = SystemClock.elapsedRealtime()
            if (now - lastPlayPauseClickMs < PLAY_PAUSE_DEBOUNCE_MS) return@setOnClickListener
            lastPlayPauseClickMs = now
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, playing = !isAudioPlaying)
        }
        s2.btnS2Next.setOnClickListener {
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, playing = true)
        }

        bindTile(s2.cardS2Radio, PrefsManager.AppSlot.RADIO)
        bindTile(s2.cardS2Carplay, PrefsManager.AppSlot.CARPLAY)
        bindTile(s2.cardS2AndroidAuto, PrefsManager.AppSlot.ANDROID_AUTO)

        // Bottom row 4 tactile utility cards
        bindTile(s2.cardS2MusicTile, PrefsManager.AppSlot.MUSIC)
        bindTile(s2.cardS2Images, PrefsManager.AppSlot.IMAGES)
        bindTile(s2.cardS2Dsp, PrefsManager.AppSlot.DSP)
        bindTile(s2.cardS2Colorled, PrefsManager.AppSlot.COLOR_LED)
    }

    private fun setupVehicleHubInteractions(s3: SlideVehicleHubBinding) {
        s3.s3MapFrame.clipToOutline = true

        // Top row: Navigation + Bluetooth + BT Music
        bindTile(s3.cardS3Maps, PrefsManager.AppSlot.MAPS)
        s3.btnS3OpenMaps.setOnClickListener {
            launchSlotWithPickerFallback(PrefsManager.AppSlot.MAPS)
        }
        s3.btnS3OpenMaps.setOnLongClickListener {
            openAppPicker(PrefsManager.AppSlot.MAPS)
            true
        }

        s3.chipS3Home.setOnClickListener { handleQuickRouteTap(isHome = true) }
        s3.chipS3Home.setOnLongClickListener {
            openRouteAddressDialog(isHome = true)
            true
        }
        s3.chipS3Work.setOnClickListener { handleQuickRouteTap(isHome = false) }
        s3.chipS3Work.setOnLongClickListener {
            openRouteAddressDialog(isHome = false)
            true
        }

        bindTile(s3.cardS3Bluetooth, PrefsManager.AppSlot.BLUETOOTH)
        bindTile(s3.cardS3BtMusic, PrefsManager.AppSlot.BT_MUSIC)

        // Bottom row: Car Settings, Connections, Video
        bindTile(s3.cardS3CarSettings, PrefsManager.AppSlot.CAR_SETTINGS)
        bindTile(s3.cardS3Connections, PrefsManager.AppSlot.CONNECTIONS)
        bindTile(s3.cardS3Video, PrefsManager.AppSlot.VIDEO)
    }

    private fun handleQuickRouteTap(isHome: Boolean) {
        val savedAddress = if (isHome) prefs.getHomeAddress() else prefs.getWorkAddress()
        if (savedAddress.isBlank()) {
            openRouteAddressDialog(isHome)
            return
        }
        val label = getString(if (isHome) R.string.chip_home else R.string.chip_work)
        AppLauncherHelper.launchNavigation(
            context = this,
            prefs = prefs,
            destination = savedAddress,
            routeLabel = label,
            onMissingDestination = { openRouteAddressDialog(isHome) }
        )
    }

    private fun openRouteAddressDialog(isHome: Boolean) {
        RouteAddressDialog(this, isHome, prefs) {
            refreshRouteChipLabels()
        }.show()
    }

    private fun refreshRouteChipLabels() {
        val s3 = vehicleHubBinding ?: return
        val hasHome = prefs.getHomeAddress().isNotBlank()
        val hasWork = prefs.getWorkAddress().isNotBlank()
        s3.tvS3HomeLabel.setText(if (hasHome) R.string.chip_home_ready else R.string.chip_home_setup)
        s3.tvS3WorkLabel.setText(if (hasWork) R.string.chip_work_ready else R.string.chip_work_setup)
    }

    private fun bindTile(view: View, slot: PrefsManager.AppSlot) {
        view.setOnClickListener { launchSlotWithPickerFallback(slot) }
        if (!slot.isAssignable) return
        view.setOnLongClickListener {
            openAppPicker(slot)
            true
        }
    }

    private fun launchSlotWithPickerFallback(slot: PrefsManager.AppSlot) {
        AppLauncherHelper.launchSlot(
            context = this,
            prefs = prefs,
            slot = slot,
            onNavPhoneRequired = { openNavPhonePrompt() },
            onUnassignedOrMissing = { if (slot.isAssignable) openAppPicker(slot) }
        )
    }

    private fun openNavPhonePrompt() {
        NavPhonePromptDialog(
            context = this,
            onSelectCarPlay = { launchSlotWithPickerFallback(PrefsManager.AppSlot.CARPLAY) },
            onSelectAndroidAuto = { launchSlotWithPickerFallback(PrefsManager.AppSlot.ANDROID_AUTO) }
        ).show()
    }

    private fun openAppPicker(slot: PrefsManager.AppSlot) {
        AppPickerDialog(this, slot, prefs) {
            refreshCustomSlotLabels()
            updateLiveMediaAndRadioState()
        }.show()
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun refreshCustomSlotLabels() {
        fun holdLabel(slot: PrefsManager.AppSlot): String {
            val custom = AppLauncherHelper.getAppLabel(this, prefs.getBoundPackage(slot))
            return if (custom != null) {
                getString(R.string.tile_hold_to_change, custom)
            } else {
                getString(R.string.tile_hold_to_assign)
            }
        }

        fun shortLabel(slot: PrefsManager.AppSlot, defaultRes: Int): String {
            val custom = AppLauncherHelper.getAppLabel(this, prefs.getBoundPackage(slot))
            return custom ?: getString(defaultRes)
        }

        mediaHubBinding?.let { s2 ->
            s2.tvS2RadioSub.text = holdLabel(PrefsManager.AppSlot.RADIO)
            s2.tvS2CarplaySub.text = holdLabel(PrefsManager.AppSlot.CARPLAY)
            s2.tvS2AautoSub.text = holdLabel(PrefsManager.AppSlot.ANDROID_AUTO)
            s2.tvS2ImagesSub.text = shortLabel(PrefsManager.AppSlot.IMAGES, R.string.subtitle_images)
            s2.tvS2DspSub.text = shortLabel(PrefsManager.AppSlot.DSP, R.string.subtitle_dsp)
            s2.tvS2LedSub.text = shortLabel(PrefsManager.AppSlot.COLOR_LED, R.string.subtitle_color_led)
        }

        vehicleHubBinding?.let { s3 ->
            val mapsCustom = AppLauncherHelper.getAppLabel(this, prefs.getBoundPackage(PrefsManager.AppSlot.MAPS))
            s3.tvS3MapsTitle.text = if (mapsCustom != null) {
                "${getString(R.string.header_navigation)} • ${mapsCustom.uppercase(Locale.ENGLISH)}"
            } else {
                getString(R.string.header_navigation)
            }
            s3.tvS3BtSub.text = shortLabel(PrefsManager.AppSlot.BLUETOOTH, R.string.subtitle_bluetooth)
            s3.tvS3CarSettingsSub.text = shortLabel(PrefsManager.AppSlot.CAR_SETTINGS, R.string.subtitle_car_settings)
            s3.tvS3ConnectionsSub.text = shortLabel(PrefsManager.AppSlot.CONNECTIONS, R.string.subtitle_connections)
            s3.tvS3VideoSub.text = shortLabel(PrefsManager.AppSlot.VIDEO, R.string.subtitle_video)
        }
    }

    private fun updateLiveMediaAndRadioState() {
        val s2 = mediaHubBinding ?: return
        val mediaState = MediaControlHelper.queryMediaState(this)
        trackLabel = listOfNotNull(mediaState.title, mediaState.subtitle)
            .joinToString(" • ").ifBlank { null }
        applyPlayPauseVisualState(s2)
        s2.tvS2RadioFreq.text = mediaState.radioFrequency ?: getString(R.string.radio_freq_default)
    }

    private fun applyPlayPauseVisualState(s2: SlideMediaHubBinding) {
        s2.tvS2TrackTitle.text = trackLabel ?: getString(
            if (isAudioPlaying) R.string.media_title_active else R.string.media_title_idle
        )
        s2.tvS2TrackSubtitle.setText(
            if (isAudioPlaying) R.string.media_subtitle_active else R.string.media_subtitle_idle
        )
        s2.btnS2PlayPause.setImageResource(
            if (isAudioPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        s2.s2AudioWave.setPlaying(
            isAudioPlaying && pagesResumed && binding.viewPager.currentItem == MainPagerAdapter.PAGE_MEDIA_HUB
        )
    }

    private fun updateClock() {
        val now = Date()
        val use24h = prefs.is24HourFormat()

        heroBinding?.let { hero ->
            hero.tvTime.text = if (use24h) timeFormat24.format(now) else timeFormat12.format(now)
            if (use24h) {
                hero.tvAmPm.visibility = View.GONE
            } else {
                hero.tvAmPm.visibility = View.VISIBLE
                hero.tvAmPm.text = amPmFormat.format(now).uppercase(Locale.US)
            }
            hero.tvDate.text = dateFormat.format(now).uppercase(Locale.ENGLISH)
        }

        val stripClock = if (use24h) {
            timeFormat24.format(now)
        } else {
            stripTimeFormat12.format(now).uppercase(Locale.US)
        }
        mediaHubBinding?.tvS2Clock?.text = stripClock
        vehicleHubBinding?.tvS3Clock?.text = stripClock
    }

    private fun updateConnectivityStrip() {
        val btEnabled = try {
            val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            btManager?.adapter?.isEnabled == true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }

        val caps = try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            if (network != null) cm.getNetworkCapabilities(network) else null
        } catch (_: Exception) {
            null
        }
        val wifiConnected = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val cellConnected = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true

        val activeTint = ContextCompat.getColor(this, R.color.text_primary)
        val dimTint = ContextCompat.getColor(this, R.color.text_secondary)

        fun applyIcons(btView: ImageView, wifiView: ImageView, signalView: ImageView?) {
            btView.setColorFilter(if (btEnabled) activeTint else dimTint)
            btView.alpha = if (btEnabled) 1f else 0.4f
            wifiView.setColorFilter(if (wifiConnected) activeTint else dimTint)
            wifiView.alpha = if (wifiConnected) 1f else 0.4f
            signalView?.let {
                it.setColorFilter(if (cellConnected || wifiConnected) activeTint else dimTint)
                it.alpha = if (cellConnected) 1f else 0.55f
            }
        }

        heroBinding?.let { applyIcons(it.ivStatusBt, it.ivStatusWifi, null) }
        mediaHubBinding?.let { applyIcons(it.ivS2Bt, it.ivS2Wifi, it.ivS2Signal) }
        vehicleHubBinding?.let { applyIcons(it.ivS3Bt, it.ivS3Wifi, it.ivS3Signal) }
    }

    private fun fetchWeather(lat: Double, lon: Double, force: Boolean) {
        heroBinding?.tvWeatherSubtitle?.setText(R.string.weather_updating)
        weatherService.fetchWeather(lat, lon, force) { snapshot ->
            renderWeather(snapshot)
        }
    }

    private fun renderWeather(snapshot: WeatherService.WeatherSnapshot?) {
        val hero = heroBinding
        val s2 = mediaHubBinding
        val s3 = vehicleHubBinding

        if (snapshot == null) {
            s2?.tvS2Temp?.setText(R.string.weather_mini_temp_placeholder)
            s3?.tvS3Temp?.setText(R.string.weather_mini_temp_placeholder)
            if (hero != null) {
                hero.tvTemperature.setText(R.string.weather_placeholder_temp)
                hero.tvMiniTemp.setText(R.string.weather_mini_temp_placeholder)
                val status = when {
                    weatherService.isFetching -> R.string.weather_updating
                    lastCoordinates != null -> R.string.weather_unavailable
                    else -> R.string.weather_loading
                }
                hero.tvWeatherSubtitle.setText(status)
                hero.ivWeatherIcon.setImageResource(R.drawable.ic_weather_clear)
                hero.tvWindValue.setText(R.string.value_placeholder)
                hero.tvHumidityValue.setText(R.string.value_placeholder)
                hero.tvUvValue.setText(R.string.value_placeholder)
            }
            return
        }

        val tempRounded = snapshot.temperatureC.roundToInt()
        val tempText = "${tempRounded}°C"
        s2?.tvS2Temp?.text = tempText
        s3?.tvS3Temp?.text = tempText

        if (hero != null) {
            val spannableTemp = SpannableString(tempText).apply {
                val degreeIdx = tempText.indexOf('°')
                if (degreeIdx >= 0) {
                    setSpan(
                        RelativeSizeSpan(0.56f),
                        degreeIdx,
                        tempText.length,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
            hero.tvTemperature.text = spannableTemp
            hero.tvMiniTemp.text = tempText

            val condition = WeatherService.describeWeatherCode(snapshot.weatherCode)
            val locality = snapshot.locality.uppercase(Locale.ENGLISH)
            hero.tvWeatherSubtitle.text = "$condition • $locality"

            hero.ivWeatherIcon.setImageResource(
                WeatherService.iconForWeatherCode(snapshot.weatherCode, snapshot.isDay)
            )

            hero.tvWindValue.text = "${snapshot.windSpeedKmh.roundToInt()} km/h"
            hero.tvHumidityValue.text = "${snapshot.humidityPercent}%"
            hero.tvUvValue.text = snapshot.uvLabel

            val timeViews = listOf(hero.tvForecastTime1, hero.tvForecastTime2, hero.tvForecastTime3)
            val iconViews = listOf(hero.ivForecastIcon1, hero.ivForecastIcon2, hero.ivForecastIcon3)
            val tempViews = listOf(hero.tvForecastTemp1, hero.tvForecastTemp2, hero.tvForecastTemp3)

            for (i in 0 until 3) {
                val slot = snapshot.hourlySlots.getOrNull(i)
                bindForecastSlot(timeViews[i], iconViews[i], tempViews[i], slot)
            }
        }
    }

    private fun bindForecastSlot(
        timeView: TextView,
        iconView: ImageView,
        tempView: TextView,
        slot: WeatherService.HourlyForecastSlot?
    ) {
        if (slot == null) {
            timeView.text = "--:--"
            tempView.text = "--°"
            iconView.setImageResource(R.drawable.ic_weather_clear)
            return
        }
        timeView.text = slot.timeLabel
        tempView.text = "${slot.temperatureC}°"
        iconView.setImageResource(WeatherService.iconForWeatherCode(slot.weatherCode, slot.isDay))
    }

    private fun renderTelemetry(telemetry: GpsSpeedController.Telemetry) {
        val hero = heroBinding
        val s3 = vehicleHubBinding

        if (hero != null) {
            val rawSpeed = telemetry.speedKmh ?: 0
            val numericSpeed = if (rawSpeed < 2) 0 else rawSpeed

            val decaying = speedDecayAnimator?.isRunning == true
            if (telemetry.isStaleDecay && !decaying && currentDisplayedSpeedKmh > 0.5f) {
                animateSpeedDecayToZero(hero, s3)
            } else if (!decaying || telemetry.state == GpsSpeedController.GpsState.LOCKED) {
                cancelSpeedDecayAnimator()
                currentDisplayedSpeedKmh = numericSpeed.toFloat()
                hero.tvSpeed.text = numericSpeed.toString()
                hero.speedGauge.setSpeed(currentDisplayedSpeedKmh)
                hero.ecoBar.setProgress(computeEcoBarRatio(numericSpeed))
                hero.ivLion.setSpeed(numericSpeed)
            }

            val stateRes = when {
                numericSpeed == 0 -> R.string.state_parked
                numericSpeed <= LionMotionView.SPRINT_AFTER_KMH -> R.string.state_cruising
                else -> R.string.state_sport
            }
            hero.tvStateBadge.setText(stateRes)

            val driveModeRes = when {
                numericSpeed == 0 -> R.string.drive_mode_eco
                numericSpeed <= LionMotionView.SPRINT_AFTER_KMH -> R.string.drive_mode_cruising
                else -> R.string.drive_mode_sport
            }
            hero.tvDriveModeBadge.setText(driveModeRes)

            hero.tvTripMetrics.text = buildTripMetricsText(
                tripKm = telemetry.tripDistanceKm,
                avgKmh = telemetry.avgSpeedKmh,
                maxKmh = telemetry.maxSpeedKmh
            )

            val compass = telemetry.bearingCardinal ?: "--"
            val locked = telemetry.state == GpsSpeedController.GpsState.LOCKED
            hero.viewGpsDot.setBackgroundResource(if (locked) R.drawable.dot_gps_locked else R.drawable.dot_gps_searching)
            hero.tvGpsStatus.text = when (telemetry.state) {
                GpsSpeedController.GpsState.LOCKED,
                GpsSpeedController.GpsState.SEARCHING -> {
                    val state = getString(if (locked) R.string.gps_locked else R.string.gps_searching)
                    val count = telemetry.satelliteCount
                    val satellites = resources.getQuantityString(R.plurals.satellite_count, count, count)
                    getString(R.string.gps_status, state, satellites, compass)
                }
                GpsSpeedController.GpsState.DISABLED -> getString(R.string.gps_disabled, compass)
                GpsSpeedController.GpsState.PERMISSION_REQUIRED -> getString(R.string.gps_permission_needed)
            }
            hero.tvGpsStatus.setTextColor(ContextCompat.getColor(this, R.color.text_silver_pill))
        }

        if (s3 != null) {
            if (!(speedDecayAnimator?.isRunning == true && (telemetry.speedKmh ?: 0) < 2)) {
                s3.tvS3NavSpeed.text = telemetry.speedKmh?.toString()
                    ?: getString(R.string.speed_placeholder)
            }
            s3.tvS3NavBearing.text = telemetry.bearingText?.let { "▲ $it" }
                ?: getString(R.string.bearing_short_placeholder)
            s3.miniMapRadar.setBearing(telemetry.bearingDegrees)
        }
    }

    private fun animateSpeedDecayToZero(
        hero: SlideHeroBinding,
        s3: SlideVehicleHubBinding?
    ) {
        cancelSpeedDecayAnimator()
        val startSpeed = currentDisplayedSpeedKmh.coerceAtLeast(0f)
        hero.ivLion.setSpeed(0)
        hero.ecoBar.setProgress(computeEcoBarRatio(0), animate = true)
        speedDecayAnimator = ValueAnimator.ofFloat(startSpeed, 0f).apply {
            duration = STALE_DECAY_DURATION_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                val value = (animator.animatedValue as Float).coerceAtLeast(0f)
                currentDisplayedSpeedKmh = value
                val rounded = value.roundToInt()
                hero.tvSpeed.text = rounded.toString()
                hero.speedGauge.setSpeed(value, animate = false)
                s3?.tvS3NavSpeed?.text = rounded.toString()
                if (animator.animatedFraction >= 1f) {
                    speedDecayAnimator = null
                }
            }
            start()
        }
    }

    private fun cancelSpeedDecayAnimator() {
        speedDecayAnimator?.cancel()
        speedDecayAnimator = null
    }

    private fun buildTripMetricsText(tripKm: Double, avgKmh: Int, maxKmh: Int): CharSequence {
        val labelColor = ContextCompat.getColor(this, R.color.text_secondary)
        val valueColor = ContextCompat.getColor(this, R.color.text_primary)
        val tripValue = String.format(Locale.US, "%.1f km", tripKm)
        val avgValue = "$avgKmh km/h"
        val maxValue = "$maxKmh km/h"
        val text = SpannableStringBuilder()
        fun appendMetric(label: String, value: String) {
            text.append(label, ForegroundColorSpan(labelColor), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            val start = text.length
            text.append(value, ForegroundColorSpan(valueColor), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(StyleSpan(Typeface.BOLD), start, text.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        appendMetric("TRIP: ", tripValue)
        appendMetric(" • AVG: ", avgValue)
        appendMetric(" • MAX: ", maxValue)
        return text
    }

    private fun computeEcoBarRatio(speedKmh: Int?): Float {
        if (speedKmh == null || speedKmh <= 3) return 0.22f
        return when {
            speedKmh <= 60 -> 0.30f + ((speedKmh / 60f) * 0.58f)
            speedKmh <= 120 -> 0.88f - (((speedKmh - 60f) / 60f) * 0.38f)
            else -> (0.50f - (((speedKmh - 120f) / 60f) * 0.30f)).coerceAtLeast(0.18f)
        }
    }

    private fun defaultSearchingTelemetry(
        forcedState: GpsSpeedController.GpsState? = null
    ): GpsSpeedController.Telemetry {
        val state = forcedState ?: if (gpsController.hasPermission()) {
            GpsSpeedController.GpsState.SEARCHING
        } else {
            GpsSpeedController.GpsState.PERMISSION_REQUIRED
        }
        return GpsSpeedController.Telemetry(
            state = state,
            speedKmh = null,
            bearingDegrees = 0f,
            bearingCardinal = null,
            bearingText = null,
            satelliteCount = 0,
            tripDistanceKm = 0.0,
            avgSpeedKmh = 0,
            maxSpeedKmh = 0,
            latitude = null,
            longitude = null
        )
    }

    private fun requestGpsPermissionIfNeeded(forcePrompt: Boolean = false) {
        if (gpsController.hasPermission()) return
        if (hasPromptedPermission && !forcePrompt) return

        if (forcePrompt && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) && hasPromptedPermission) {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)
            )
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }

        hasPromptedPermission = true
        locationPermissionPending = true
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    companion object {
        private const val PLAY_PAUSE_DEBOUNCE_MS = 600L
        private const val STATE_AUDIO_PLAYING = "audio_playing"
        private const val STALE_DECAY_DURATION_MS = 600L
    }
}
