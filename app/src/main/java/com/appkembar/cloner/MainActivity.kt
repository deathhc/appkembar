package com.appkembar.cloner

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.appkembar.cloner.data.CloneEvent
import com.appkembar.cloner.data.CloneRepo
import com.appkembar.cloner.databinding.ActivityMainBinding
import com.appkembar.cloner.install.InstallManager
import com.appkembar.cloner.ui.AppsFragment
import com.appkembar.cloner.ui.ClonesFragment
import com.appkembar.cloner.ui.UpdateDialog
import com.appkembar.cloner.update.AppUpdater
import com.appkembar.cloner.update.UpdateCheckResult
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var currentSnackbar: Snackbar? = null
    private var isCheckingUpdate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val keyboardOpen = ime.bottom > bars.bottom
            // While typing, let the content use the space above the keyboard and hide the nav bar.
            binding.bottomNav.isVisible = !keyboardOpen
            binding.navDivider.isVisible = !keyboardOpen
            view.setPadding(
                bars.left,
                bars.top,
                bars.right,
                if (keyboardOpen) ime.bottom else bars.bottom
            )
            WindowInsetsCompat.CONSUMED
        }

        if (savedInstanceState == null) {
            val appsFragment = AppsFragment()
            val clonesFragment = ClonesFragment()
            supportFragmentManager.beginTransaction()
                .add(R.id.fragmentContainer, appsFragment, TAG_APPS)
                .add(R.id.fragmentContainer, clonesFragment, TAG_CLONES)
                .hide(clonesFragment)
                .commitNow()
        }

        val initialTab = savedInstanceState?.getInt(KEY_TAB, R.id.nav_apps) ?: R.id.nav_apps
        binding.bottomNav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            true
        }
        binding.bottomNav.selectedItemId = initialTab
        showTab(initialTab)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.bottomNav.selectedItemId == R.id.nav_clones) {
                    selectTab(R.id.nav_apps)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        lifecycleScope.launch {
            CloneRepo.events.collect { event -> handleEvent(event) }
        }

        if (savedInstanceState == null) {
            checkForUpdates(silent = true)
        }
    }

    fun checkForUpdates(silent: Boolean) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        if (!silent) {
            showSnackbar(getString(R.string.update_checking))
        }
        lifecycleScope.launch {
            try {
                when (val result = AppUpdater.checkForUpdateDetailed()) {
                    is UpdateCheckResult.Available -> {
                        UpdateDialog.show(this@MainActivity, result.info)
                    }
                    is UpdateCheckResult.UpToDate -> {
                        if (!silent) {
                            showSnackbar(getString(R.string.update_up_to_date, result.currentVersion))
                        }
                    }
                    is UpdateCheckResult.Error -> {
                        if (!silent) {
                            showSnackbar(getString(R.string.update_check_failed, result.message), long = true)
                        }
                    }
                }
            } finally {
                isCheckingUpdate = false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        CloneRepo.init(this)
        InstallManager.resumePendingIfAllowed(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, binding.bottomNav.selectedItemId)
    }

    fun selectTab(itemId: Int) {
        if (binding.bottomNav.selectedItemId == itemId) {
            showTab(itemId)
        } else {
            binding.bottomNav.selectedItemId = itemId
        }
    }

    private fun showTab(itemId: Int) {
        val fm = supportFragmentManager
        val apps = fm.findFragmentByTag(TAG_APPS) ?: return
        val clones = fm.findFragmentByTag(TAG_CLONES) ?: return
        val tx = fm.beginTransaction()
        if (itemId == R.id.nav_clones) {
            tx.hide(apps).show(clones)
        } else {
            tx.hide(clones).show(apps)
        }
        tx.commit()
    }

    private fun handleEvent(event: CloneEvent) {
        when (event) {
            is CloneEvent.Installed -> {
                val record = CloneRepo.record(event.clonePackage)
                val name = record?.cloneLabel ?: event.clonePackage
                showSnackbar(
                    text = getString(R.string.msg_install_done, name),
                    actionText = getString(R.string.snack_open)
                ) {
                    launchClone(event.clonePackage, name)
                }
            }
            is CloneEvent.InstallFailed -> {
                showSnackbar(getString(R.string.msg_install_failed, event.message), long = true)
            }
            is CloneEvent.Uninstalled -> {
                showSnackbar(getString(R.string.msg_uninstall_done))
            }
            is CloneEvent.Message -> {
                showSnackbar(event.text, long = event.long)
            }
        }
    }

    private fun launchClone(clonePackage: String, label: String) {
        if (!InstallManager.launch(this, clonePackage)) {
            showSnackbar(getString(R.string.msg_launch_failed, label), long = true)
        }
    }

    private fun showSnackbar(
        text: String,
        long: Boolean = false,
        actionText: String? = null,
        action: (() -> Unit)? = null
    ) {
        currentSnackbar?.dismiss()
        val snackbar = Snackbar.make(
            binding.root,
            text,
            if (long) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT
        )
        if (actionText != null && action != null) {
            snackbar.setAction(actionText) { action() }
        }
        snackbar.addCallback(object : Snackbar.Callback() {
            override fun onShown(sb: Snackbar?) {
                val view = sb?.view ?: return
                val lp = view.layoutParams
                if (lp is CoordinatorLayout.LayoutParams) {
                    lp.bottomMargin = binding.bottomNav.height
                    view.layoutParams = lp
                }
            }
        })
        currentSnackbar = snackbar
        snackbar.show()
    }

    companion object {
        private const val TAG_APPS = "tab_apps"
        private const val TAG_CLONES = "tab_clones"
        private const val KEY_TAB = "selected_tab"
    }
}
