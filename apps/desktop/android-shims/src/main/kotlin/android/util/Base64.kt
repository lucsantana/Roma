// SPDX-License-Identifier: GPL-3.0-or-later
package android.util

/**
 * Desktop stand-in for android.util.Base64 with the flags the shared Nostr code uses.
 * Encoding follows Android (DEFAULT wraps at 76 characters and ends with a newline); decoding is
 * as lenient as Android's: line breaks and spaces are skipped and missing padding is accepted.
 */
object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8

    @JvmStatic
    fun encodeToString(input: ByteArray, flags: Int): String = String(encode(input, flags), Charsets.US_ASCII)

    @JvmStatic
    fun encode(input: ByteArray, flags: Int): ByteArray {
        var encoder = if (flags and URL_SAFE != 0) java.util.Base64.getUrlEncoder() else java.util.Base64.getEncoder()
        if (flags and NO_PADDING != 0) encoder = encoder.withoutPadding()
        val text = String(encoder.encode(input), Charsets.US_ASCII)
        if (flags and NO_WRAP != 0) return text.toByteArray(Charsets.US_ASCII)
        val newline = if (flags and CRLF != 0) "\r\n" else "\n"
        val wrapped = text.chunked(76).joinToString("") { it + newline }
        return wrapped.toByteArray(Charsets.US_ASCII)
    }

    @JvmStatic
    fun decode(str: String, flags: Int): ByteArray {
        val clean = str.filterNot { it == '\n' || it == '\r' || it == ' ' || it == '\t' }.trimEnd('=')
        val decoder = if (flags and URL_SAFE != 0) java.util.Base64.getUrlDecoder() else java.util.Base64.getDecoder()
        try {
            return decoder.decode(clean + "=".repeat((4 - clean.length % 4) % 4))
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("bad base-64", e)
        }
    }

    @JvmStatic
    fun decode(input: ByteArray, flags: Int): ByteArray = decode(String(input, Charsets.US_ASCII), flags)
}
