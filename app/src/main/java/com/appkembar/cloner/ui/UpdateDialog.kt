package com.appkembar.cloner.ui

import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.appkembar.cloner.BuildConfig
import com.appkembar.cloner.R
import com.appkembar.cloner.databinding.DialogUpdateBinding
import com.appkembar.cloner.update.AppUpdater
import com.appkembar.cloner.update.ReleaseUpdateInfo
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

object UpdateDialog {

    fun show(activity: AppCompatActivity, info: ReleaseUpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return

        val binding = DialogUpdateBinding.inflate(LayoutInflater.from(activity))
        binding.updateVersionBadge.text = activity.getString(
            R.string.update_version_transition,
            BuildConfig.VERSION_NAME,
            info.versionName
        )
        binding.updateChangelog.text = info.changelog

        var downloadJob: Job? = null
        var downloadedFile: File? = null

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(binding.root)
            .create()

        fun triggerInstall(apkFile: File) {
            if (AppUpdater.canRequestPackageInstalls(activity)) {
                binding.updatePermissionBanner.isVisible = false
                try {
                    AppUpdater.launchApkInstaller(activity, apkFile)
                } catch (e: Exception) {
                    binding.updateErrorText.isVisible = true
                    binding.updateErrorText.text = activity.getString(
                        R.string.update_install_failed,
                        e.message ?: e.javaClass.simpleName
                    )
                }
            } else {
                binding.updatePermissionBanner.isVisible = true
                binding.btnUpdatePrimary.isEnabled = true
                binding.btnUpdatePrimary.text = activity.getString(R.string.update_install_now)
            }
        }

        fun startDownload() {
            downloadJob?.cancel()
            binding.updateErrorText.isVisible = false
            binding.updatePermissionBanner.isVisible = false
            binding.updateProgressContainer.isVisible = true
            binding.updateProgressBar.isIndeterminate = true
            binding.updateProgressText.text = activity.getString(R.string.update_downloading_prepare)
            binding.btnUpdatePrimary.isEnabled = false
            binding.btnUpdatePrimary.text = activity.getString(R.string.update_downloading_btn)

            downloadJob = activity.lifecycleScope.launch {
                try {
                    val file = AppUpdater.downloadApk(activity.applicationContext, info) { downloaded, total ->
                        activity.runOnUiThread {
                            if (!dialog.isShowing) return@runOnUiThread
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                binding.updateProgressBar.isIndeterminate = false
                                binding.updateProgressBar.setProgressCompat(pct, true)
                                binding.updateProgressText.text = activity.getString(
                                    R.string.update_downloading_progress,
                                    pct,
                                    formatMb(downloaded),
                                    formatMb(total)
                                )
                            } else {
                                binding.updateProgressBar.isIndeterminate = true
                                binding.updateProgressText.text = activity.getString(
                                    R.string.update_downloading_unknown_total,
                                    formatMb(downloaded)
                                )
                            }
                        }
                    }
                    downloadedFile = file
                    binding.updateProgressBar.isIndeterminate = false
                    binding.updateProgressBar.setProgressCompat(100, true)
                    binding.updateProgressText.text = activity.getString(R.string.update_download_done)
                    binding.btnUpdatePrimary.isEnabled = true
                    binding.btnUpdatePrimary.text = activity.getString(R.string.update_install_now)
                    triggerInstall(file)
                } catch (_: CancellationException) {
                    // User closed the dialog while downloading.
                } catch (e: Exception) {
                    binding.updateProgressContainer.isVisible = false
                    binding.updateErrorText.isVisible = true
                    binding.updateErrorText.text = activity.getString(
                        R.string.update_download_failed,
                        e.message ?: e.javaClass.simpleName
                    )
                    binding.btnUpdatePrimary.isEnabled = true
                    binding.btnUpdatePrimary.text = activity.getString(R.string.update_retry)
                }
            }
        }

        binding.btnUpdatePrimary.setOnClickListener {
            val ready = downloadedFile
            if (ready != null && ready.isFile) {
                triggerInstall(ready)
            } else {
                startDownload()
            }
        }

        binding.btnOpenInstallPermission.setOnClickListener {
            AppUpdater.openUnknownSourcesSettings(activity)
        }

        binding.btnUpdateBrowser.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(info.releasePageUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { activity.startActivity(intent) }
        }

        binding.btnUpdateLater.setOnClickListener {
            downloadJob?.cancel()
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            downloadJob?.cancel()
        }

        dialog.show()
    }

    private fun formatMb(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
