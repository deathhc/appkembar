package com.appkembar.cloner.engine

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Calendar
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipFile

/**
 * Rebuilds an APK from scratch:
 *  - replaces selected entries (the rewritten AndroidManifest.xml)
 *  - removes the old v1 signature files
 *  - stores uncompressed entries with proper alignment (resources.arsc 4 bytes, native libs 16 KB)
 *
 * Rebuilding is needed because the manifest size changes and because the old signing block is
 * stripped before the APK is signed again.
 */
internal object ZipRepackager {

    private const val LOCAL_HEADER_SIG = 0x04034b50
    private const val CENTRAL_HEADER_SIG = 0x02014b50
    private const val EOCD_SIG = 0x06054b50
    private const val METHOD_STORED = 0
    private const val METHOD_DEFLATED = 8
    private const val SO_ALIGNMENT = 16384

    private class CentralEntry(
        val nameBytes: ByteArray,
        val method: Int,
        val flags: Int,
        val crc: Long,
        val compressedSize: Long,
        val size: Long,
        val localOffset: Long
    )

    private class CountingOutput(private val out: OutputStream) : OutputStream() {
        var written: Long = 0
            private set

        override fun write(b: Int) {
            out.write(b)
            written++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            written += len
        }

        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    fun rebuild(source: File, target: File, replacements: Map<String, ByteArray>) {
        val calendar = Calendar.getInstance()
        val dosTime = ((calendar.get(Calendar.HOUR_OF_DAY) shl 11) or
            (calendar.get(Calendar.MINUTE) shl 5) or
            (calendar.get(Calendar.SECOND) / 2)) and 0xFFFF
        val dosDate = (((calendar.get(Calendar.YEAR) - 1980).coerceIn(0, 127) shl 9) or
            ((calendar.get(Calendar.MONTH) + 1) shl 5) or
            calendar.get(Calendar.DAY_OF_MONTH)) and 0xFFFF

        val central = ArrayList<CentralEntry>()
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        try {
            ZipFile(source).use { zip ->
                val sourceEntries = ArrayList<Pair<String, java.util.zip.ZipEntry>>()
                val enumeration = zip.entries()
                while (enumeration.hasMoreElements()) {
                    val ze = enumeration.nextElement()
                    if (ze.isDirectory) continue
                    if (isSignatureFile(ze.name)) continue
                    sourceEntries.add(ze.name to ze)
                }

                target.parentFile?.mkdirs()
                CountingOutput(BufferedOutputStream(FileOutputStream(target), 64 * 1024)).use { out ->
                    for ((name, ze) in sourceEntries) {
                        val replacement = replacements[name]
                        val data = replacement ?: zip.getInputStream(ze).use { it.readBytes() }
                        val sourceMethod = ze.method
                        val method = when (sourceMethod) {
                            METHOD_STORED -> METHOD_STORED
                            else -> METHOD_DEFLATED
                        }

                        val crc = CRC32().apply { update(data) }.value
                        val payload: ByteArray
                        if (method == METHOD_STORED) {
                            payload = data
                        } else {
                            deflater.reset()
                            deflater.setInput(data)
                            deflater.finish()
                            val compressed = ByteArrayOutputStream(data.size.coerceAtLeast(64))
                            val buffer = ByteArray(32 * 1024)
                            while (!deflater.finished()) {
                                val n = deflater.deflate(buffer)
                                if (n > 0) compressed.write(buffer, 0, n)
                            }
                            payload = compressed.toByteArray()
                        }

                        val nameBytes = name.toByteArray(Charsets.UTF_8)
                        val flags = if (name.any { it.code > 0x7F }) 0x0800 else 0

                        val alignment = when {
                            method != METHOD_STORED -> 1
                            name.endsWith(".so") -> SO_ALIGNMENT
                            else -> 4
                        }
                        val headerWithoutExtra = out.written + 30 + nameBytes.size
                        val pad = ((alignment - (headerWithoutExtra % alignment)) % alignment).toInt()

                        val localOffset = out.written
                        val header = ByteBufferLe(30 + nameBytes.size)
                        header.u32(LOCAL_HEADER_SIG.toLong())
                        header.u16(20) // version needed
                        header.u16(flags)
                        header.u16(method)
                        header.u16(dosTime)
                        header.u16(dosDate)
                        header.u32(crc)
                        header.u32(payload.size.toLong())
                        header.u32(data.size.toLong())
                        header.u16(nameBytes.size)
                        header.u16(pad)
                        header.bytes(nameBytes)
                        // Zero padding inside the local extra field keeps the data aligned.
                        out.write(header.array())
                        if (pad > 0) out.write(ByteArray(pad))
                        out.write(payload)

                        central.add(
                            CentralEntry(
                                nameBytes = nameBytes,
                                method = method,
                                flags = flags,
                                crc = crc,
                                compressedSize = payload.size.toLong(),
                                size = data.size.toLong(),
                                localOffset = localOffset
                            )
                        )
                    }

                    val centralStart = out.written
                    for (c in central) {
                        val b = ByteBufferLe(46 + c.nameBytes.size)
                        b.u32(CENTRAL_HEADER_SIG.toLong())
                        b.u16(20) // version made by
                        b.u16(20) // version needed
                        b.u16(c.flags)
                        b.u16(c.method)
                        b.u16(dosTime)
                        b.u16(dosDate)
                        b.u32(c.crc)
                        b.u32(c.compressedSize)
                        b.u32(c.size)
                        b.u16(c.nameBytes.size)
                        b.u16(0) // extra length
                        b.u16(0) // comment length
                        b.u16(0) // disk number start
                        b.u16(0) // internal attributes
                        b.u32(0) // external attributes
                        b.u32(c.localOffset)
                        b.bytes(c.nameBytes)
                        out.write(b.array())
                    }
                    val centralSize = out.written - centralStart

                    val eocd = ByteBufferLe(22)
                    eocd.u32(EOCD_SIG.toLong())
                    eocd.u16(0) // this disk
                    eocd.u16(0) // disk with central directory
                    eocd.u16(central.size)
                    eocd.u16(central.size)
                    eocd.u32(centralSize)
                    eocd.u32(centralStart)
                    eocd.u16(0) // comment length
                    out.write(eocd.array())
                    out.flush()
                }
            }
        } finally {
            deflater.end()
        }
    }

    fun isSignatureFile(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val upper = name.uppercase(Locale.ROOT)
        return upper == "META-INF/MANIFEST.MF" ||
            upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA") ||
            upper.endsWith(".EC") || upper.startsWith("META-INF/SIG-")
    }

    private class ByteBufferLe(size: Int) {
        private val data = ByteArray(size)
        private var pos = 0

        fun u16(v: Int) {
            data[pos++] = (v and 0xFF).toByte()
            data[pos++] = ((v ushr 8) and 0xFF).toByte()
        }

        fun u32(v: Long) {
            data[pos++] = (v and 0xFF).toByte()
            data[pos++] = ((v ushr 8) and 0xFF).toByte()
            data[pos++] = ((v ushr 16) and 0xFF).toByte()
            data[pos++] = ((v ushr 24) and 0xFF).toByte()
        }

        fun bytes(b: ByteArray) {
            System.arraycopy(b, 0, data, pos, b.size)
            pos += b.size
        }

        fun array(): ByteArray = data
    }
}
