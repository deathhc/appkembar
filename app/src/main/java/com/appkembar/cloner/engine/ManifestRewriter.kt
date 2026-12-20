package com.appkembar.cloner.engine

/**
 * Rewrites a compiled AndroidManifest.xml so the APK can be installed as a separate app:
 *
 *  - `package` becomes [newPackage]
 *  - relative component class names (`.MainActivity`) are expanded to absolute names in the
 *    ORIGINAL package, because the DEX classes keep their original names
 *  - `sharedUserId` is removed (the clone is signed with a different key)
 *  - the launcher label becomes [newLabel] (base APK only)
 *  - every other occurrence of the old package name (provider authorities, permissions, process
 *    names, task affinities, ...) is replaced with the new package name
 */
internal object ManifestRewriter {

    const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    private val COMPONENT_ELEMENTS = setOf(
        "application", "activity", "activity-alias", "service", "receiver", "provider", "instrumentation"
    )

    /** Attributes on component elements that hold a class name. */
    private val CLASS_ATTRS = setOf(
        "name", "targetActivity", "backupAgent", "manageSpaceActivity", "appComponentFactory",
        "parentActivityName"
    )

    /** Reads the `package` attribute from a compiled manifest. */
    fun readPackage(manifest: ByteArray): String? {
        val doc = Axml.parse(manifest)
        val strings = doc.strings
        for (n in doc.nodes) {
            if (n !is Axml.Node.StartElement) continue
            if (strings.getOrNull(n.name) != "manifest") continue
            for (a in n.attrs) {
                if (a.ns == Axml.NO_INDEX && strings.getOrNull(a.name) == "package") {
                    return strings.getOrNull(if (a.rawValue >= 0) a.rawValue else a.data)
                }
            }
        }
        return null
    }

    fun rewrite(manifest: ByteArray, oldPackage: String, newPackage: String, newLabel: String?): ByteArray {
        val doc = Axml.parse(manifest)
        val strings = doc.strings
        val originalCount = strings.size
        val androidNs = strings.indexOf(ANDROID_NS)
        val protectedIndices = HashSet<Int>()

        fun addString(value: String): Int {
            strings.add(value)
            return strings.size - 1
        }

        fun attrString(a: Axml.Attr): String? =
            strings.getOrNull(if (a.rawValue >= 0) a.rawValue else a.data)

        fun setStringAttr(a: Axml.Attr, index: Int) {
            a.rawValue = index
            a.dataType = Axml.TYPE_STRING
            a.data = index
        }

        val startElements = doc.nodes.filterIsInstance<Axml.Node.StartElement>()

        // 1. <manifest package="...">, sharedUserId and component class names.
        for (el in startElements) {
            val elementName = strings.getOrNull(el.name) ?: continue

            if (elementName == "manifest") {
                val iterator = el.attrs.iterator()
                while (iterator.hasNext()) {
                    val a = iterator.next()
                    val attrName = strings.getOrNull(a.name) ?: continue
                    if (a.ns == Axml.NO_INDEX && attrName == "package") {
                        setStringAttr(a, addString(newPackage))
                    } else if (a.ns == androidNs && (attrName == "sharedUserId" || attrName == "sharedUserMaxSdkVersion")) {
                        iterator.remove()
                    }
                }
            }

            if (elementName in COMPONENT_ELEMENTS) {
                for (a in el.attrs) {
                    val attrName = strings.getOrNull(a.name) ?: continue
                    if (a.ns != androidNs || attrName !in CLASS_ATTRS) continue

                    // Protect the original string from the global package rename.
                    if (a.rawValue >= 0) protectedIndices.add(a.rawValue)
                    if (a.dataType == Axml.TYPE_STRING) protectedIndices.add(a.data)

                    val value = attrString(a) ?: continue
                    val absolute = when {
                        value.startsWith(".") -> oldPackage + value
                        !value.contains('.') -> "$oldPackage.$value"
                        else -> value
                    }
                    setStringAttr(a, addString(absolute))
                }
            }
        }

        // 2. Launcher label: override the label of <application> and every <activity> /
        //    <activity-alias> that declares one, because launchers prefer the label of the
        //    launcher activity over the application label.
        if (newLabel != null) {
            var labelIndex = -1
            for (el in startElements) {
                val elementName = strings.getOrNull(el.name) ?: continue
                if (elementName != "application" && elementName != "activity" && elementName != "activity-alias") continue
                val labelAttr = el.attrs.firstOrNull {
                    it.ns == androidNs && strings.getOrNull(it.name) == "label"
                } ?: continue
                if (labelIndex < 0) labelIndex = addString(newLabel)
                setStringAttr(labelAttr, labelIndex)
            }
        }

        // 3. Rename the old package in every original string that is not a class name.
        for (i in 0 until originalCount) {
            if (i in protectedIndices) continue
            val s = strings[i]
            if (s.contains(oldPackage)) {
                strings[i] = replacePackage(s, oldPackage, newPackage)
            }
        }

        return Axml.serialize(doc)
    }

    /** Replaces [oldPackage] with [newPackage] only on package-name boundaries. */
    fun replacePackage(value: String, oldPackage: String, newPackage: String): String {
        val sb = StringBuilder(value.length + 16)
        var i = 0
        while (i < value.length) {
            val idx = value.indexOf(oldPackage, i)
            if (idx < 0) {
                sb.append(value, i, value.length)
                break
            }
            val end = idx + oldPackage.length
            val beforeOk = idx == 0 || !isIdentChar(value[idx - 1])
            val afterOk = end == value.length || !isIdentChar(value[end])
            if (beforeOk && afterOk) {
                sb.append(value, i, idx).append(newPackage)
                i = end
            } else {
                // Not a real boundary: copy up to the first char of this match and keep scanning.
                sb.append(value, i, idx + 1)
                i = idx + 1
            }
        }
        return sb.toString()
    }

    private fun isIdentChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'
}
