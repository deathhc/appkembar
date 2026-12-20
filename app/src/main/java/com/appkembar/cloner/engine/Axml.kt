package com.appkembar.cloner.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal reader/writer for Android binary XML (AXML).
 *
 * It decodes a compiled AndroidManifest.xml into a small node model, lets callers edit the
 * string pool and element attributes, and writes a valid binary XML file back. Everything that
 * is not explicitly edited is preserved (attribute order, namespaces, line numbers, ...).
 */
internal object Axml {

    const val TYPE_STRING_POOL = 0x0001
    const val TYPE_XML = 0x0003
    const val TYPE_START_NAMESPACE = 0x0100
    const val TYPE_END_NAMESPACE = 0x0101
    const val TYPE_START_ELEMENT = 0x0102
    const val TYPE_END_ELEMENT = 0x0103
    const val TYPE_CDATA = 0x0104
    const val TYPE_RESOURCE_MAP = 0x0180

    const val TYPE_NULL = 0x00
    const val TYPE_STRING = 0x03

    const val NO_INDEX = -1

    private val LE: ByteOrder = ByteOrder.LITTLE_ENDIAN

    class AxmlException(message: String) : Exception(message)

    data class Attr(
        var ns: Int,
        var name: Int,
        var rawValue: Int,
        var dataType: Int = TYPE_NULL,
        var data: Int = 0
    )

    sealed class Node {
        data class StartNamespace(val line: Int, val comment: Int, val prefix: Int, val uri: Int) : Node()
        data class EndNamespace(val line: Int, val comment: Int, val prefix: Int, val uri: Int) : Node()

        data class StartElement(
            val line: Int,
            val comment: Int,
            val ns: Int,
            val name: Int,
            val idIndex: Int,
            val classIndex: Int,
            val styleIndex: Int,
            val attrs: MutableList<Attr>
        ) : Node()

        data class EndElement(val line: Int, val comment: Int, val ns: Int, val name: Int) : Node()
        class CData(val raw: ByteArray) : Node()
    }

    class Document(
        val strings: MutableList<String>,
        val resourceIds: IntArray,
        val nodes: MutableList<Node>
    )

    // ---------------------------------------------------------------------------------------------
    // Parsing
    // ---------------------------------------------------------------------------------------------

