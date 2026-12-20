package com.appkembar.cloner.ui

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.appkembar.cloner.R
import com.appkembar.cloner.data.CloneRecord
import com.appkembar.cloner.databinding.ItemCloneBinding
import com.appkembar.cloner.databinding.ItemCloneHeaderBinding
import com.appkembar.cloner.util.Formats

data class CloneItem(
    val record: CloneRecord,
    val installed: Boolean,
    val hasFiles: Boolean,
    val displayLabel: String,
    val versionName: String,
    val icon: Drawable
)

/** Header + clone cards. */
class ClonesAdapter(
    private val onOpen: (CloneItem) -> Unit,
    private val onInstall: (CloneItem) -> Unit,
    private val onDelete: (CloneItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<CloneItem> = emptyList()
    private var installedCount = 0

    fun setData(list: List<CloneItem>) {
        items = list
        installedCount = list.count { it.installed }
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = if (items.isEmpty()) 0 else 1 + items.size

    override fun getItemViewType(position: Int): Int = if (position == 0) TYPE_HEADER else TYPE_CLONE

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderHolder(ItemCloneHeaderBinding.inflate(inflater, parent, false))
        } else {
            CloneHolder(ItemCloneBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is HeaderHolder -> holder.bind(installedCount, items.size)
            is CloneHolder -> holder.bind(items[position - 1])
        }
    }

    class HeaderHolder(private val b: ItemCloneHeaderBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(installed: Int, total: Int) {
            b.clonesSubtitle.text = b.root.context.getString(R.string.clones_subtitle, installed, total)
        }
    }

    inner class CloneHolder(private val b: ItemCloneBinding) : RecyclerView.ViewHolder(b.root) {

        fun bind(item: CloneItem) {
            val ctx = b.root.context
            val rec = item.record

            b.cloneIcon.setImageDrawable(item.icon)
            b.cloneName.text = item.displayLabel
            b.clonePkg.text = rec.clonePackage
            b.cloneMeta.text = ctx.getString(
                R.string.clone_meta,
                item.versionName,
                Formats.date(rec.createdAt)
            )

            when {
                item.installed -> bindInstalled(ctx)
                !item.hasFiles -> bindMissing(ctx)
                rec.lastError != null -> bindFailed(ctx, rec.lastError)
                else -> bindNotInstalled(ctx)
            }

            b.btnDelete.contentDescription = ctx.getString(R.string.btn_delete_cd, item.displayLabel)
            b.btnDelete.setOnClickListener { onDelete(item) }
        }

        private fun bindInstalled(ctx: Context) {
            setStatus(ctx, R.drawable.ic_check_circle, R.string.status_installed, R.drawable.bg_status_ok, R.color.status_ok_fg)
            b.cloneError.isVisible = false
            b.btnAction.isEnabled = true
            b.btnAction.setText(R.string.btn_open)
            b.btnAction.setIconResource(R.drawable.ic_open_in_new)
            b.btnAction.setOnClickListener { onOpen(item()) }
            b.root.setOnClickListener { onOpen(item()) }
        }

        private fun bindNotInstalled(ctx: Context) {
            setStatus(ctx, R.drawable.ic_download, R.string.status_not_installed, R.drawable.bg_status_warn, R.color.status_warn_fg)
            b.cloneError.isVisible = false
            b.btnAction.isEnabled = true
            b.btnAction.setText(R.string.btn_install)
            b.btnAction.setIconResource(R.drawable.ic_download)
            b.btnAction.setOnClickListener { onInstall(item()) }
            b.root.setOnClickListener { onInstall(item()) }
        }

        private fun bindFailed(ctx: Context, error: String) {
            setStatus(ctx, R.drawable.ic_error, R.string.status_failed, R.drawable.bg_status_err, R.color.status_err_fg)
            b.cloneError.isVisible = true
            b.cloneError.setTextColor(ContextCompat.getColor(ctx, R.color.status_err_fg))
            b.cloneError.text = error
            b.btnAction.isEnabled = true
            b.btnAction.setText(R.string.btn_install)
            b.btnAction.setIconResource(R.drawable.ic_refresh)
            b.btnAction.setOnClickListener { onInstall(item()) }
            b.root.setOnClickListener { onInstall(item()) }
        }

        private fun bindMissing(ctx: Context) {
            setStatus(ctx, R.drawable.ic_warning, R.string.status_missing, R.drawable.bg_status_muted, R.color.status_muted_fg)
            b.cloneError.isVisible = true
            b.cloneError.setTextColor(ContextCompat.getColor(ctx, R.color.status_muted_fg))
            b.cloneError.setText(R.string.msg_clone_files_missing)
            b.btnAction.isEnabled = false
            b.btnAction.setText(R.string.btn_install)
            b.btnAction.setIconResource(R.drawable.ic_download)
            b.root.setOnClickListener { onInstall(item()) }
        }

        private fun item(): CloneItem = items[bindingAdapterPosition - 1]

        private fun setStatus(ctx: Context, iconRes: Int, textRes: Int, bgRes: Int, fgRes: Int) {
            val fg = ContextCompat.getColor(ctx, fgRes)
            b.statusPill.setBackgroundResource(bgRes)
            b.statusIcon.setImageResource(iconRes)
            b.statusIcon.setColorFilter(fg)
            b.statusText.setTextColor(fg)
            b.statusText.setText(textRes)
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_CLONE = 1
    }
}
