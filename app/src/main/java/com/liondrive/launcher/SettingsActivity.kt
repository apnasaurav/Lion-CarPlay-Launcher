package com.liondrive.launcher

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.liondrive.launcher.databinding.ActivitySettingsBinding
import com.liondrive.launcher.databinding.ItemBindingRowBinding

/**
 * Automotive Launcher Settings screen to configure Home/Work navigation routes,
 * 12h/24h clock format, default Home app, and Slide 2 OEM custom app bindings.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemUiHelper.enableImmersiveSticky(this)

        prefs = PrefsManager(this)

        binding.btnSettingsBack.setOnClickListener { finish() }

        binding.etHomeAddress.setText(prefs.getHomeAddress())
        binding.etWorkAddress.setText(prefs.getWorkAddress())
        binding.btnSaveRoutes.setOnClickListener {
            prefs.setHomeAddress(binding.etHomeAddress.text?.toString().orEmpty())
            prefs.setWorkAddress(binding.etWorkAddress.text?.toString().orEmpty())
            Toast.makeText(this, R.string.settings_routes_saved, Toast.LENGTH_SHORT).show()
        }

        binding.switch24h.isChecked = prefs.is24HourFormat()
        binding.rowToggle24h.setOnClickListener {
            val next = !prefs.is24HourFormat()
            prefs.set24HourFormat(next)
            binding.switch24h.isChecked = next
        }

        binding.rowDefaultLauncher.setOnClickListener {
            val homeIntent = Intent(Settings.ACTION_HOME_SETTINGS)
            try {
                startActivity(homeIntent)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Exception) {
                }
            }
        }

        populateBindings()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SystemUiHelper.enableImmersiveSticky(this)
    }

    private fun populateBindings() {
        binding.bindingsContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)

        for (slot in PrefsManager.AppSlot.values()) {
            if (!slot.isAssignable) continue
            val rowBinding = ItemBindingRowBinding.inflate(inflater, binding.bindingsContainer, false)
            rowBinding.tvBindingSlot.text = slot.displayName

            val pkg = prefs.getBoundPackage(slot)
            val label = AppLauncherHelper.getAppLabel(this, pkg)
            rowBinding.tvBindingApp.text = when {
                label != null -> "$label ($pkg)"
                pkg != null -> pkg
                else -> getString(R.string.settings_unassigned)
            }

            rowBinding.root.setOnClickListener {
                AppPickerDialog(this, slot, prefs) {
                    populateBindings()
                }.show()
            }

            binding.bindingsContainer.addView(rowBinding.root)
        }
    }
}
