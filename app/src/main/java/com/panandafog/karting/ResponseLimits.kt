package com.panandafog.karting

import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal const val MAX_PAGE_BYTES = 16 * 1024 * 1024
internal const val MAX_PHOTO_BYTES = 5_000_000

// Check the decoded body too. Gzip and chunked responses may not have a usable Content-Length.
internal fun ResponseBody.bounded(limit: Int = MAX_PAGE_BYTES): ResponseBody {
    if (contentLength() > limit || source().request(limit + 1L)) throw IOException("Response too large")
    return this
}

internal fun InputStream.readBounded(length: Long, limit: Int): ByteArray {
    if (length > limit) throw IOException("Response too large")
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (output.size() + count > limit) throw IOException("Response too large")
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
