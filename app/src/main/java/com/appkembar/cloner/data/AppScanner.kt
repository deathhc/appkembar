package com.appkembar.cloner.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Collator
import java.util.Locale

/** Lists launchable apps installed on the device. */
object AppScanner {

    suspend fun scan(context: Context): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val packages: List<PackageInfo> = try {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }
        } catch (e: Exception) {
            emptyList()
        }

        val self = context.packageName
        val defaultIcon = pm.defaultActivityIcon
        val result = ArrayList<InstalledApp>(packages.size)

        for (pi in packages) {
            val pkg = pi.packageName
            if (pkg == self) continue
            val appInfo = pi.applicationInfo ?: continue

            val launchIntent = try {
                pm.getLaunchIntentForPackage(pkg)
            } catch (e: Exception) {
                null
            }
            if (launchIntent == null) continue

            val sourceDir = appInfo.sourceDir ?: continue
            val paths = ArrayList<String>()
            paths.add(sourceDir)
            appInfo.splitSourceDirs?.let { splits -> paths.addAll(splits) }

            var total = 0L
            var readable = true
            for (p in paths) {
                val f = File(p)
                if (!f.isFile || !f.canRead() || f.length() == 0L) {
                    readable = false
                    break
                }
                total += f.length()
            }
            if (!readable) continue

            val label = try {
                appInfo.loadLabel(pm).toString().trim().ifEmpty { pkg }
            } catch (e: Exception) {
                pkg
            }
            val icon = try {
                appInfo.loadIcon(pm)
            } catch (e: Exception) {
                defaultIcon
            }

            result.add(
                InstalledApp(
                    packageName = pkg,
                    label = label,
                    versionName = pi.versionName?.takeIf { it.isNotBlank() } ?: "1.0",
                    versionCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong(),
                    icon = icon,
                    apkPaths = paths,
                    totalBytes = total,
                    isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                )
            )
        }

        val collator = Collator.getInstance(Locale("id", "ID")).apply { strength = Collator.PRIMARY }
        result.sortWith { a, b ->
            if (a.isSystem != b.isSystem) {
                if (a.isSystem) 1 else -1
            } else {
                collator.compare(a.label, b.label)
            }
        }
        result
    }
}
