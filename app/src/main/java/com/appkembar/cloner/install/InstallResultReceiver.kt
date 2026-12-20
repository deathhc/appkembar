package com.appkembar.cloner.install

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.appkembar.cloner.data.CloneEvent
import com.appkembar.cloner.data.CloneRepo

class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        CloneRepo.init(context)
        val clonePackage = intent.getStringExtra(InstallManager.EXTRA_PACKAGE) ?: return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(confirm)
                } catch (e: Exception) {
                    CloneRepo.emit(CloneEvent.InstallFailed(clonePackage, "Tidak bisa membuka dialog pemasangan"))
                }
            }
            return
        }

        InstallManager.onInstallStatus(
            context,
            clonePackage,
            status,
            intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        )
    }
}
