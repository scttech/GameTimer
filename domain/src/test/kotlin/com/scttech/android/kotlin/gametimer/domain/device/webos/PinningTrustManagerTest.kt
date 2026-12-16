package com.scttech.android.kotlin.gametimer.domain.device.webos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

private const val CERT_A = """-----BEGIN CERTIFICATE-----
MIIDETCCAfmgAwIBAgIUWveLs4E4IfnKjIlQACDM2AQnw9swDQYJKoZIhvcNAQEL
BQAwFzEVMBMGA1UEAwwMd2Vib3MtdGVzdC1hMCAXDTI2MTIxNTE4MTEwMloYDzIx
MjYxMTIxMTgxMTAyWjAXMRUwEwYDVQQDDAx3ZWJvcy10ZXN0LWEwggEiMA0GCSqG
SIb3DQEBAQUAA4IBDwAwggEKAoIBAQCV8J9m+6EkvDpssh/oON4qgjqmRHSOo/kL
nEoJ3H90bcOD53hRWg2mtHIlnh/zs12GvIWRXXWyAHrhYzc9URegYg0sn5vRNJjP
ZuLx+nJip0jKlfu5l+YAtIcH37nKSc7ghKreMrjXk/njTHa3PNgIdPgncbSazd14
nNVsRN1bac+qQsAo2UKGuquoiKb3r1ysTpx/5LuQZrs8L8v1EJzqL5DPowXuMUL0
5EstapbYDYGHbfMlZY4gTmr356qsl0YVfxxoQ1aWLHYxjWrzKj7i42+hI3OldKWf
pJuTgPU5bpm2QZcYb0rVbzF1ldjz0ANiLkUhMYIwIFsspsZJcwvVAgMBAAGjUzBR
MB0GA1UdDgQWBBTGwZQx0WcmJisDnE2ETrKxFEtTRzAfBgNVHSMEGDAWgBTGwZQx
0WcmJisDnE2ETrKxFEtTRzAPBgNVHRMBAf8EBTADAQH/MA0GCSqGSIb3DQEBCwUA
A4IBAQBedGPrxrYxHkuX5zGRRDtTm6TDBf00wENkZRuusouKp7+1qDen1ILzeMqp
RSqamu0kMHLZbMXUbWSakOJoaUHXzLl5PO8tKmZG4i4a1dpx9ienHX+TpACnEdGH
dS4VEo2SodLQGZl1jNaDt1D3SaAlqIW7ggdN/3xNy4dxTkNSGbAh2bkm42Jq3qbp
SDlrOaf30uavNrEOLkc2uUnuSTCex3AsVySb0E7X6CwXIdiS1Ii+5Po+DGXHz4xC
Sht8c6Heg8V6ItaGEIgxxocmj+X6iwLNQDjfKP3y6RFyAVeGSXRvu0uRI/+DqGpd
H2mG63vMVn6RvWo49Thn8srjYL0v
-----END CERTIFICATE-----"""

