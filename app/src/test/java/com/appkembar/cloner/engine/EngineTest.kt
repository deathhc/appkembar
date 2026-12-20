package com.appkembar.cloner.engine

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.KeyFactory
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.zip.ZipFile

/**
 * End-to-end check of the pure-JVM part of the cloning engine on a real APK.
 * Run with: gradlew testDebugUnitTest -Dak.testApk=/path/to/app.apk
 */
class EngineTest {

    private fun asset(name: String) = File("src/main/assets", name)

    @Test
    fun replacePackageHonoursBoundaries() {
        assertEquals(
            "com.foo.bar.kembar1.provider",
            ManifestRewriter.replacePackage("com.foo.bar.provider", "com.foo.bar", "com.foo.bar.kembar1")
        )
        assertEquals(
            "com.foo.bar.kembar1:remote",
            ManifestRewriter.replacePackage("com.foo.bar:remote", "com.foo.bar", "com.foo.bar.kembar1")
        )
        // Not a package boundary: must stay untouched.
        assertEquals(
            "com.foo.barx.provider",
            ManifestRewriter.replacePackage("com.foo.barx.provider", "com.foo.bar", "com.foo.bar.kembar1")
        )
        assertEquals(
            "https://example.com/foo",
            ManifestRewriter.replacePackage("https://example.com/foo", "com.foo.bar", "com.foo.bar.kembar1")
        )
    }

    @Test
    @Suppress("DEPRECATION")
    fun cloneRealApkEndToEnd() {
        val apkPath = System.getProperty("ak.testApk").orEmpty()
        assumeTrue("Pass -Dak.testApk=/path/to/app.apk to run this test", apkPath.isNotBlank())
        val source = File(apkPath)
        assumeTrue("APK not found: $apkPath", source.isFile)

        val outDir = File("build/tmp/engine-test").apply {
            deleteRecursively()
            mkdirs()
        }

        val manifestBytes: ByteArray
        ZipFile(source).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml")
            manifestBytes = zip.getInputStream(entry).use { it.readBytes() }
        }

        val oldPackage = ManifestRewriter.readPackage(manifestBytes)
        assertTrue("manifest package must be readable", !oldPackage.isNullOrBlank())
        val newPackage = "$oldPackage.kembar1"
        val newLabel = "Test Clone"

        val rewritten = ManifestRewriter.rewrite(manifestBytes, oldPackage!!, newPackage, newLabel)

        // Verify the rewritten manifest.
        val doc = Axml.parse(rewritten)
        val strings = doc.strings
        val androidNs = strings.indexOf(ManifestRewriter.ANDROID_NS)
        val elements = doc.nodes.filterIsInstance<Axml.Node.StartElement>()
        val manifestEl = elements.first { strings[it.name] == "manifest" }
        val packageAttr = manifestEl.attrs.first { it.ns == Axml.NO_INDEX && strings[it.name] == "package" }
        assertEquals(newPackage, strings[packageAttr.data])
        assertTrue("sharedUserId must be stripped", manifestEl.attrs.none { strings[it.name] == "sharedUserId" })
        val application = elements.first { strings[it.name] == "application" }
        val label = application.attrs.first { it.ns == androidNs && strings[it.name] == "label" }
        assertEquals(newLabel, strings[label.data])
        val activity = elements.firstOrNull { strings[it.name] == "activity" }
        if (activity != null) {
            val name = activity.attrs.firstOrNull { it.ns == androidNs && strings[it.name] == "name" }
            if (name != null) {
                val cls = strings[name.data]
                assertTrue("activity class must be fully qualified: $cls", cls.contains('.'))
                assertTrue("relative class must resolve into the original package: $cls", cls.startsWith("$oldPackage.") || !cls.startsWith("."))
            }
        }
        // Provider authorities must not collide with the original app.
        for (el in elements.filter { strings[it.name] == "provider" }) {
            val authorities = el.attrs.firstOrNull { it.ns == androidNs && strings[it.name] == "authorities" }
            val value = authorities?.let { strings[if (it.rawValue >= 0) it.rawValue else it.data] }
            if (value != null && value.contains(oldPackage)) {
                assertTrue("authority not renamed: $value", value.contains(newPackage))
            }
        }

        // Rebuild the ZIP and sign it.
        val unsigned = File(outDir, "unsigned.apk")
        ZipRepackager.rebuild(source, unsigned, mapOf("AndroidManifest.xml" to rewritten))

        ZipFile(unsigned).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertTrue(names.contains("AndroidManifest.xml"))
            assertTrue(names.contains("resources.arsc"))
            assertTrue("v1 signature files must be dropped", names.none { ZipRepackager.isSignatureFile(it) })
            val count = names.size
            val originalCount = ZipFile(source).use { z ->
                z.entries().toList().count { !ZipRepackager.isSignatureFile(it.name) && !it.isDirectory }
            }
            assertEquals(originalCount, count)
        }

        val key = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(asset("clonekey.pk8").readBytes()))
        val cert = asset("clonekey.cer").inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        val signerConfig = ApkSigner.SignerConfig.Builder("KEMBAR", key, listOf(cert)).build()
        val signed = File(outDir, "signed.apk")
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(unsigned)
            .setOutputApk(signed)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setMinSdkVersion(24)
            .build()
            .sign()

        val verification = ApkVerifier.Builder(signed).build().verify()
        assertTrue("signed APK must verify: ${verification.errors}", verification.isVerified)
        assertTrue(verification.isVerifiedUsingV2Scheme || verification.isVerifiedUsingV3Scheme)
        println("ENGINE_TEST_OK package=$oldPackage -> $newPackage signed=${signed.absolutePath} size=${signed.length()}")
    }
}
