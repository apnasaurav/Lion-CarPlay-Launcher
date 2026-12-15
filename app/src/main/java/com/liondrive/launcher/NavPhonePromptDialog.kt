package com.liondrive.launcher

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.Window
import com.liondrive.launcher.PrefsManager.AppSlot
import com.liondrive.launcher.databinding.DialogNavPhonePromptBinding

class NavPhonePromptDialog(
    context: Context,
    private val onSelectCarPlay: () -> Unit,
    private val onSelectAndroidAuto: () -> Unit
) : Dialog(context, R.style.Theme_LionDrive_Dialog) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val binding = DialogNavPhonePromptBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val width = (context.resources.displayMetrics.widthPixels * 0.56).toInt()
        window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)

        val prefs = PrefsManager(context)
        fun bindChoice(button: View, slot: AppSlot, onSelect: () -> Unit) {
            if (AppLauncherHelper.projectionLaunchIntent(context, prefs, slot) == null) {
                button.isEnabled = false
                button.alpha = 0.45f
                return
            }
            button.setOnClickListener {
                dismiss()
                onSelect()
            }
        }
        bindChoice(binding.btnNavCarplay, AppSlot.CARPLAY, onSelectCarPlay)
        bindChoice(binding.btnNavAndroidAuto, AppSlot.ANDROID_AUTO, onSelectAndroidAuto)
        binding.btnNavDismiss.setOnClickListener { dismiss() }
    }
}