    fun parse(bytes: ByteArray): Document {
        if (bytes.size < 8) throw AxmlException("Berkas manifest terlalu pendek")
        val buf = ByteBuffer.wrap(bytes).order(LE)
        val type = buf.getShort(0).toInt() and 0xFFFF
        if (type != TYPE_XML) throw AxmlException("Bukan berkas XML biner Android")
        val headerSize = buf.getShort(2).toInt() and 0xFFFF
        val totalSize = buf.getInt(4)

        var strings: MutableList<String>? = null
        var resourceIds = IntArray(0)
        val nodes = ArrayList<Node>()

        var pos = headerSize
        val end = minOf(totalSize, bytes.size)
        while (pos + 8 <= end) {
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cHeader = buf.getShort(pos + 2).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize < 8 || pos + cSize > bytes.size) {
                throw AxmlException("Chunk XML tidak valid di offset $pos")
            }
            when (cType) {
                TYPE_STRING_POOL -> strings = readStringPool(bytes, buf, pos, cHeader)
                TYPE_RESOURCE_MAP -> {
                    val count = ((cSize - cHeader).coerceAtLeast(0)) / 4
                    resourceIds = IntArray(count) { buf.getInt(pos + cHeader + it * 4) }
                }
                TYPE_START_NAMESPACE -> nodes.add(
                    Node.StartNamespace(
                        buf.getInt(pos + 8), buf.getInt(pos + 12),
                        buf.getInt(pos + 16), buf.getInt(pos + 20)
                    )
                )
                TYPE_END_NAMESPACE -> nodes.add(
                    Node.EndNamespace(
                        buf.getInt(pos + 8), buf.getInt(pos + 12),
                        buf.getInt(pos + 16), buf.getInt(pos + 20)
                    )
                )
                TYPE_START_ELEMENT -> {
                    val line = buf.getInt(pos + 8)
                    val comment = buf.getInt(pos + 12)
                    val ns = buf.getInt(pos + 16)
                    val name = buf.getInt(pos + 20)
                    val attrStart = buf.getShort(pos + 24).toInt() and 0xFFFF
                    val attrSize = buf.getShort(pos + 26).toInt() and 0xFFFF
                    val attrCount = buf.getShort(pos + 28).toInt() and 0xFFFF
                    val idIndex = buf.getShort(pos + 30).toInt() and 0xFFFF
                    val classIndex = buf.getShort(pos + 32).toInt() and 0xFFFF
                    val styleIndex = buf.getShort(pos + 34).toInt() and 0xFFFF
                    val step = if (attrSize == 0) 20 else attrSize
                    val attrs = ArrayList<Attr>(attrCount)
                    var a = pos + 16 + (if (attrStart == 0) 20 else attrStart)
                    for (i in 0 until attrCount) {
                        if (a + 20 > pos + cSize) throw AxmlException("Atribut XML terpotong")
                        attrs.add(
                            Attr(
                                ns = buf.getInt(a),
                                name = buf.getInt(a + 4),
                                rawValue = buf.getInt(a + 8),
                                dataType = buf.get(a + 15).toInt() and 0xFF,
                                data = buf.getInt(a + 16)
                            )
                        )
                        a += step
                    }
                    nodes.add(
                        Node.StartElement(line, comment, ns, name, idIndex, classIndex, styleIndex, attrs)
                    )
                }
                TYPE_END_ELEMENT -> nodes.add(
                    Node.EndElement(
                        buf.getInt(pos + 8), buf.getInt(pos + 12),
                        buf.getInt(pos + 16), buf.getInt(pos + 20)
                    )
                )
                TYPE_CDATA -> nodes.add(Node.CData(bytes.copyOfRange(pos, pos + cSize)))
                else -> Unit // Unknown chunk types are ignored.
            }
            pos += cSize
        }
        val pool = strings ?: throw AxmlException("String pool manifest tidak ditemukan")
        return Document(pool, resourceIds, nodes)
    }

    private fun readStringPool(bytes: ByteArray, buf: ByteBuffer, chunk: Int, headerSize: Int): MutableList<String> {
        val count = buf.getInt(chunk + 8)
        val flags = buf.getInt(chunk + 16)
        val stringsStart = buf.getInt(chunk + 20)
        val utf8 = (flags and 0x100) != 0
        val out = ArrayList<String>(count)
        val dataStart = chunk + stringsStart
        for (i in 0 until count) {
            val stringOffset = buf.getInt(chunk + headerSize + i * 4)
            var p = dataStart + stringOffset
            if (utf8) {
                // UTF-16 length (1 or 2 bytes) - not needed for decoding.
                val a = bytes[p].toInt() and 0xFF
                p += if (a and 0x80 != 0) 2 else 1
                // UTF-8 byte length (1 or 2 bytes).
                var len = bytes[p].toInt() and 0xFF
                p += 1
                if (len and 0x80 != 0) {
                    len = ((len and 0x7F) shl 8) or (bytes[p].toInt() and 0xFF)
                    p += 1
                }
                out.add(String(bytes, p, len, Charsets.UTF_8))
            } else {
                var len = buf.getShort(p).toInt() and 0xFFFF
                p += 2
                if (len and 0x8000 != 0) {
                    len = ((len and 0x7FFF) shl 16) or (buf.getShort(p).toInt() and 0xFFFF)
                    p += 2
                }
                val chars = CharArray(len) { buf.getChar(p + it * 2) }
                out.add(String(chars))
            }
        }
        return out
    }

    // ---------------------------------------------------------------------------------------------
    // Serialization
    // ---------------------------------------------------------------------------------------------

    fun serialize(doc: Document): ByteArray {
        val body = ByteArrayOutputStream()
        writeStringPool(body, doc.strings)
        writeResourceMap(body, doc.resourceIds)
        for (n in doc.nodes) {
            when (n) {
                is Node.StartNamespace -> body.write(namespaceChunk(TYPE_START_NAMESPACE, n.line, n.comment, n.prefix, n.uri))
                is Node.EndNamespace -> body.write(namespaceChunk(TYPE_END_NAMESPACE, n.line, n.comment, n.prefix, n.uri))
                is Node.StartElement -> body.write(startElementChunk(n))
                is Node.EndElement -> body.write(endElementChunk(n))
                is Node.CData -> body.write(n.raw)
            }
        }
        val bodyBytes = body.toByteArray()
        val out = ByteArrayOutputStream(8 + bodyBytes.size)
        val header = ByteBuffer.allocate(8).order(LE)
        header.putShort(0, TYPE_XML.toShort())
        header.putShort(2, 8)
        header.putInt(4, 8 + bodyBytes.size)
        out.write(header.array())
        out.write(bodyBytes)
        return out.toByteArray()
    }

    private fun writeResourceMap(out: ByteArrayOutputStream, ids: IntArray) {
        val size = 8 + ids.size * 4
        val b = ByteBuffer.allocate(size).order(LE)
        b.putShort(0, TYPE_RESOURCE_MAP.toShort())
        b.putShort(2, 8)
        b.putInt(4, size)
        for (i in ids.indices) b.putInt(8 + i * 4, ids[i])
        out.write(b.array())
    }

    private fun writeStringPool(out: ByteArrayOutputStream, strings: List<String>) {
        val count = strings.size
        val data = ByteArrayOutputStream()
        val offsets = IntArray(count)
        for (i in 0 until count) {
            offsets[i] = data.size()
            val utf8 = strings[i].toByteArray(Charsets.UTF_8)
            writePoolLength(data, strings[i].length)
            writePoolLength(data, utf8.size)
            data.write(utf8)
            data.write(0)
        }
        while (data.size() % 4 != 0) data.write(0)

        val headerSize = 28
        val stringsStart = headerSize + count * 4
        val dataBytes = data.toByteArray()
        val size = stringsStart + dataBytes.size
        val b = ByteBuffer.allocate(size).order(LE)
        b.putShort(0, TYPE_STRING_POOL.toShort())
        b.putShort(2, headerSize.toShort())
        b.putInt(4, size)
        b.putInt(8, count)
        b.putInt(12, 0) // styleCount
        b.putInt(16, 0x100) // UTF-8 flag, sorted flag cleared
        b.putInt(20, stringsStart)
        b.putInt(24, 0) // stylesStart
        for (i in 0 until count) b.putInt(headerSize + i * 4, offsets[i])
        val bytes = b.array()
        System.arraycopy(dataBytes, 0, bytes, stringsStart, dataBytes.size)
        out.write(bytes)
    }

    private fun writePoolLength(out: ByteArrayOutputStream, length: Int) {
        if (length > 0x7F) {
            out.write(0x80 or ((length ushr 8) and 0x7F))
            out.write(length and 0xFF)
        } else {
            out.write(length)
        }
    }

    private fun namespaceChunk(type: Int, line: Int, comment: Int, prefix: Int, uri: Int): ByteArray {
        val b = ByteBuffer.allocate(24).order(LE)
        b.putShort(0, type.toShort())
        b.putShort(2, 16)
        b.putInt(4, 24)
        b.putInt(8, line)
        b.putInt(12, comment)
        b.putInt(16, prefix)
        b.putInt(20, uri)
        return b.array()
    }

    private fun startElementChunk(n: Node.StartElement): ByteArray {
        val attrStart = 20
        val attrSize = 20
        val size = 16 + attrStart + attrSize * n.attrs.size
        val b = ByteBuffer.allocate(size).order(LE)
        b.putShort(0, TYPE_START_ELEMENT.toShort())
        b.putShort(2, 16)
        b.putInt(4, size)
        b.putInt(8, n.line)
        b.putInt(12, n.comment)
        b.putInt(16, n.ns)
        b.putInt(20, n.name)
        b.putShort(24, attrStart.toShort())
        b.putShort(26, attrSize.toShort())
        b.putShort(28, n.attrs.size.toShort())
        b.putShort(30, n.idIndex.toShort())
        b.putShort(32, n.classIndex.toShort())
        b.putShort(34, n.styleIndex.toShort())
        var off = 36
        for (a in n.attrs) {
            b.putInt(off, a.ns)
            b.putInt(off + 4, a.name)
            b.putInt(off + 8, a.rawValue)
            b.putShort(off + 12, 8) // Res_value.size
            b.put(off + 14, 0) // res0
            b.put(off + 15, a.dataType.toByte())
            b.putInt(off + 16, a.data)
            off += attrSize
        }
        return b.array()
    }

    private fun endElementChunk(n: Node.EndElement): ByteArray {
        val b = ByteBuffer.allocate(24).order(LE)
        b.putShort(0, TYPE_END_ELEMENT.toShort())
        b.putShort(2, 16)
        b.putInt(4, 24)
        b.putInt(8, n.line)
        b.putInt(12, n.comment)
        b.putInt(16, n.ns)
        b.putInt(20, n.name)
        return b.array()
    }
}
