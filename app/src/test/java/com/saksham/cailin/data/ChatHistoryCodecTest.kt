package com.saksham.cailin.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryCodecTest {

    @Test
    fun encodeAndDecode_preservesMessages() {
        val original = listOf(
            ChatMessage(id = "1", role = "user", text = "Namaste Cailin", timestampMs = 100L, source = "local"),
            ChatMessage(id = "2", role = "assistant", text = "Namaste! Kaise madad karu?", timestampMs = 200L, source = "local")
        )
        val json = ChatHistoryCodec.encode(original)
        val decoded = ChatHistoryCodec.decode(json)
        assertEquals(2, decoded.size)
        assertEquals("Namaste Cailin", decoded[0].text)
        assertEquals("assistant", decoded[1].role)
    }

    @Test
    fun decode_handlesBlankOrInvalidJsonSafely() {
        assertTrue(ChatHistoryCodec.decode("").isEmpty())
        assertTrue(ChatHistoryCodec.decode("not-json").isEmpty())
    }
}
