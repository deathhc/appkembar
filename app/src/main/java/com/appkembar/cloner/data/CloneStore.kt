package com.appkembar.cloner.data

import android.content.Context
import org.json.JSONArray
import java.io.File

/** Persists the list of clones as a small JSON file in the app's private storage. */
class CloneStore(context: Context) {

    private val file = File(context.filesDir, "clones.json")

    fun load(): List<CloneRecord> {
        if (!file.isFile) return emptyList()
        return try {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            val out = ArrayList<CloneRecord>(array.length())
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { CloneRecord.fromJson(it) }?.let { out.add(it) }
            }
            out.sortedBy { it.createdAt }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(records: List<CloneRecord>) {
        try {
            val array = JSONArray()
            for (r in records) array.put(r.toJson())
            val tmp = File(file.parentFile, "clones.json.tmp")
            tmp.writeText(array.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(array.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Persistence failure is not fatal: the in-memory list stays correct.
        }
    }
}
