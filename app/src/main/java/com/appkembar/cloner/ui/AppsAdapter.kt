package com.appkembar.cloner.ui

import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.appkembar.cloner.R
import com.appkembar.cloner.data.CloneRecord
import com.appkembar.cloner.data.InstalledApp
import com.appkembar.cloner.databinding.ItemAppBinding
import com.appkembar.cloner.databinding.ItemAppHeaderBinding
import com.appkembar.cloner.databinding.ItemEmptyBinding

enum class AppFilter { ALL, NOT_CLONED, CLONED }

data class AppsHeader(
    val totalApps: Int,
    val totalClones: Int,
    val query: String,
    val filter: AppFilter,
    val listCount: Int
)

/** Header (hero + search + chips), app cards and an empty state in one list. */
class AppsAdapter(
    private val onAppClick: (InstalledApp) -> Unit,
    private val onQueryChange: (String) -> Unit,
    private val onFilterChange: (AppFilter) -> Unit,
    private val onAboutClick: () -> Unit,
    private val onUpdateClick: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<InstalledApp> = emptyList()
    private var cloneCounts: Map<String, Int> = emptyMap()
    private var header: AppsHeader? = null
    private var emptyTitle: String = ""
    private var emptyDesc: String = ""

    fun setData(
        items: List<InstalledApp>,
        cloneCounts: Map<String, Int>,
        header: AppsHeader,
        emptyTitle: String,
        emptyDesc: String
    ) {
        this.items = items
        this.cloneCounts = cloneCounts
        this.header = header
        this.emptyTitle = emptyTitle
        this.emptyDesc = emptyDesc
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int {
        if (header == null) return 0
        return 1 + if (items.isEmpty()) 1 else items.size
    }

    /** Header and the empty state span the full width of the grid. */
    fun isFullSpan(position: Int): Boolean = position == 0 || items.isEmpty()

    override fun getItemViewType(position: Int): Int = when {
        position == 0 -> TYPE_HEADER
        items.isEmpty() -> TYPE_EMPTY
        else -> TYPE_APP
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderHolder(ItemAppHeaderBinding.inflate(inflater, parent, false))
            TYPE_EMPTY -> EmptyHolder(ItemEmptyBinding.inflate(inflater, parent, false))
            else -> AppHolder(ItemAppBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is HeaderHolder -> holder.bind(header ?: return)
            is EmptyHolder -> holder.bind(emptyTitle, emptyDesc)
            is AppHolder -> holder.bind(items[position - 1], cloneCounts[items[position - 1].packageName] ?: 0)
        }
    }

    inner class HeaderHolder(private val b: ItemAppHeaderBinding) : RecyclerView.ViewHolder(b.root) {
        private var suppress = false

        init {
            b.searchInput.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (!suppress) onQueryChange(s?.toString().orEmpty())
                }
            })
            b.chipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
                if (suppress) return@setOnCheckedStateChangeListener
                val filter = when (checkedIds.firstOrNull()) {
                    R.id.chipNew -> AppFilter.NOT_CLONED
                    R.id.chipCloned -> AppFilter.CLONED
                    else -> AppFilter.ALL
                }
                onFilterChange(filter)
            }
            b.btnAbout.setOnClickListener { onAboutClick() }
            b.btnUpdate.setOnClickListener { onUpdateClick() }
        }

        fun bind(h: AppsHeader) {
            val ctx = b.root.context
            b.statApps.text = ctx.getString(R.string.hero_stat_apps, h.totalApps)
            b.statClones.text = ctx.getString(R.string.hero_stat_clones, h.totalClones)
            b.listCount.text = ctx.getString(R.string.list_count, h.listCount)

            if (b.searchInput.text.toString() != h.query) {
                suppress = true
                b.searchInput.setText(h.query)
                b.searchInput.setSelection(h.query.length)
                suppress = false
            }

            val chipId = when (h.filter) {
                AppFilter.ALL -> R.id.chipAll
                AppFilter.NOT_CLONED -> R.id.chipNew
                AppFilter.CLONED -> R.id.chipCloned
            }
            if (b.chipGroup.checkedChipId != chipId) {
                suppress = true
                b.chipGroup.check(chipId)
                suppress = false
            }
        }
    }

    inner class AppHolder(private val b: ItemAppBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(app: InstalledApp, cloneCount: Int) {
            val ctx = b.root.context
            b.appIcon.setImageDrawable(app.icon)
            b.appName.text = app.label
            val size = CloneRecord.formatBytes(app.totalBytes)
            b.appMeta.text = if (app.splitCount > 0) {
                ctx.getString(R.string.app_meta_splits, app.versionName, size, app.splitCount)
            } else {
                ctx.getString(R.string.app_meta, app.versionName, size)
            }

            if (cloneCount > 0) {
                b.cloneBadge.isVisible = true
                b.cloneBadge.text = ctx.getString(R.string.badge_clone_count, cloneCount)
            } else {
                b.cloneBadge.isVisible = false
            }

            b.btnClone.contentDescription = ctx.getString(R.string.btn_clone_cd, app.label)
            b.btnClone.setOnClickListener { onAppClick(app) }
            b.root.setOnClickListener { onAppClick(app) }
        }
    }

    class EmptyHolder(private val b: ItemEmptyBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(title: String, desc: String) {
            b.emptyTitle.text = title
            b.emptyDesc.text = desc
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_APP = 1
        private const val TYPE_EMPTY = 2
    }
}