private const val CERT_B = """-----BEGIN CERTIFICATE-----
MIIDETCCAfmgAwIBAgIUP9eXIbA/EKOYOTlHE+fxd+1oZwIwDQYJKoZIhvcNAQEL
BQAwFzEVMBMGA1UEAwwMd2Vib3MtdGVzdC1iMCAXDTI2MTIxNTE4MTEwMloYDzIx
MjYxMTIxMTgxMTAyWjAXMRUwEwYDVQQDDAx3ZWJvcy10ZXN0LWIwggEiMA0GCSqG
SIb3DQEBAQUAA4IBDwAwggEKAoIBAQCo7DHKNdmO8RJnjxnt8PYY2t4wDQMdHzzQ
u8ltjmD8RWoAE/jx7D67atfSjv+KgZFAsMm50KEMnyr6oHPGX9yXLCiqeADqFZS9
R2xxKwYN6d8+eXQTDmLcVJ5AIBKatDNVhnFm8Kn0JODyT3KYlBe6bVz0fbHBTTga
VOFzthGzycx5PgnBkDPnjHxdnuvMgqVdOojaGMdy5neOFFkGbPd0ufpvnpQ7d8cp
pQgMAL52nRSKMG8sdeX/CY5SohXF1Pc+m8NmR2QgKTkvmR63BKRq7kRumwViJAoy
iKtVNcZvtnKYRfrZjVAzprS7ljWGFjHa5deDz+doDpHaJQlGCn4JAgMBAAGjUzBR
MB0GA1UdDgQWBBT71QG67U5jeThRPoKuL4zQ6sB9HTAfBgNVHSMEGDAWgBT71QG6
7U5jeThRPoKuL4zQ6sB9HTAPBgNVHRMBAf8EBTADAQH/MA0GCSqGSIb3DQEBCwUA
A4IBAQBOOBhPDJy7wAe9rYbkTPsC0zaagfGDwX4EOWcCGNoLU3muFf5d5ZDyeqdp
zKKuIXIMmZrOFGc33jQuV0dVWXgJ6ytx5zaF+TWEiHRItIDwF7tDYXReftffyyn/
5uqyR6+QFBpKZ1nWvDgEsCks01Eniuu7wxjMz4jWqZvCVwH+kZO3bC8PIV9sdbGK
i3XWsCeMun6/FJ4Q7y32aMETpVU3qdxiV/iHW7XBcweGhdkwFITQu2VW0HXlzsBW
YeTpI5Ky2TSKFmDuAN5lKuF7iyhAgfz7kDQKx1VdBTMGgWkGSaSCZ3PEvK9QjJ0J
PFWP0jEacA3Qsau4foCe5cm4Qan9
-----END CERTIFICATE-----"""

private fun cert(pem: String): X509Certificate =
    CertificateFactory.getInstance("X.509").generateCertificate(pem.byteInputStream()) as X509Certificate

/** The pin is what authenticates a TV that has only a self-signed certificate, so it must be strict. */
class PinningTrustManagerTest {
    private val a = cert(CERT_A)
    private val b = cert(CERT_B)

    @Test
    fun `with no pin yet any certificate is accepted and its fingerprint recorded`() {
        val trust = PinningTrustManager(pinned = null)
        trust.checkServerTrusted(arrayOf(a), "RSA")
        assertEquals(PinningTrustManager.fingerprint(a), trust.seen.get())
        assertFalse(trust.mismatch)
    }

    @Test
    fun `the pinned certificate is accepted`() {
        val trust = PinningTrustManager(PinningTrustManager.fingerprint(a))
        trust.checkServerTrusted(arrayOf(a), "RSA")
        assertFalse(trust.mismatch)
    }

    @Test
    fun `a different certificate is refused and flagged`() {
        val trust = PinningTrustManager(PinningTrustManager.fingerprint(a))
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(b), "RSA") }
        assertTrue(trust.mismatch)
    }

    @Test
    fun `an empty chain is refused`() {
        assertThrows(CertificateException::class.java) { PinningTrustManager(null).checkServerTrusted(emptyArray(), "RSA") }
        assertThrows(CertificateException::class.java) { PinningTrustManager(null).checkServerTrusted(null, "RSA") }
    }

    @Test
    fun `the pin compares hex case-insensitively`() {
        val trust = PinningTrustManager(PinningTrustManager.fingerprint(a).uppercase())
        trust.checkServerTrusted(arrayOf(a), "RSA")
    }

    @Test
    fun `fingerprints are 64 hex characters and differ per certificate`() {
        val fa = PinningTrustManager.fingerprint(a)
        assertEquals(64, fa.length)
        assertTrue(fa != PinningTrustManager.fingerprint(b))
    }

    @Test
    fun `it trusts no client certificates and advertises no issuers`() {
        val trust = PinningTrustManager(null)
        assertThrows(CertificateException::class.java) { trust.checkClientTrusted(arrayOf(a), "RSA") }
        assertEquals(0, trust.acceptedIssuers.size)
        assertNull(trust.seen.get())
    }
}
