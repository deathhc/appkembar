package com.appkembar.cloner.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A clone created by AppKembar. The generated APKs live in `files/clones/<clonePackage>/`. */
data class CloneRecord(
    val clonePackage: String,
    val sourcePackage: String,
    val sourceLabel: String,
    val cloneLabel: String,
    val cloneNumber: Int,
    val versionName: String,
    val createdAt: Long,
    val baseApk: String,
    val splitApks: List<String>,
    val totalBytes: Long,
    val lastError: String? = null
) {
    fun apkFiles(): List<String> = listOf(baseApk) + splitApks

    fun directory(context: Context): File = File(File(context.filesDir, CLONES_DIR), clonePackage)

    fun hasApkFiles(context: Context): Boolean {
        val dir = directory(context)
        return apkFiles().all { File(dir, it).isFile }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("clonePackage", clonePackage)
        put("sourcePackage", sourcePackage)
        put("sourceLabel", sourceLabel)
        put("cloneLabel", cloneLabel)
        put("cloneNumber", cloneNumber)
        put("versionName", versionName)
        put("createdAt", createdAt)
        put("baseApk", baseApk)
        put("splitApks", JSONArray(splitApks))
        put("totalBytes", totalBytes)
        if (lastError != null) put("lastError", lastError)
    }

    companion object {
        const val CLONES_DIR = "clones"

        fun fromJson(o: JSONObject): CloneRecord? {
            return try {
                val splits = o.optJSONArray("splitApks") ?: JSONArray()
                val list = ArrayList<String>(splits.length())
                for (i in 0 until splits.length()) list.add(splits.getString(i))
                CloneRecord(
                    clonePackage = o.getString("clonePackage"),
                    sourcePackage = o.getString("sourcePackage"),
                    sourceLabel = o.optString("sourceLabel"),
                    cloneLabel = o.getString("cloneLabel"),
                    cloneNumber = o.optInt("cloneNumber", 1),
                    versionName = o.optString("versionName", "1.0"),
                    createdAt = o.optLong("createdAt", 0L),
                    baseApk = o.optString("baseApk", "base.apk"),
                    splitApks = list,
                    totalBytes = o.optLong("totalBytes", 0L),
                    lastError = if (o.has("lastError")) o.optString("lastError") else null
                )
            } catch (e: Exception) {
                null
            }
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024) return String.format(java.util.Locale.US, "%.0f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024) return String.format(java.util.Locale.US, "%.1f MB", mb)
            return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
        }
    }
}
