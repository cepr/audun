package com.audun.solar.update

import android.content.Context
import com.audun.solar.R
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * TLS for the update check. GitHub's release downloads chain to Let's Encrypt's ISRG Root X1,
 * which Android only trusts from 7.1.1 on, so the Android 5 tablet would refuse them. This trusts
 * the system CAs and, failing those, a few roots shipped in res/raw.
 */
object GithubTls {
    private val BUNDLED = intArrayOf(R.raw.isrg_root_x1, R.raw.usertrust_ecc, R.raw.usertrust_rsa)

    @Volatile private var factory: SSLSocketFactory? = null

    fun socketFactory(context: Context): SSLSocketFactory =
        factory ?: synchronized(this) { factory ?: build(context).also { factory = it } }

    private fun build(context: Context): SSLSocketFactory {
        val system = trustManager(null)
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        val cf = CertificateFactory.getInstance("X.509")
        for (id in BUNDLED) {
            context.resources.openRawResource(id).use { input ->
                val cert = cf.generateCertificate(input) as X509Certificate
                store.setCertificateEntry(cert.subjectX500Principal.name, cert)
            }
        }
        val bundled = trustManager(store)
        val combined = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
                system.checkClientTrusted(chain, authType)

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                try {
                    system.checkServerTrusted(chain, authType)
                } catch (e: CertificateException) {
                    bundled.checkServerTrusted(chain, authType)
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> =
                system.acceptedIssuers + bundled.acceptedIssuers
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(combined), null) }.socketFactory
    }

    private fun trustManager(store: KeyStore?): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(store)
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }
}
