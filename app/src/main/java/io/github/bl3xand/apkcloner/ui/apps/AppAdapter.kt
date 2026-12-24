package io.github.bl3xand.apkcloner.ui.apps

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.github.bl3xand.apkcloner.data.ApkSource
import io.github.bl3xand.apkcloner.databinding.ItemAppBinding
import io.github.bl3xand.apkcloner.ui.IconLoader
import kotlinx.coroutines.Job

class AppAdapter(
    private val icons: IconLoader,
    private val onClick: (ApkSource) -> Unit,
    private val onLongClick: ((ApkSource) -> Unit)? = null,
) : ListAdapter<ApkSource, AppAdapter.Holder>(Diff) {

    /** Batch selection: checkboxes show, and a tap ticks instead of opening the app. */
    var selecting: Boolean = false
        set(value) { if (field != value) { field = value; notifyDataSetChanged() } }
    var selected: Set<String> = emptySet()
        set(value) { if (field != value) { field = value; notifyDataSetChanged() } }
    var onToggleSelect: ((ApkSource) -> Unit)? = null

    class Holder(val binding: ItemAppBinding) : RecyclerView.ViewHolder(binding.root) {
        var iconJob: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemAppBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val app = getItem(position)
        holder.binding.textLabel.text = if (app.isPinned) "★ ${app.label}" else app.label
        holder.binding.textPackage.text = app.packageName
        // Version plus compact storage size and last-used/updated timestamp when available.
        val versionText = app.versionName ?: app.versionCode.toString()
        val meta = AppActions.formatStorageMeta(holder.binding.root.context, app)
        holder.binding.textStatus.text = if (meta != null) "$versionText · $meta" else versionText
        holder.binding.stripes.removeAllViews()
        // The fourth line every list has: where the app comes from.
        holder.binding.textNote.visibility = if (app.origin != null) View.VISIBLE else View.GONE
        holder.binding.textNote.text = app.origin
        holder.binding.checkSelect.visibility = if (selecting) View.VISIBLE else View.GONE
        holder.binding.checkSelect.isChecked = app.packageName in selected
        holder.binding.root.setOnClickListener {
            if (selecting) onToggleSelect?.invoke(app) else onClick(app)
        }
        holder.binding.root.setOnLongClickListener {
            if (selecting) { onToggleSelect?.invoke(app); true }
            else onLongClick?.let { it(app); true } ?: false
        }
        holder.iconJob?.cancel()
        holder.iconJob = icons.load(app, holder.binding.imageIcon)
    }

    private object Diff : DiffUtil.ItemCallback<ApkSource>() {
        override fun areItemsTheSame(old: ApkSource, new: ApkSource) = old.packageName == new.packageName
        override fun areContentsTheSame(old: ApkSource, new: ApkSource) =
            old.label == new.label && old.versionCode == new.versionCode && old.versionName == new.versionName &&
                old.origin == new.origin && old.apkSizeBytes == new.apkSizeBytes &&
                old.lastUpdateTime == new.lastUpdateTime && old.lastUsedTime == new.lastUsedTime &&
                old.isPinned == new.isPinned
    }
}
