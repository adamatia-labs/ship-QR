package com.snipqr.app.qr

import java.net.URI

sealed interface ParsedQrKind {
    data class Url(
        val fullUrl: String,
        val hostPreview: String
    ) : ParsedQrKind

    data class Wifi(
        val ssid: String,
        val password: String,
        val securityType: String,
        val rawValue: String
    ) : ParsedQrKind

    data class PaymentUri(
        val schemeLabel: String,
        val rawUri: String
    ) : ParsedQrKind

    data class PlainText(
        val preview: String,
        val fullText: String
    ) : ParsedQrKind
}

object QrPayloadParser {

    fun parse(rawValue: String): ParsedQrKind {
        val trimmed = rawValue.trim()

        if (trimmed.startsWith("WIFI:", ignoreCase = true)) {
            parseWifi(trimmed)?.let { return it }
        }

        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            val host = extractHostPreview(trimmed)
            return ParsedQrKind.Url(fullUrl = trimmed, hostPreview = host)
        }

        if (trimmed.startsWith("upi://", ignoreCase = true)) {
            return ParsedQrKind.PaymentUri(schemeLabel = "UPI Payment", rawUri = trimmed)
        }

        val oneLine = trimmed.replace('\n', ' ').replace('\r', ' ')
        val preview = if (oneLine.length > 52) "${oneLine.take(52)}…" else oneLine
        return ParsedQrKind.PlainText(preview = preview, fullText = trimmed)
    }

    private fun extractHostPreview(url: String): String {
        return try {
            val uri = URI(url)
            val host = uri.host ?: return url.take(40)
            val path = uri.path?.takeIf { it.isNotEmpty() && it != "/" } ?: ""
            val shortPath = if (path.length > 18) "${path.take(18)}…" else path
            "$host$shortPath"
        } catch (_: Exception) {
            url.removePrefix("https://").removePrefix("http://").take(40)
        }
    }

    private fun parseWifi(raw: String): ParsedQrKind.Wifi? {
        val body = raw.substring(5)
        val fields = mutableMapOf<String, String>()
        val token = StringBuilder()
        var escaped = false

        val tokens = mutableListOf<String>()
        for (ch in body) {
            if (escaped) {
                token.append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == ';') {
                tokens.add(token.toString())
                token.clear()
            } else {
                token.append(ch)
            }
        }
        if (token.isNotEmpty()) {
            tokens.add(token.toString())
        }

        for (part in tokens) {
            val colonIdx = part.indexOf(':')
            if (colonIdx > 0) {
                val key = part.substring(0, colonIdx).uppercase()
                val value = part.substring(colonIdx + 1)
                fields[key] = value
            }
        }

        val ssid = fields["S"]?.takeIf { it.isNotBlank() } ?: return null
        val password = fields["P"].orEmpty()
        val security = fields["T"].orEmpty().ifBlank { "OPEN" }
        return ParsedQrKind.Wifi(
            ssid = ssid,
            password = password,
            securityType = security,
            rawValue = raw
        )
    }
}
