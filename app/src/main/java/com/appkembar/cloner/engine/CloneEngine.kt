package com.appkembar.cloner.engine

import android.content.Context
import com.appkembar.cloner.R
import com.appkembar.cloner.data.CloneRecord
import com.appkembar.cloner.data.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

class CloneException(message: String) : Exception(message)

/** Turns an installed app into a standalone, re-signed, renamed clone. */
object CloneEngine {

    data class Stage(val messageRes: Int, val progress: Int)

    data class Result(
        val baseApk: String,
        val splitApks: List<String>,
        val totalBytes: Long
    )

    /**
     * Builds the clone APK(s) for [source]. Blocking: run from a background dispatcher
     * (the function itself switches to [Dispatchers.IO]).
     */
    suspend fun createClone(
        context: Context,
        source: InstalledApp,
        clonePackage: String,
        cloneLabel: String,
        onStage: (Stage) -> Unit
    ): Result = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (source.apkPaths.isEmpty()) throw CloneException("APK sumber tidak ditemukan")

        val clonesRoot = File(appContext.filesDir, CloneRecord.CLONES_DIR)
        val outDir = File(clonesRoot, clonePackage)
        val workDir = File(appContext.cacheDir, "clone-work-${System.nanoTime()}")
        val apks = source.apkPaths.map { File(it) }
        val totalSourceBytes = apks.sumOf { it.length() }.coerceAtLeast(1L)

        try {
            onStage(Stage(R.string.stage_prepare, 3))
            if (outDir.exists()) outDir.deleteRecursively()
            if (!outDir.mkdirs()) throw CloneException("Tidak bisa membuat folder clone")
            if (!workDir.mkdirs()) throw CloneException("Tidak bisa membuat folder kerja")

            val outputs = ArrayList<String>(apks.size)
            var processedBytes = 0L

            for ((index, apk) in apks.withIndex()) {
                val isBase = index == 0
                if (!apk.isFile) throw CloneException("Berkas APK sumber hilang: ${apk.name}")

                onStage(Stage(R.string.stage_rewrite, 5 + (processedBytes * 40 / totalSourceBytes).toInt()))

                val manifestBytes = readManifest(apk)
                val oldPackage = ManifestRewriter.readPackage(manifestBytes)
                    ?: throw CloneException("Nama paket pada manifest tidak terbaca")
                val newManifest = ManifestRewriter.rewrite(manifestBytes, oldPackage, clonePackage, cloneLabel)

                val unsigned = File(workDir, "unsigned_$index.apk")
                ZipRepackager.rebuild(apk, unsigned, mapOf("AndroidManifest.xml" to newManifest))

                onStage(Stage(R.string.stage_sign, 45 + (processedBytes * 45 / totalSourceBytes).toInt()))

                val outName = if (isBase) "base.apk" else uniqueSplitName(apk.name, index, outputs)
                val signed = File(outDir, outName)
                ApkSigning.sign(appContext, unsigned, signed)
                unsigned.delete()

                if (!signed.isFile || signed.length() == 0L) {
                    throw CloneException("Gagal menandatangani ${apk.name}")
                }
                outputs.add(outName)
                processedBytes += apk.length()
                onStage(Stage(R.string.stage_save, 90 + ((index + 1) * 9 / apks.size)))
            }

            Result(
                baseApk = outputs.first(),
                splitApks = outputs.drop(1),
                totalBytes = outputs.sumOf { File(outDir, it).length() }
            )
        } catch (e: Exception) {
            outDir.deleteRecursively()
            throw e
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun readManifest(apk: File): ByteArray {
        ZipFile(apk).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml")
                ?: throw CloneException("AndroidManifest.xml tidak ada di ${apk.name}")
            return zip.getInputStream(entry).use { it.readBytes() }
        }
    }

    private fun uniqueSplitName(originalName: String, index: Int, existing: List<String>): String {
        val candidate = if (originalName.endsWith(".apk", ignoreCase = true) && originalName != "base.apk") {
            originalName
        } else {
            "split_$index.apk"
        }
        return if (candidate !in existing) candidate else "split_${index}_$candidate"
    }
}
