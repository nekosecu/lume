package tv.lume.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Plain GET requests with nothing about the device or the user in them, and files written whole or not at all. */
object Http {
    const val MAX_JSON = 6 * 1024 * 1024
    const val MAX_IMAGE = 8 * 1024 * 1024

    open class Status(val code: Int) : IOException("HTTP $code")

    /** The server answered, but not with the thing asked for. Unlike a lost connection, asking again won't help. */
    class Missing(code: Int) : Status(code)

    fun encode(text: String): String = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    fun <T> open(url: String, headers: Map<String, String> = emptyMap(), read: (InputStream) -> T): T {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 12_000
            // Android's default names the TV's model and firmware.
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            headers.forEach(conn::setRequestProperty)
            val code = conn.responseCode
            if (code == 404 || code == 410) throw Missing(code)
            if (code != 200) throw Status(code)
            return conn.inputStream.use(read)
        } finally {
            conn.disconnect()
        }
    }

    fun bytes(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw IOException("Reply too large")
            out.write(buffer, 0, n)
        }
    }

    /** A power cut mid-write leaves the old file, never half of a new one. */
    fun write(file: File, bytes: ByteArray) {
        val tmp = File.createTempFile("write", ".tmp", file.parentFile)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) throw IOException("Couldn't save ${file.name}")
        } finally {
            tmp.delete()
        }
    }
}
