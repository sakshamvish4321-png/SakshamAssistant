package com.saksham.cailin.llm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GgufValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun hasValidHeader_acceptsGgufMagicBytes() {
        assertTrue(GgufValidator.hasValidHeader(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 3, 0)))
        assertFalse(GgufValidator.hasValidHeader(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))
        assertFalse(GgufValidator.hasValidHeader(byteArrayOf('G'.code.toByte(), 'G'.code.toByte())))
    }

    @Test
    fun isValidModelFile_checksMagicAndMinSize() {
        val valid = tempFolder.newFile("valid.gguf")
        valid.writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()) + ByteArray(2048))
        assertTrue(GgufValidator.isValidModelFile(valid, minBytes = 1024L))
        assertFalse(GgufValidator.isValidModelFile(valid, minBytes = 10_000_000L))

        val invalid = tempFolder.newFile("bad.gguf")
        invalid.writeBytes(ByteArray(4096))
        assertFalse(GgufValidator.isValidModelFile(invalid, minBytes = 1024L))
    }
}
