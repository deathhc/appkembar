package com.appkembar.cloner.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed class CloneEvent {
    data class Installed(val clonePackage: String) : CloneEvent()
    data class InstallFailed(val clonePackage: String, val message: String) : CloneEvent()
    data class Uninstalled(val clonePackage: String) : CloneEvent()
    data class Message(val text: String, val long: Boolean = false) : CloneEvent()
}

/** Single source of truth for clones, shared by fragments, install receivers and services. */
object CloneRepo {

    private lateinit var appContext: Context
    private val _clones = MutableStateFlow<List<CloneRecord>>(emptyList())
    val clones: StateFlow<List<CloneRecord>> = _clones.asStateFlow()

    private val _events = MutableSharedFlow<CloneEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CloneEvent> = _events.asSharedFlow()

    /** Bumped whenever installed state of clones may have changed outside [clones]. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun touch() {
        _revision.update { it + 1 }
    }

    /** Clone waiting for the user to grant "install unknown apps" permission. */
    var pendingInstallPackage: String? = null

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        synchronized(this) {
            if (::appContext.isInitialized) return
            appContext = context.applicationContext
            _clones.value = CloneStore(appContext).load()
        }
    }

    fun context(): Context = appContext

    fun add(record: CloneRecord) {
        _clones.update { list -> list.filterNot { it.clonePackage == record.clonePackage } + record }
        persist()
    }

    fun remove(clonePackage: String) {
        _clones.update { list -> list.filterNot { it.clonePackage == clonePackage } }
        appContext.filesDir.resolve(CloneRecord.CLONES_DIR).resolve(clonePackage).deleteRecursively()
        if (pendingInstallPackage == clonePackage) pendingInstallPackage = null
        persist()
    }

    fun record(clonePackage: String): CloneRecord? = _clones.value.firstOrNull { it.clonePackage == clonePackage }

    fun update(clonePackage: String, transform: (CloneRecord) -> CloneRecord): CloneRecord? {
        var updated: CloneRecord? = null
        _clones.update { list ->
            list.map { r ->
                if (r.clonePackage == clonePackage) transform(r).also { updated = it } else r
            }
        }
        if (updated != null) persist()
        return updated
    }

    fun clonesOf(sourcePackage: String): Int = _clones.value.count { it.sourcePackage == sourcePackage }

    /** Smallest N such that `<package>.kembarN` is neither recorded nor installed. */
    fun nextCloneNumber(sourcePackage: String): Int {
        val used = _clones.value.map { it.clonePackage }.toSet()
        var n = 1
        while (true) {
            val candidate = "$sourcePackage.kembar$n"
            if (candidate !in used && !isPackageInstalled(appContext, candidate)) return n
            n++
        }
    }

    fun clonePackageFor(sourcePackage: String, number: Int): String = "$sourcePackage.kembar$number"

    fun defaultCloneLabel(sourceLabel: String, number: Int): String {
        val suffix = " (Kembar $number)"
        val maxBase = (48 - suffix.length).coerceAtLeast(8)
        val base = if (sourceLabel.length > maxBase) sourceLabel.take(maxBase).trimEnd() + "…" else sourceLabel
        return base + suffix
    }

    fun emit(event: CloneEvent) {
        _events.tryEmit(event)
    }

    private fun persist() {
        if (::appContext.isInitialized) {
            CloneStore(appContext).save(_clones.value)
        }
    }

    fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}
