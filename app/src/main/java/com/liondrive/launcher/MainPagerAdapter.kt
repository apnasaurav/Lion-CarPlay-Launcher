package com.liondrive.launcher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.liondrive.launcher.databinding.SlideHeroBinding
import com.liondrive.launcher.databinding.SlideMediaHubBinding
import com.liondrive.launcher.databinding.SlideVehicleHubBinding

/**
 * Lightweight 3-slide RecyclerView adapter backing ViewPager2:
 * - Slide 1: Drive & Glance Screen (Speedometer, Low-Poly Lion, Clock, Weather)
 * - Slide 2: Media, Radio & Phone Projection Hub
 * - Slide 3: Navigation Radar, Bluetooth & Vehicle Controls
 */
class MainPagerAdapter(
    private val onHeroCreated: (SlideHeroBinding) -> Unit,
    private val onMediaHubCreated: (SlideMediaHubBinding) -> Unit,
    private val onVehicleHubCreated: (SlideVehicleHubBinding) -> Unit
) : RecyclerView.Adapter<MainPagerAdapter.PageHolder>() {
    override fun getItemCount(): Int = 3

    override fun getItemViewType(position: Int): Int = position

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
        val inflater = LayoutInflater.from(parent.context)
        val root = when (viewType) {
            PAGE_HERO -> SlideHeroBinding.inflate(inflater, parent, false).also(onHeroCreated).root
            PAGE_MEDIA_HUB -> SlideMediaHubBinding.inflate(inflater, parent, false).also(onMediaHubCreated).root
            PAGE_VEHICLE_HUB -> SlideVehicleHubBinding.inflate(inflater, parent, false).also(onVehicleHubCreated).root
            else -> error("Unknown launcher page: $viewType")
        }
        return PageHolder(root)
    }

    override fun onBindViewHolder(holder: PageHolder, position: Int) {
        // Bindings are configured in onCreateViewHolder and updated live by MainActivity
    }

    class PageHolder internal constructor(root: View) : RecyclerView.ViewHolder(root)

    companion object {
        const val PAGE_HERO = 0
        const val PAGE_MEDIA_HUB = 1
        const val PAGE_VEHICLE_HUB = 2

    }
}
