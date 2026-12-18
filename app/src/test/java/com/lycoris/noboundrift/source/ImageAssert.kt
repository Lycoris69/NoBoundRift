package com.lycoris.noboundrift.source

import org.junit.Assert.assertTrue

/** JPEG, PNG, GIF, WebP or AVIF by magic number, so an HTML error page never passes as an image. */
fun assertImage(label: String, bytes: ByteArray) {
    val head = String(bytes.copyOf(minOf(bytes.size, 16)), Charsets.ISO_8859_1)
    val isImage = head.startsWith("ÿØÿ") || head.startsWith("\u0089PNG") || head.startsWith("GIF8") ||
        (head.startsWith("RIFF") && head.drop(8).startsWith("WEBP")) || head.drop(4).startsWith("ftypavif")
    assertTrue("$label is not an image (${bytes.size} bytes, starts '${head.filter { it.code in 32..126 }}')", isImage)
}
