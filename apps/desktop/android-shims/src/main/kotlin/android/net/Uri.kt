// SPDX-License-Identifier: GPL-3.0-or-later
package android.net

import java.io.ByteArrayOutputStream

/**
 * Desktop stand-in for android.net.Uri, enough for Bitchat's verification links (bitchat://verify?...).
 * Encoding and decoding follow Android: Uri.encode keeps letters, digits and "_-!.~'()*", and
 * getQueryParameter decodes %XX and '+' as a space.
 */
class Uri private constructor(private val text: String) {
    val scheme: String? get() = SCHEME.find(text)?.groupValues?.get(1)
    val host: String? get() = AUTHORITY.find(text)?.groupValues?.get(1)?.substringAfterLast('@')?.substringBefore(':')
    val query: String? get() = text.substringBefore('#').substringAfter('?', "").ifEmpty { null }

    fun getQueryParameter(key: String): String? {
        for (pair in (query ?: return null).split('&')) {
            val name = decode(pair.substringBefore('='), plusIsSpace = true)
            if (name == key) return decode(pair.substringAfter('=', ""), plusIsSpace = true)
        }
        return null
    }

    override fun toString() = text
    override fun equals(other: Any?) = other is Uri && other.text == text
    override fun hashCode() = text.hashCode()

    class Builder {
        private var scheme: String? = null
        private var authority: String? = null
        private var path = ""
        private val query = StringBuilder()

        fun scheme(value: String) = apply { scheme = value }
        fun authority(value: String) = apply { authority = encode(value, "@:") }
        fun path(value: String) = apply { path = encode(value, "/") }
        fun appendQueryParameter(key: String, value: String?) = apply {
            if (query.isNotEmpty()) query.append('&')
            query.append(encode(key)).append('=').append(encode(value ?: ""))
        }

        fun build(): Uri {
            val out = StringBuilder()
            scheme?.let { out.append(it).append(':') }
            authority?.let { out.append("//").append(it) }
            out.append(path)
            if (query.isNotEmpty()) out.append('?').append(query)
            return Uri(out.toString())
        }
    }

    companion object {
        private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
        private val AUTHORITY = Regex("^[A-Za-z][A-Za-z0-9+.-]*://([^/?#]*)")
        private const val UNRESERVED = "_-!.~'()*"

        @JvmStatic fun parse(text: String) = Uri(text)

        @JvmStatic @JvmOverloads
        fun encode(value: String, allow: String = ""): String {
            val out = StringBuilder()
            for (byte in value.toByteArray(Charsets.UTF_8)) {
                val c = (byte.toInt() and 0xFF).toChar()
                if (c.code < 0x80 && (c.isLetterOrDigit() || c in UNRESERVED || c in allow)) out.append(c)
                else out.append('%').append("0123456789ABCDEF"[(byte.toInt() shr 4) and 0xF]).append("0123456789ABCDEF"[byte.toInt() and 0xF])
            }
            return out.toString()
        }

        @JvmStatic fun decode(value: String): String = decode(value, plusIsSpace = false)

        private fun decode(value: String, plusIsSpace: Boolean): String {
            val bytes = ByteArrayOutputStream()
            var i = 0
            while (i < value.length) {
                val c = value[i]
                val hex = if (c == '%' && i + 2 < value.length) value.substring(i + 1, i + 3).toIntOrNull(16) else null
                when {
                    hex != null -> { bytes.write(hex); i += 3 }
                    c == '+' && plusIsSpace -> { bytes.write(' '.code); i++ }
                    else -> { bytes.write(c.toString().toByteArray(Charsets.UTF_8)); i++ }
                }
            }
            return bytes.toString(Charsets.UTF_8)
        }
    }
}
