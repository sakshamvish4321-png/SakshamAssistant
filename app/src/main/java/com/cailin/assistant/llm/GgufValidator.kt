package com.cailin.assistant.llm

import java.io.File

/**
 * Validates GGUF binary files via magic bytes ("GGUF") and minimum size checks.
 */
object GgufValidator {

    private val GGUF_MAGIC = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())

    fun hasValidHeader(header: ByteArray): Boolean {
        if (header.size < 4) return false
        return header[0] == GGUF_MAGIC[0] &&
            header[1] == GGUF_MAGIC[1] &&
            header[2] == GGUF_MAGIC[2] &&
            header[3] == GGUF_MAGIC[3]
    }

    fun isValidModelFile(file: File, minBytes: Long = 1_000_000L): Boolean {
        if (!file.exists() || !file.isFile || file.length() < minBytes) return false
        return runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(4)
                val read = input.read(buf)
                read == 4 && hasValidHeader(buf)
            }
        }.getOrDefault(false)
    }
}
