package com.appkembar.cloner.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import com.appkembar.cloner.MainActivity
import com.appkembar.cloner.R
import com.appkembar.cloner.data.CloneEvent
import com.appkembar.cloner.data.CloneRecord
import com.appkembar.cloner.data.CloneRepo
import com.appkembar.cloner.databinding.FragmentClonesBinding
import com.appkembar.cloner.install.InstallManager
import com.appkembar.cloner.util.Formats
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Tab 2: clones created by the user with their install status and actions. */
class ClonesFragment : Fragment(R.layout.fragment_clones) {

    private var _binding: FragmentClonesBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: ClonesAdapter
    private var refreshJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentClonesBinding.bind(view)

        adapter = ClonesAdapter(
            onOpen = { item -> open(item) },
            onInstall = { item -> install(item) },
            onDelete = { item -> confirmDelete(item) }
        )

        val spanCount = Formats.gridSpanCount(requireContext(), 360)
        val layoutManager = GridLayoutManager(requireContext(), spanCount)
        layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int = if (position == 0) layoutManager.spanCount else 1
        }
        binding.recyclerClones.layoutManager = layoutManager
        binding.recyclerClones.adapter = adapter

        binding.btnPickApps.setOnClickListener {
            (activity as? MainActivity)?.selectTab(R.id.nav_apps)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { CloneRepo.clones.collect { records -> refresh(records) } }
                launch { CloneRepo.revision.collect { if (_binding != null) refresh() } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) refresh()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) refresh()
    }

    private fun refresh(records: List<CloneRecord> = CloneRepo.clones.value) {
        val ctx = requireContext().applicationContext
        refreshJob?.cancel()
        refreshJob = viewLifecycleOwner.lifecycleScope.launch {
            val infos = withContext(Dispatchers.IO) { buildItems(ctx, records) }
            val b = _binding ?: return@launch
            adapter.setData(infos)
            b.emptyState.isVisible = infos.isEmpty()
            b.recyclerClones.isVisible = infos.isNotEmpty()
        }
    }

    private fun buildItems(context: Context, records: List<CloneRecord>): List<CloneItem> {
        val pm = context.packageManager
        return records.map { rec ->
            val installed = CloneRepo.isPackageInstalled(context, rec.clonePackage)
            val hasFiles = rec.hasApkFiles(context)
            var displayLabel = rec.cloneLabel
            var versionName = rec.versionName
            var icon: Drawable? = null

            if (installed) {
                try {
                    val info = if (Build.VERSION.SDK_INT >= 33) {
                        pm.getPackageInfo(rec.clonePackage, PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(rec.clonePackage, 0)
                    }
                    val appInfo = info.applicationInfo
                    if (appInfo != null) {
                        displayLabel = appInfo.loadLabel(pm).toString().ifBlank { rec.cloneLabel }
                        icon = appInfo.loadIcon(pm)
                    }
                    versionName = info.versionName ?: rec.versionName
                } catch (_: Exception) {
                }
            }

            if (icon == null) {
                icon = try {
                    pm.getApplicationIcon(rec.sourcePackage)
                } catch (e: Exception) {
                    try {
                        pm.getApplicationIcon(rec.clonePackage)
                    } catch (e2: Exception) {
                        pm.defaultActivityIcon
                    }
                }
            }

            CloneItem(
                record = rec,
                installed = installed,
                hasFiles = hasFiles,
                displayLabel = displayLabel,
                versionName = versionName,
                icon = icon ?: pm.defaultActivityIcon
            )
        }
    }

    private fun open(item: CloneItem) {
        if (!item.installed) {
            install(item)
            return
        }
        val ctx = requireContext()
        if (!InstallManager.launch(ctx, item.record.clonePackage)) {
            CloneRepo.emit(CloneEvent.Message(ctx.getString(R.string.msg_launch_failed, item.displayLabel), true))
        }
    }

    private fun install(item: CloneItem) {
        val ctx = requireContext()
        val record = item.record
        val started = InstallManager.install(ctx, record)
        if (!started && CloneRepo.pendingInstallPackage == record.clonePackage) {
            CloneRepo.emit(CloneEvent.Message(ctx.getString(R.string.msg_install_permission), true))
        }
    }

    private fun confirmDelete(item: CloneItem) {
        val ctx = requireContext()
        val record = item.record
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.delete_title)
            .setMessage(ctx.getString(R.string.delete_message, item.displayLabel))
            .setNegativeButton(R.string.delete_no, null)
            .setPositiveButton(R.string.delete_yes) { _, _ ->
                CloneRepo.remove(record.clonePackage)
                if (item.installed) {
                    InstallManager.uninstall(ctx, record.clonePackage)
                } else {
                    CloneRepo.emit(CloneEvent.Message(ctx.getString(R.string.msg_clone_deleted)))
                }
            }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
