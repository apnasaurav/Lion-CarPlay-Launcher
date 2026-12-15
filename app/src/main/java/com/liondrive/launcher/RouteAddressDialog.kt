package com.liondrive.launcher

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Toast
import com.liondrive.launcher.databinding.DialogRouteAddressBinding

/**
 * Automotive dark-mode dialog for saving or clearing Home / Work navigation destinations
 * directly from Slide 2's quick-route buttons.
 */
class RouteAddressDialog(
    context: Context,
    private val isHome: Boolean,
    private val prefs: PrefsManager,
    private val onSaved: (String) -> Unit
) : Dialog(context, R.style.Theme_LionDrive_Dialog) {

    private lateinit var binding: DialogRouteAddressBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogRouteAddressBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val width = (context.resources.displayMetrics.widthPixels * 0.56).toInt()
        window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)

        val routeLabel = context.getString(if (isHome) R.string.chip_home else R.string.chip_work)
        val existing = if (isHome) prefs.getHomeAddress() else prefs.getWorkAddress()

        binding.tvRouteDialogTitle.text = context.getString(R.string.route_dialog_title, routeLabel)
        binding.etRouteAddress.setText(existing)
        binding.etRouteAddress.setSelection(existing.length)
        binding.btnRouteClear.visibility = if (existing.isNotBlank()) View.VISIBLE else View.GONE

        binding.btnRouteCancel.setOnClickListener { dismiss() }

        binding.btnRouteClear.setOnClickListener {
            if (isHome) prefs.setHomeAddress("") else prefs.setWorkAddress("")
            Toast.makeText(
                context,
                context.getString(R.string.route_cleared_for, routeLabel),
                Toast.LENGTH_SHORT
            ).show()
            onSaved("")
            dismiss()
        }

        binding.btnRouteSave.setOnClickListener {
            val entered = binding.etRouteAddress.text?.toString().orEmpty().trim()
            if (isHome) prefs.setHomeAddress(entered) else prefs.setWorkAddress(entered)
            if (entered.isNotBlank()) {
                Toast.makeText(
                    context,
                    context.getString(R.string.route_saved_for, routeLabel),
                    Toast.LENGTH_SHORT
                ).show()
            }
            onSaved(entered)
            dismiss()
        }
    }
}
