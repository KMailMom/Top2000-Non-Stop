package nl.top2000.radio2skipper.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class CastMessageCodecTest {

    @Test
    fun `encode and decode CastMessage roundtrip preserves UTF-8 JSON`() {
        val original = CastMessage(
            sourceId = "sender-0",
            destinationId = "receiver-0",
            namespace = "urn:x-cast:com.google.cast.media",
            payloadUtf8 = """{"type":"LOAD","title":"NPO Radio 2 — Café & Muziek","requestId":42}""",
        )

        val bytes = CastMessageCodec.encode(original)
        val decoded = CastMessageCodec.decode(bytes)

        assertEquals(0, decoded.protocolVersion)
        assertEquals(0, decoded.payloadType)
        assertEquals(original.sourceId, decoded.sourceId)
        assertEquals(original.destinationId, decoded.destinationId)
        assertEquals(original.namespace, decoded.namespace)
        assertEquals(original.payloadUtf8, decoded.payloadUtf8)
    }

    @Test
    fun `writeFramed and readFramed handles multiple frames cleanly`() {
        val msg1 = CastMessage("sender-0", "receiver-0", "urn:x-cast:com.google.cast.tp.connection", """{"type":"CONNECT"}""")
        val msg2 = CastMessage("sender-0", "receiver-0", "urn:x-cast:com.google.cast.tp.heartbeat", """{"type":"PING"}""")

        val baos = ByteArrayOutputStream()
        CastMessageCodec.writeFramed(baos, msg1)
        CastMessageCodec.writeFramed(baos, msg2)

        val bais = ByteArrayInputStream(baos.toByteArray())
        val r1 = CastMessageCodec.readFramed(bais)
        val r2 = CastMessageCodec.readFramed(bais)
        val r3 = CastMessageCodec.readFramed(bais)

        assertNotNull(r1)
        assertNotNull(r2)
        assertNull(r3)
        assertEquals(msg1.payloadUtf8, r1?.payloadUtf8)
        assertEquals(msg2.payloadUtf8, r2?.payloadUtf8)
    }
}
