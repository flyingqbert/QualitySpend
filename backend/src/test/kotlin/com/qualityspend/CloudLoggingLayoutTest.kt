package com.qualityspend

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.LoggingEvent
import com.qualityspend.logging.CloudLoggingLayout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudLoggingLayoutTest {
    private val ctx = LoggerContext()

    private fun event(level: Level, msg: String, error: Throwable? = null, trace: String? = null) =
        LoggingEvent("x", ctx.getLogger("Sync"), level, msg, error, null).apply {
            setMDCPropertyMap(if (trace != null) mapOf(CloudLoggingLayout.TRACE_MDC to trace) else emptyMap())
        }

    private fun layout(json: Boolean, project: String? = "qualityspend") =
        CloudLoggingLayout(json, project).apply { context = ctx; start() }

    @Test fun `on Cloud Run each line is one JSON object Cloud Logging understands`() {
        val line = layout(json = true).doLayout(event(Level.WARN, "Item needs re-auth", trace = "abc123def4567890"))
        assertTrue(line.endsWith("\n") && line.count { it == '\n' } == 1)
        val o = Json.parseToJsonElement(line).jsonObject
        assertEquals("WARNING", o["severity"]!!.jsonPrimitive.content)
        assertEquals("Item needs re-auth", o["message"]!!.jsonPrimitive.content)
        assertEquals("Sync", o["logger"]!!.jsonPrimitive.content)
        assertEquals("projects/qualityspend/traces/abc123def4567890", o["logging.googleapis.com/trace"]!!.jsonPrimitive.content)
    }

    @Test fun `errors carry their stack trace inside the message, still one line`() {
        val line = layout(json = true).doLayout(event(Level.ERROR, "Sync failed", IllegalStateException("boom")))
        assertEquals(1, line.count { it == '\n' })
        val o = Json.parseToJsonElement(line).jsonObject
        assertEquals("ERROR", o["severity"]!!.jsonPrimitive.content)
        assertTrue("IllegalStateException: boom" in o["message"]!!.jsonPrimitive.content)
        assertNull(o["logging.googleapis.com/trace"])
    }

    @Test fun `locally it's the plain pattern`() {
        val line = layout(json = false).doLayout(event(Level.INFO, "Starting"))
        assertFalse(line.startsWith("{"))
        assertTrue(line.trimEnd().endsWith("INFO  Sync - Starting"))
    }

    @Test fun `trace ids come from Cloud Run's header, and junk is dropped`() {
        assertEquals("105445aa7843bc8bf206b12000100000", CloudLoggingLayout.traceId("105445aa7843bc8bf206b12000100000/1;o=1"))
        assertNull(CloudLoggingLayout.traceId("x\"}{/1"))
        assertNull(CloudLoggingLayout.traceId(null))
    }
}
