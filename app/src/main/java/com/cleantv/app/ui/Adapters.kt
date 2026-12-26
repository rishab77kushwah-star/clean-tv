package com.cleantv.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.cleantv.app.data.LauncherInfo
import com.cleantv.app.data.RecommendedLauncher
import com.cleantv.app.data.TvAppInfo
import com.cleantv.app.data.TvDevice
import com.cleantv.app.databinding.ItemLauncherBinding
import com.cleantv.app.databinding.ItemRecommendedLauncherBinding
import com.cleantv.app.databinding.ItemTvAppBinding
import com.cleantv.app.databinding.ItemTvDeviceBinding

class TvDeviceAdapter(
    private val onConnectClick: (TvDevice) -> Unit
) : RecyclerView.Adapter<TvDeviceAdapter.VH>() {

    private var items: List<TvDevice> = emptyList()

    fun submitList(list: List<TvDevice>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemTvDeviceBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val device = items[position]
        holder.binding.tvDeviceName.text = if (device.isSaved) "${device.name} (Recent)" else device.name
        holder.binding.tvDeviceIp.text = device.address
        holder.binding.btnConnectItem.setOnClickListener { onConnectClick(device) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemTvDeviceBinding) : RecyclerView.ViewHolder(binding.root)
}

class TvAppAdapter(
    private val onStopClick: (TvAppInfo) -> Unit,
    private val onClearClick: (TvAppInfo) -> Unit
) : RecyclerView.Adapter<TvAppAdapter.VH>() {

    private var items: List<TvAppInfo> = emptyList()

    fun submitList(list: List<TvAppInfo>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemTvAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = items[position]
        holder.binding.tvAppName.text = app.displayName
        holder.binding.tvAppPkg.text = app.packageName
        holder.binding.btnStopApp.setOnClickListener { onStopClick(app) }
        holder.binding.btnClearApp.setOnClickListener { onClearClick(app) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemTvAppBinding) : RecyclerView.ViewHolder(binding.root)
}

class LauncherAdapter(
    private val onSetDefaultClick: (LauncherInfo) -> Unit,
    private val onDisableStockClick: (LauncherInfo) -> Unit
) : RecyclerView.Adapter<LauncherAdapter.VH>() {

    private var items: List<LauncherInfo> = emptyList()

    fun submitList(list: List<LauncherInfo>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemLauncherBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val launcher = items[position]
        holder.binding.tvLauncherName.text = launcher.displayName
        holder.binding.tvLauncherPkg.text = launcher.packageName

        if (launcher.isDefault) {
            holder.binding.tvLauncherBadge.visibility = View.VISIBLE
            holder.binding.btnSetDefault.text = "Active Home Screen"
            holder.binding.btnSetDefault.isEnabled = false
            holder.binding.btnSetDefault.alpha = 0.6f
        } else {
            holder.binding.tvLauncherBadge.visibility = View.GONE
            holder.binding.btnSetDefault.text = "Set as Home"
            holder.binding.btnSetDefault.isEnabled = true
            holder.binding.btnSetDefault.alpha = 1.0f
        }

        // Only allow disabling stock launchers when at least one alternate launcher exists
        if (launcher.isSystemStock && items.size >= 2) {
            holder.binding.btnToggleDisable.visibility = View.VISIBLE
            holder.binding.btnToggleDisable.setOnClickListener { onDisableStockClick(launcher) }
        } else {
            holder.binding.btnToggleDisable.visibility = View.GONE
        }

        holder.binding.btnSetDefault.setOnClickListener { onSetDefaultClick(launcher) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemLauncherBinding) : RecyclerView.ViewHolder(binding.root)
}

class RecommendedLauncherAdapter(
    private val onOpenStoreClick: (RecommendedLauncher) -> Unit
) : RecyclerView.Adapter<RecommendedLauncherAdapter.VH>() {

    private var items: List<RecommendedLauncher> = emptyList()

    fun submitList(list: List<RecommendedLauncher>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemRecommendedLauncherBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.binding.tvRecName.text = item.name
        holder.binding.tvRecDesc.text = item.description
        holder.binding.btnOpenStore.setOnClickListener { onOpenStoreClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemRecommendedLauncherBinding) : RecyclerView.ViewHolder(binding.root)
}
