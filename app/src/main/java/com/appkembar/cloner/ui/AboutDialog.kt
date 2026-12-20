package com.appkembar.cloner.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.view.LayoutInflater
import com.appkembar.cloner.R
import com.appkembar.cloner.databinding.DialogAboutBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object AboutDialog {

    fun show(context: Context, onCheckUpdate: (() -> Unit)? = null) {
        val binding = DialogAboutBinding.inflate(LayoutInflater.from(context))
        binding.aboutVersion.text = context.getString(R.string.about_version, appVersion(context))
        val dialog = MaterialAlertDialogBuilder(context)
            .setView(binding.root)
            .setPositiveButton(R.string.about_close, null)
            .create()
        binding.btnCheckUpdate.setOnClickListener {
            dialog.dismiss()
            onCheckUpdate?.invoke()
        }
        dialog.show()
    }

    fun appVersion(context: Context): String = try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.versionName ?: "1.0.0"
    } catch (e: Exception) {
        "1.0.0"
    }
}
