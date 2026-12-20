package com.appkembar.cloner.install

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.appkembar.cloner.R
import com.appkembar.cloner.data.CloneEvent
import com.appkembar.cloner.data.CloneRecord
import com.appkembar.cloner.data.CloneRepo
import java.io.File
import java.util.Locale

/** Installs, launches and uninstalls clones through the system PackageInstaller. */
object InstallManager {

    const val ACTION_INSTALL_RESULT = "com.appkembar.cloner.action.INSTALL_RESULT"
    const val ACTION_UNINSTALL_RESULT = "com.appkembar.cloner.action.UNINSTALL_RESULT"
    const val EXTRA_PACKAGE = "com.appkembar.cloner.extra.PACKAGE"

    fun canInstall(context: Context): Boolean = try {
        context.packageManager.canRequestPackageInstalls()
    } catch (e: Exception) {
        false
    }

    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            CloneRepo.emit(CloneEvent.Message("Tidak bisa membuka pengaturan izin: ${e.message}", true))
        }
    }

    /**
     * Installs the clone. Returns true if the system installer was triggered, false if the
     * "install unknown apps" permission is missing (settings are opened and the request is
     * remembered so it can continue in [resumePendingIfAllowed]).
     */
    fun install(context: Context, record: CloneRecord): Boolean {
        val appContext = context.applicationContext
        if (!canInstall(appContext)) {
            CloneRepo.pendingInstallPackage = record.clonePackage
            openInstallPermissionSettings(appContext)
            return false
        }
        return startInstall(appContext, record)
    }

    /** Continues a pending installation once the permission has been granted. */
    fun resumePendingIfAllowed(context: Context): CloneRecord? {
        val appContext = context.applicationContext
        val pending = CloneRepo.pendingInstallPackage ?: return null
        if (!canInstall(appContext)) return null
        CloneRepo.pendingInstallPackage = null
        val record = CloneRepo.record(pending) ?: return null
        if (CloneRepo.isPackageInstalled(appContext, record.clonePackage)) return null
        return if (startInstall(appContext, record)) {
            CloneRepo.emit(
                CloneEvent.Message(appContext.getString(R.string.msg_install_started, record.cloneLabel))
            )
            record
        } else {
            null
        }
    }

    private fun startInstall(context: Context, record: CloneRecord): Boolean {
        val dir = record.directory(context)
        val files = record.apkFiles().map { File(dir, it) }
        if (files.any { !it.isFile }) {
            CloneRepo.emit(CloneEvent.Message(context.getString(R.string.msg_clone_files_missing), true))
            return false
        }
        return try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(record.clonePackage)
                setInstallReason(PackageManager.INSTALL_REASON_USER)
                setSize(files.sumOf { it.length() })
            }
            val sessionId = installer.createSession(params)
            try {
                installer.openSession(sessionId).use { session ->
                    for (file in files) {
                        val length = file.length()
                        file.inputStream().use { input ->
                            session.openWrite(file.name, 0, length).use { output ->
                                input.copyTo(output, 64 * 1024)
                                session.fsync(output)
                            }
                        }
                    }
                    val callback = Intent(context, InstallResultReceiver::class.java)
                        .setAction(ACTION_INSTALL_RESULT)
                        .putExtra(EXTRA_PACKAGE, record.clonePackage)
                    val pendingIntent = android.app.PendingIntent.getBroadcast(
                        context,
                        sessionId,
                        callback,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
                    )
                    session.commit(pendingIntent.intentSender)
                }
            } catch (e: Exception) {
                runCatching { installer.abandonSession(sessionId) }
                throw e
            }
            true
        } catch (e: Exception) {
            val message = "Tidak bisa memulai pemasangan: ${e.message ?: e.javaClass.simpleName}"
            CloneRepo.update(record.clonePackage) { it.copy(lastError = message) }
            CloneRepo.emit(CloneEvent.InstallFailed(record.clonePackage, message))
            false
        }
    }

    fun onInstallStatus(context: Context, clonePackage: String, status: Int, rawMessage: String?) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                CloneRepo.update(clonePackage) { it.copy(lastError = null) }
                CloneRepo.touch()
                CloneRepo.emit(CloneEvent.Installed(clonePackage))
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                CloneRepo.emit(CloneEvent.Message(context.getString(R.string.msg_install_cancelled)))
            }
            else -> {
                val raw = rawMessage.orEmpty()
                if (isCancel(raw)) {
                    CloneRepo.emit(CloneEvent.Message(context.getString(R.string.msg_install_cancelled)))
                } else {
                    val friendly = friendlyError(context, raw)
                    CloneRepo.update(clonePackage) { it.copy(lastError = friendly) }
                    CloneRepo.emit(CloneEvent.InstallFailed(clonePackage, friendly))
                }
            }
        }
    }

    /** Asks the system to uninstall a clone. The result is delivered to [UninstallResultReceiver]. */
    fun uninstall(context: Context, clonePackage: String) {
        val appContext = context.applicationContext
        if (!CloneRepo.isPackageInstalled(appContext, clonePackage)) return
        try {
            val installer = appContext.packageManager.packageInstaller
            val callback = Intent(appContext, UninstallResultReceiver::class.java)
                .setAction(ACTION_UNINSTALL_RESULT)
                .putExtra(EXTRA_PACKAGE, clonePackage)
            val pendingIntent = android.app.PendingIntent.getBroadcast(
                appContext,
                clonePackage.hashCode(),
                callback,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
            )
            installer.uninstall(clonePackage, pendingIntent.intentSender)
        } catch (e: Exception) {
            CloneRepo.emit(
                CloneEvent.Message(
                    appContext.getString(R.string.msg_uninstall_failed, e.message ?: e.javaClass.simpleName),
                    true
                )
            )
        }
    }

    fun onUninstallStatus(context: Context, clonePackage: String, status: Int, rawMessage: String?) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                CloneRepo.touch()
                CloneRepo.emit(CloneEvent.Uninstalled(clonePackage))
            }
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                CloneRepo.emit(CloneEvent.Message(context.getString(R.string.msg_uninstall_cancelled)))
            else -> {
                val raw = rawMessage.orEmpty()
                if (isCancel(raw)) {
                    CloneRepo.emit(CloneEvent.Message(context.getString(R.string.msg_uninstall_cancelled)))
                } else {
                    CloneRepo.emit(
                        CloneEvent.Message(
                            context.getString(
                                R.string.msg_uninstall_failed,
                                raw.ifBlank { context.getString(R.string.err_unknown) }
                            ),
                            true
                        )
                    )
                }
            }
        }
    }

    fun launch(context: Context, clonePackage: String): Boolean {
        val intent = try {
            context.packageManager.getLaunchIntentForPackage(clonePackage)
        } catch (e: Exception) {
            null
        } ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun isCancel(raw: String): Boolean {
        val lower = raw.lowercase(Locale.ROOT)
        return lower.contains("aborted") || lower.contains("cancel") || lower.contains("dibatalkan") ||
            lower.contains("abandon")
    }

    private fun friendlyError(context: Context, raw: String): String {
        val upper = raw.uppercase(Locale.ROOT)
        val res = when {
            upper.contains("CONFLICTING_PROVIDER") || upper.contains("DUPLICATE_PROVIDER") ->
                R.string.err_conflicting_provider
            upper.contains("DUPLICATE_PERMISSION") -> R.string.err_duplicate_permission
            upper.contains("INSUFFICIENT_STORAGE") -> R.string.err_insufficient_storage
            upper.contains("UPDATE_INCOMPATIBLE") || upper.contains("VERSION_DOWNGRADE") ->
                R.string.err_update_incompatible
            upper.contains("SHARED_USER") -> R.string.err_shared_user
            upper.contains("INVALID_APK") || upper.contains("PARSE_FAILED") ||
                upper.contains("NOT_A_APK") || upper.contains("INVALID_ZIP") -> R.string.err_invalid_apk
            else -> 0
        }
        return if (res != 0) context.getString(res) else raw.ifBlank { context.getString(R.string.err_unknown) }
    }
}
