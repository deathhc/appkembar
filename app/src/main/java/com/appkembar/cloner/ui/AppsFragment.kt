package com.appkembar.cloner.ui

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.appkembar.cloner.MainActivity
import com.appkembar.cloner.R
import com.appkembar.cloner.data.AppScanner
import com.appkembar.cloner.data.CloneRecord
import com.appkembar.cloner.data.CloneRepo
import com.appkembar.cloner.data.InstalledApp
import com.appkembar.cloner.databinding.FragmentAppsBinding
import com.appkembar.cloner.util.Formats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Tab 1: hero header, search, filters and the list of launchable apps. */
class AppsFragment : Fragment(R.layout.fragment_apps) {

    private var _binding: FragmentAppsBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: AppsAdapter
    private var allApps: List<InstalledApp> = emptyList()
    private var clones: List<CloneRecord> = emptyList()
    private var query: String = ""
    private var filter: AppFilter = AppFilter.ALL
    private var scanning = false
    private var scanError: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentAppsBinding.bind(view)

        adapter = AppsAdapter(
            onAppClick = { app -> CloneSheet.show(this, app) },
            onQueryChange = { newQuery ->
                if (query != newQuery) {
                    query = newQuery
                    rebuild()
                }
            },
            onFilterChange = { newFilter ->
                if (filter != newFilter) {
                    filter = newFilter
                    rebuild()
                }
            },
            onAboutClick = {
                AboutDialog.show(requireContext()) {
                    (activity as? MainActivity)?.checkForUpdates(silent = false)
                }
            },
            onUpdateClick = {
                (activity as? MainActivity)?.checkForUpdates(silent = false)
            }
        )

        val spanCount = Formats.gridSpanCount(requireContext(), 380)
        val layoutManager = GridLayoutManager(requireContext(), spanCount)
        layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (adapter.isFullSpan(position)) layoutManager.spanCount else 1
        }
        binding.recycler.layoutManager = layoutManager
        binding.recycler.adapter = adapter
        binding.recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) hideKeyboard()
            }
        })

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                CloneRepo.clones.collect { list ->
                    clones = list
                    rebuild()
                }
            }
        }

        startScan()
    }

    private fun startScan() {
        if (scanning) return
        scanning = true
        binding.loadingContainer.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { AppScanner.scan(requireContext().applicationContext) }
            }
            val b = _binding ?: return@launch
            scanning = false
            b.loadingContainer.isVisible = false
            result.onSuccess {
                allApps = it
                scanError = null
            }.onFailure {
                scanError = it.message ?: it.javaClass.simpleName
            }
            rebuild()
        }
    }

    private fun rebuild() {
        val b = _binding ?: return
        val localeId = Locale("id", "ID")
        val cloneCounts = clones.groupingBy { it.sourcePackage }.eachCount()
        val clonePackages = clones.map { it.clonePackage }.toSet()
        // Clones made by AppKembar are not offered as clone sources again.
        val originals = allApps.filter { app ->
            app.packageName !in clonePackages && !looksLikeOwnClone(app.packageName, app.label)
        }
        val q = query.trim().lowercase(localeId)

        val filtered = originals.filter { app ->
            val matchesQuery = q.isEmpty() ||
                app.label.lowercase(localeId).contains(q) ||
                app.packageName.lowercase(Locale.ROOT).contains(q)
            val count = cloneCounts[app.packageName] ?: 0
            val matchesFilter = when (filter) {
                AppFilter.ALL -> true
                AppFilter.NOT_CLONED -> count == 0
                AppFilter.CLONED -> count > 0
            }
            matchesQuery && matchesFilter
        }

        val (emptyTitle, emptyDesc) = when {
            originals.isEmpty() && scanError != null ->
                getString(R.string.empty_apps_title) to getString(R.string.apps_scan_failed, scanError)
            originals.isEmpty() ->
                getString(R.string.empty_apps_title) to getString(R.string.empty_apps_desc)
            else ->
                getString(R.string.empty_search_title) to getString(R.string.empty_search_desc)
        }

        adapter.setData(
            items = filtered,
            cloneCounts = cloneCounts,
            header = AppsHeader(
                totalApps = originals.size,
                totalClones = clones.size,
                query = query,
                filter = filter,
                listCount = filtered.size
            ),
            emptyTitle = emptyTitle,
            emptyDesc = emptyDesc
        )

        // While the very first scan is running the loading overlay covers the list.
        if (!scanning) b.loadingContainer.isVisible = false
    }

    /** Fallback for clones left behind after the app data was cleared. */
    private fun looksLikeOwnClone(packageName: String, label: String): Boolean {
        if (!CLONE_PACKAGE_REGEX.matches(packageName)) return false
        val match = CLONE_LABEL_REGEX.find(label) ?: return false
        val number = match.groupValues[1]
        return packageName.endsWith(".kembar$number")
    }

    private fun hideKeyboard() {
        val ctx = context ?: return
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.root.windowToken, 0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private val CLONE_PACKAGE_REGEX = Regex(""".+\.kembar\d+$""")
        private val CLONE_LABEL_REGEX = Regex("""\(Kembar (\d+)\)$""")
    }
}
