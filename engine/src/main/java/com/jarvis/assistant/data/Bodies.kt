package com.jarvis.assistant.data

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Bounded reads for HTTP bodies.
 *
 * Several clients used to call `readText()` on the whole stream and truncate the resulting string
 * afterwards — which bounds the *string*, not the memory: a hostile or broken endpoint (a custom
 * AI base URL is operator-configurable, so this is not theoretical) could stream gigabytes into
 * the heap before the truncation ever ran. `WebRead` already read with a byte cap; this is that
 * pattern, shared.
 *
 * Reading stops at [maxBytes] without consuming the rest of the stream. Callers that need a
 * character limit apply it afterwards, as they always did.
 */
object Bodies {

    /** At most [maxBytes] bytes from [input]; fewer when the stream ends first. Never more. */
    fun readBounded(input: InputStream, maxBytes: Int): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        val out = ByteArrayOutputStream(minOf(maxBytes, 8 * 1024))
        val buffer = ByteArray(8 * 1024)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    /** [readBounded] as UTF-8 text. A multi-byte character split by the cap decodes as U+FFFD. */
    fun readTextBounded(input: InputStream, maxBytes: Int): String =
        String(readBounded(input, maxBytes), Charsets.UTF_8)
}
