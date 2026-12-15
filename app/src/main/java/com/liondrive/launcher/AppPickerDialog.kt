package com.liondrive.launcher

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.liondrive.launcher.databinding.DialogAppPickerBinding
import com.liondrive.launcher.databinding.ItemAppPickerBinding
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Automotive dark-mode App Picker Dialog for long-press binding on Slide 2 tiles
 * (CarPlay/Zlink, Android Auto/CarLink, Music/Radio, Maps, BT Phone, Audio EQ/DSP).
 */
class AppPickerDialog(
    context: Context,
    private val slot: PrefsManager.AppSlot,
    private val prefs: PrefsManager,
    private val executor: ExecutorService = Executors.newSingleThreadExecutor(),
    private val onSlotUpdated: () -> Unit
) : Dialog(context, R.style.Theme_LionDrive_Dialog) {

    private lateinit var binding: DialogAppPickerBinding
    private val mainHandler = Handler(Looper.getMainLooper())
    private var allApps: List<AppLauncherHelper.AppEntry> = emptyList()
    private lateinit var adapter: PickerAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogAppPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val width = (context.resources.displayMetrics.widthPixels * 0.62).toInt()
        window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)

        binding.tvPickerTitle.text = context.getString(R.string.picker_title, slot.displayName)
        val hasBound = !prefs.getBoundPackage(slot).isNullOrBlank()
        binding.btnPickerClear.visibility = if (hasBound) View.VISIBLE else View.GONE

        adapter = PickerAdapter { app ->
            prefs.setBoundPackage(slot, app.packageName, app.activityName)
            android.widget.Toast.makeText(
                context,
                context.getString(R.string.msg_assigned, slot.displayName, app.label),
                android.widget.Toast.LENGTH_SHORT
            ).show()
            onSlotUpdated()
            dismiss()
        }

        binding.rvPickerApps.layoutManager = LinearLayoutManager(context)
        binding.rvPickerApps.adapter = adapter

        binding.btnPickerCancel.setOnClickListener { dismiss() }
        binding.btnPickerClear.setOnClickListener {
            prefs.setBoundPackage(slot, null)
            android.widget.Toast.makeText(
                context,
                context.getString(R.string.msg_cleared, slot.displayName),
                android.widget.Toast.LENGTH_SHORT
            ).show()
            onSlotUpdated()
            dismiss()
        }

        binding.etPickerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                filterApps(s?.toString().orEmpty())
            }
        })

        loadApps()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        executor.shutdownNow()
    }

    private fun loadApps() {
        binding.tvPickerStatus.visibility = View.VISIBLE
        binding.tvPickerStatus.setText(R.string.picker_loading)
        executor.execute {
            val loaded = AppLauncherHelper.loadLaunchableApps(context, forSlot = slot)
            mainHandler.post {
                if (!isShowing) return@post
                allApps = loaded
                filterApps(binding.etPickerSearch.text?.toString().orEmpty())
            }
        }
    }

    private fun filterApps(query: String) {
        val trimmed = query.trim().lowercase(Locale.getDefault())
        val filtered = if (trimmed.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.label.lowercase(Locale.getDefault()).contains(trimmed) ||
                    it.packageName.lowercase(Locale.getDefault()).contains(trimmed)
            }
        }
        adapter.submitList(filtered)
        binding.tvPickerStatus.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        if (filtered.isEmpty()) {
            binding.tvPickerStatus.setText(R.string.picker_empty)
        }
    }

    private class PickerAdapter(
        private val onSelect: (AppLauncherHelper.AppEntry) -> Unit
    ) : RecyclerView.Adapter<PickerAdapter.ViewHolder>() {

        private var items: List<AppLauncherHelper.AppEntry> = emptyList()

        fun submitList(list: List<AppLauncherHelper.AppEntry>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemAppPickerBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(binding, onSelect)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(
            private val binding: ItemAppPickerBinding,
            private val onSelect: (AppLauncherHelper.AppEntry) -> Unit
        ) : RecyclerView.ViewHolder(binding.root) {

            fun bind(entry: AppLauncherHelper.AppEntry) {
                binding.ivPickerIcon.setImageDrawable(entry.icon)
                binding.tvPickerName.text = entry.label
                binding.tvPickerPkg.text = entry.packageName
                binding.root.setOnClickListener { onSelect(entry) }
            }
        }
    }
}
