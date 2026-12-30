package com.snipqr.app.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrPayloadParserTest {

    @Test
    fun parsesHttpsUrlWithAntiPhishingHostPreview() {
        val parsed = QrPayloadParser.parse("https://pay.example.com/checkout/session?id=12345")
        assertTrue(parsed is ParsedQrKind.Url)
        val url = parsed as ParsedQrKind.Url
        assertEquals("https://pay.example.com/checkout/session?id=12345", url.fullUrl)
        assertTrue(url.hostPreview.startsWith("pay.example.com"))
    }

    @Test
    fun parsesWifiQrWithEscapedCharacters() {
        val parsed = QrPayloadParser.parse("WIFI:T:WPA;S:Cafe\\_Guest;P:pass\\;1234;;")
        assertTrue(parsed is ParsedQrKind.Wifi)
        val wifi = parsed as ParsedQrKind.Wifi
        assertEquals("Cafe_Guest", wifi.ssid)
        assertEquals("pass;1234", wifi.password)
        assertEquals("WPA", wifi.securityType)
    }

    @Test
    fun parsesUpiPaymentUri() {
        val parsed = QrPayloadParser.parse("upi://pay?pa=merchant@okaxis&pn=CoffeeShop&am=150")
        assertTrue(parsed is ParsedQrKind.PaymentUri)
        val payment = parsed as ParsedQrKind.PaymentUri
        assertEquals("UPI Payment", payment.schemeLabel)
    }

    @Test
    fun fallsBackToPlainTextWithTruncatedPreview() {
        val raw = "OTP-CODE-998877-long-payload-for-verification-check-01234567890"
        val parsed = QrPayloadParser.parse(raw)
        assertTrue(parsed is ParsedQrKind.PlainText)
        val text = parsed as ParsedQrKind.PlainText
        assertEquals(raw, text.fullText)
        assertTrue(text.preview.length <= 53)
    }
}
