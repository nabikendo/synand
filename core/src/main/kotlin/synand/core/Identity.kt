package synand.core

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64
import java.util.Date

/**
 * Identidade permanente de um aparelho: um par de chaves e um certificado autoassinado.
 * O outro aparelho nos reconhece pela [fingerprint], trocada no pareamento por QR Code.
 */
class Identity(val privateKey: PrivateKey, val certificate: X509Certificate) {
    val fingerprint: String = fingerprintOf(certificate)

    fun encode(): ByteArray {
        val key = privateKey.encoded
        val cert = certificate.encoded
        return ByteBuffer.allocate(4 + key.size + cert.size).putInt(key.size).put(key).put(cert).array()
    }

    companion object {
        fun generate(): Identity {
            val keys = KeyPairGenerator.getInstance("EC")
                .apply { initialize(ECGenParameterSpec("secp256r1"), SecureRandom()) }
                .generateKeyPair()
            val name = X500Name("CN=Synand")
            val holder = JcaX509v3CertificateBuilder(
                name,
                BigInteger(127, SecureRandom()).add(BigInteger.ONE),
                Date.from(Instant.parse("2020-01-01T00:00:00Z")),
                Date.from(Instant.parse("2120-01-01T00:00:00Z")),
                name,
                keys.public,
            ).build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private))
            return Identity(keys.private, parseCertificate(holder.encoded))
        }

        fun decode(bytes: ByteArray): Identity {
            val buffer = ByteBuffer.wrap(bytes)
            val key = ByteArray(buffer.getInt()).also { buffer.get(it) }
            val cert = ByteArray(buffer.remaining()).also { buffer.get(it) }
            return Identity(
                KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(key)),
                parseCertificate(cert),
            )
        }

        private fun parseCertificate(der: ByteArray) =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }
}

fun fingerprintOf(certificate: X509Certificate): String =
    base64Url(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))

internal fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

internal fun fromBase64Url(text: String): ByteArray? =
    try {
        Base64.getUrlDecoder().decode(text)
    } catch (_: IllegalArgumentException) {
        null
    }
