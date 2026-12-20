package com.appkembar.cloner.data

import android.graphics.drawable.Drawable

/** An installed, launchable application that can be cloned. */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val icon: Drawable,
    /** Base APK first, followed by any split APKs. */
    val apkPaths: List<String>,
    val totalBytes: Long,
    val isSystem: Boolean
) {
    val splitCount: Int get() = (apkPaths.size - 1).coerceAtLeast(0)
}
