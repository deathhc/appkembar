package com.appkembar.cloner.engine

import android.content.Context
import com.android.apksig.ApkSigner
import java.io.File
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Signs rebuilt APKs with the AppKembar clone key bundled in assets. The same key is used for
 * every clone, so reinstalling a clone over an older build keeps working.
 */
internal object ApkSigning {

    private const val KEY_ASSET = "clonekey.pk8"
    private const val CERT_ASSET = "clonekey.cer"

    private var cachedKey: PrivateKey? = null
    private var cachedCert: X509Certificate? = null

    @Synchronized
    private fun loadSigner(context: Context): Pair<PrivateKey, X509Certificate> {
        cachedKey?.let { key -> cachedCert?.let { cert -> return key to cert } }

        val keyBytes = context.assets.open(KEY_ASSET).use { it.readBytes() }
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val cert = context.assets.open(CERT_ASSET).use { stream ->
            CertificateFactory.getInstance("X.509").generateCertificate(stream) as X509Certificate
        }
        cachedKey = key
        cachedCert = cert
        return key to cert
    }

    @Suppress("DEPRECATION")
    fun sign(context: Context, input: File, output: File) {
        val (key, certificate) = loadSigner(context.applicationContext)
        val signerConfig = ApkSigner.SignerConfig.Builder("KEMBAR", key, listOf(certificate)).build()
        val signer = ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setMinSdkVersion(24)
            .build()
        signer.sign()
    }
}
