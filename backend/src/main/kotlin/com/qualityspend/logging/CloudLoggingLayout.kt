package com.qualityspend.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.PatternLayout
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.LayoutBase
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Logs as Cloud Logging reads them on Cloud Run: one JSON object per line with `severity`, `message` (stack trace
 * appended, so Error Reporting groups it), `logger`, and the request's trace when Cloud Run sent one, so a request's
 * lines group together. Anywhere else (K_SERVICE unset) it's the plain local pattern.
 *
 * What goes into messages is the caller's job: never tokens, and never amounts together with merchant names.
 */
class CloudLoggingLayout(
    private val json: Boolean = System.getenv("K_SERVICE") != null,
    private val project: String? = System.getenv("GOOGLE_CLOUD_PROJECT"),
) : LayoutBase<ILoggingEvent>() {
    private val local = PatternLayout()

    override fun start() {
        local.context = context
        local.pattern = "%d{HH:mm:ss.SSS} %-5level %logger{20} - %msg%n"
        local.start()
        super.start()
    }

    override fun doLayout(event: ILoggingEvent): String {
        if (!json) return local.doLayout(event)
        val message = buildString {
            append(event.formattedMessage)
            event.throwableProxy?.let { append('\n').append(ThrowableProxyUtil.asString(it)) }
        }
        return buildJsonObject {
            put("severity", severity(event.level))
            put("message", JsonPrimitive(message))
            put("logger", event.loggerName)
            val trace = event.mdcPropertyMap[TRACE_MDC]
            if (trace != null && project != null) put("logging.googleapis.com/trace", "projects/$project/traces/$trace")
        }.toString() + "\n"
    }

    companion object {
        /** MDC key CallLogging fills from Cloud Run's X-Cloud-Trace-Context (the trace id, before the "/"). */
        const val TRACE_MDC = "trace"

        fun severity(level: Level): String = when (level.toInt()) {
            Level.ERROR_INT -> "ERROR"
            Level.WARN_INT -> "WARNING"
            Level.INFO_INT -> "INFO"
            else -> "DEBUG"
        }

        /** "105445aa7843bc8bf206b12000100000/1;o=1" → "105445aa7843bc8bf206b12000100000"; junk → null. */
        fun traceId(header: String?): String? =
            header?.substringBefore('/')?.takeIf { it.length in 16..64 && it.all { c -> c.isLetterOrDigit() } }
    }
}
