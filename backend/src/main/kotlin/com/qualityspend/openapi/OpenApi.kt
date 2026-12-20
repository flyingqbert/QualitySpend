package com.qualityspend.openapi

import com.qualityspend.routes.API_ENDPOINTS
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.EntryKind
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.GoalStatusKey
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import com.qualityspend.shared.model.UpcomingCadence
import com.qualityspend.shared.model.UpcomingDateKind
import com.qualityspend.shared.model.UpcomingSection
import com.qualityspend.shared.model.UpcomingSource
import com.qualityspend.shared.model.UpcomingStatus
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.serializer
import java.io.File

/**
 * One API operation in the route table (`routes/ApiSpec.kt`). [response] null means 204 No Content.
 * [conflicts]: the 409 error codes it can answer. [notFound]: answers 404 even without a path parameter.
 * [rateLimited]: answers 429 (`rate_limited`, with Retry-After) past its per-user rate.
 * [ownerOnly]: a family member gets 403 `owner_only`. [requestOptional]: the [request] body may be left out.
 * [public]: no sign-in and no device headers (no security requirement; never 400/401). [binary]: the 200 body's
 * media type when it isn't JSON (e.g. `image/png`). [notModified]: answers 304 to a matching If-None-Match.
 * [responseHeaders]: headers the 200 carries, name to description.
 */
class Endpoint(
    val method: String,
    val path: String,
    val summary: String,
    val request: KSerializer<*>? = null,
    val response: KSerializer<*>? = null,
    val status: Int = if (response == null) 204 else 200,
    val query: List<Param> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val plaid: Boolean = false,
    val notFound: Boolean = false,
    val localOnly: Boolean = false,
    val rateLimited: Boolean = false,
    val ownerOnly: Boolean = false,
    val requestOptional: Boolean = false,
    val public: Boolean = false,
    val binary: String? = null,
    val notModified: Boolean = false,
    val responseHeaders: List<Pair<String, String>> = emptyList(),
    /** Path parameters that aren't uuids or months: name to their JSON schema. */
    val pathSchemas: Map<String, Map<String, Any?>> = emptyMap(),
    /** What a 404 means here when it isn't the usual "not found (also someone else's row)". */
    val notFoundDescription: String? = null,
    /** Also answers 200, with the same body, when the request was already done (a repeated create). */
    val repeatOk: Boolean = false,
) {
    val key get() = "$method $path"
    val pathParams: List<String> get() = Regex("""\{(\w+)}""").findAll(path).map { it.groupValues[1] }.toList()
}

/** [values]: the allowed values (an enum). [repeated]: may be given more than once (`?category=a&category=b`), an array. */
class Param(
    val name: String,
    val type: ParamType,
    val required: Boolean = false,
    val description: String? = null,
    val values: List<String>? = null,
    val repeated: Boolean = false,
)

enum class ParamType { String, Uuid, Month, Date, Boolean, Int }

/**
 * Builds `api/openapi.yaml` (OpenAPI 3.1) with no extra dependencies: paths come from [API_ENDPOINTS], components
 * from walking the DTOs' kotlinx.serialization descriptors (so @SerialName, nullability and defaults are what the
 * wire actually does).
 *
 * Required fields: the server encodes defaults and explicit nulls, so a schema only ever used in responses lists
 * every property as required; a schema used in a request body lists only the properties without a default.
 */
object OpenApi {
    const val SPEC_PATH = "api/openapi.yaml"
    const val REGENERATE = "./gradlew :backend:openApi"

    /**
     * String fields that hold one of a fixed set of values: "Dto.property" to the allowed values. Taken from the
     * shared enums where there is one, so a new value shows up in the spec. A key naming a property that doesn't
     * exist fails generation (a renamed field can't silently lose its values).
     */
    private val enumValues: Map<String, List<String>> = buildMap {
        put("ConnectionDto.status", ConnectionStatus.entries.map { it.wire })
        put("TransactionDto.categorySource", CategorySource.entries.map { it.wire })
        for (dto in listOf("RuleDto", "RuleRequest")) {
            put("$dto.field", RuleField.entries.map { it.wire })
            put("$dto.op", RuleOp.entries.map { it.wire })
        }
        put("BillCardDto.kind", BillKind.entries.map { it.wire })
        put("CreateBillTypeRequest.kind", BillKind.entries.map { it.wire })
        put("CreatedBillTypeDto.result", listOf("new", "back"))
        put("BillSuggestionDto.key", com.qualityspend.service.BillSuggestion.KEYS)
        put("BillCardDto.source", listOf("entry", "manual", "label", "carried"))
        put("SavingsGoalDto.status", GoalStatus.entries.map { it.wire })
        for (dto in listOf("SavingsGoalDto", "CreateGoalRequest", "UpdateGoalRequest")) put("$dto.schedule", GoalSchedule.entries.map { it.wire })
        put("UpdateGoalRequest.status", listOf(GoalStatus.Active, GoalStatus.Paid, GoalStatus.Completed).map { it.wire })
        // "off" is only meaningful in UpdateGoalRequest (turns auto increase off); the server never sends it.
        put("AutoIncreaseDto.kind", IncreaseKind.entries.map { it.wire } + "off")
        put("SavingsEntryDto.kind", EntryKind.entries.map { it.wire })
        put("AddEntryRequest.kind", listOf(EntryKind.OneTime, EntryKind.Withdrawal).map { it.wire })
        put("GoalDerivedDto.statusKey", GoalStatusKey.entries.map { it.wire })
        put("GoalPreviewRequest.schedule", GoalSchedule.entries.map { it.wire })
        put("TransactionFilterDto.categorySource", CategorySource.entries.map { it.wire })
        put("TransactionSnapshotDto.categorySource", CategorySource.entries.map { it.wire })
        put("LinkTokenRequest.platform", CLIENT_PLATFORMS)
        put("SignOutOthersRequest.platform", CLIENT_PLATFORMS)
        put("UpcomingItemDto.status", UpcomingStatus.entries.map { it.wire })
        put("UpcomingItemDto.section", UpcomingSection.entries.map { it.wire })
        put("UpcomingItemDto.cadence", UpcomingCadence.entries.map { it.wire })
        put("UpcomingItemDto.dateKind", UpcomingDateKind.entries.map { it.wire })
        put("UpcomingItemDto.source", UpcomingSource.entries.map { it.wire })
        put("RetirementPersonDto.balanceSource", com.qualityspend.shared.model.RetirementBalanceSource.entries.map { it.wire })
        put("RetirementPausedDto.reason", com.qualityspend.shared.model.RetirementPauseReason.entries.map { it.wire })
        put("RetirementReleasedDto.kind", com.qualityspend.shared.model.RetirementReleaseKind.entries.map { it.wire })
        put("RetirementAccountDto.itemStatus", ConnectionStatus.entries.map { it.wire })
    }

    fun generate(endpoints: List<Endpoint> = API_ENDPOINTS): String {
        val dupes = endpoints.groupBy { it.key }.filterValues { it.size > 1 }.keys
        require(dupes.isEmpty()) { "Listed twice in ApiSpec.kt: $dupes" }

        val schemas = Schemas()
        endpoints.forEach { e -> e.request?.let { schemas.collect(it.descriptor, inRequest = true) } }
        endpoints.forEach { e -> e.response?.let { schemas.collect(it.descriptor, inRequest = false) } }
        val error = serializer<ErrorResponse>().descriptor
        schemas.collect(error, inRequest = false)

        val paths = linkedMapOf<String, Any?>()
        for (e in endpoints.sortedBy { it.path }) {
            @Suppress("UNCHECKED_CAST")
            val item = paths.getOrPut(e.path) { linkedMapOf<String, Any?>() } as MutableMap<String, Any?>
            item[e.method.lowercase()] = operation(e, schemas)
        }
        // Stable method order inside a path, whatever order the table lists them in.
        val methodOrder = listOf("get", "put", "post", "patch", "delete")
        val sortedPaths = paths.mapValues { (_, v) ->
            @Suppress("UNCHECKED_CAST")
            (v as Map<String, Any?>).entries.sortedBy { methodOrder.indexOf(it.key) }.associate { it.toPair() }
        }

        val unusedHints = enumValues.keys - schemas.usedEnumKeys
        require(unusedHints.isEmpty()) { "OpenApi.enumValues names properties that don't exist: $unusedHints" }

        val doc = linkedMapOf(
            "openapi" to "3.1.0",
            "info" to linkedMapOf(
                "title" to "QualitySpend API",
                "version" to "1",
                "description" to INFO,
            ),
            "servers" to listOf(mapOf("url" to "http://localhost:8080")),
            "security" to listOf(mapOf("bearer" to emptyList<String>())),
            "paths" to sortedPaths,
            "components" to linkedMapOf(
                "securitySchemes" to mapOf("bearer" to linkedMapOf("type" to "http", "scheme" to "bearer", "description" to "Firebase ID token (local dev: `dev-<name>`).")),
                "parameters" to HEADERS.associate { (name, required, description) ->
                    val schema = HEADER_VALUES[name]?.let { mapOf("type" to "string", "enum" to it) } ?: mapOf("type" to "string")
                    name.replace("-", "") to linkedMapOf("name" to name, "in" to "header", "required" to required, "description" to description, "schema" to schema)
                },
                "responses" to ERRORS.entries.associate { (code, description) ->
                    "E$code" to linkedMapOf("description" to description, "content" to json(ref("ErrorResponse")))
                },
                "schemas" to schemas.all.toSortedMap(),
            ),
        )
        return HEADER + Yaml.write(doc)
    }

    private fun operation(e: Endpoint, schemas: Schemas): Map<String, Any?> {
        val op = linkedMapOf<String, Any?>(
            "operationId" to operationId(e),
            "summary" to e.summary,
            "tags" to listOf(e.path.removePrefix("/v1/").substringBefore('/')),
        )
        if (e.localOnly) op["x-local-only"] = true
        if (e.public) op["security"] = emptyList<Any?>()
        val params = mutableListOf<Any?>()
        e.pathParams.forEach { p -> params += linkedMapOf("name" to p, "in" to "path", "required" to true, "schema" to (e.pathSchemas[p] ?: pathParamSchema(p))) }
        e.query.forEach { p ->
            params += linkedMapOf<String, Any?>("name" to p.name, "in" to "query", "required" to p.required).apply {
                p.description?.let { put("description", it) }
                val one = paramSchema(p.type).let { base -> p.values?.let { base + ("enum" to it) } ?: base }
                put("schema", if (p.repeated) linkedMapOf("type" to "array", "items" to one) else one)
            }
        }
        if (!e.public) HEADERS.forEach { (name) -> params += ref(name.replace("-", ""), "parameters") }
        op["parameters"] = params
        e.request?.let { op["requestBody"] = linkedMapOf("required" to !e.requestOptional, "content" to json(schemas.schemaFor(it.descriptor))) }

        val responses = linkedMapOf<String, Any?>()
        responses[e.status.toString()] = if (e.binary != null) {
            linkedMapOf<String, Any?>(
                "description" to "OK",
                "content" to mapOf(e.binary to mapOf("schema" to linkedMapOf("type" to "string", "contentMediaType" to e.binary))),
            ).apply {
                if (e.responseHeaders.isNotEmpty()) {
                    put("headers", e.responseHeaders.associate { (name, description) -> name to linkedMapOf("description" to description, "schema" to mapOf("type" to "string")) })
                }
            }
        } else if (e.response == null) {
            mapOf("description" to "No content")
        } else {
            linkedMapOf("description" to if (e.status == 201) "Created" else "OK", "content" to json(schemas.schemaFor(e.response.descriptor)))
        }
        if (e.repeatOk) responses["200"] = linkedMapOf("description" to "Already done: nothing changed", "content" to json(schemas.schemaFor(e.response!!.descriptor)))
        if (e.notModified) responses["304"] = mapOf("description" to "Not modified (If-None-Match matched the ETag)")
        val codes = if (e.public) sortedSetOf(426) else sortedSetOf(400, 401, 426)
        if (e.pathParams.isNotEmpty() || e.notFound) codes += 404
        if (e.conflicts.isNotEmpty()) codes += 409
        if (e.plaid) codes += 502
        if (e.rateLimited) codes += 429
        if (e.ownerOnly) codes += 403
        for (code in codes) {
            responses[code.toString()] = if (code == 404 && e.notFoundDescription != null) {
                linkedMapOf("description" to e.notFoundDescription, "content" to json(ref("ErrorResponse")))
            } else if (code == 409) {
                linkedMapOf("description" to "Conflict: ${e.conflicts.joinToString(", ")}", "content" to json(ref("ErrorResponse")))
            } else {
                ref("E$code", "responses")
            }
        }
        op["responses"] = responses
        return op
    }

    private fun operationId(e: Endpoint): String {
        val parts = e.path.removePrefix("/v1/").split('/', '-').filter { it.isNotEmpty() }.map { seg ->
            if (seg.startsWith("{")) "By" + seg.trim('{', '}').replaceFirstChar(Char::uppercase) else seg.replaceFirstChar(Char::uppercase)
        }
        return e.method.lowercase() + parts.joinToString("")
    }

    private fun pathParamSchema(name: String) = when (name) {
        "month" -> paramSchema(ParamType.Month)
        "year" -> paramSchema(ParamType.Int)
        else -> paramSchema(ParamType.Uuid)
    }

    private fun paramSchema(t: ParamType): Map<String, Any?> = when (t) {
        ParamType.String -> mapOf("type" to "string")
        ParamType.Uuid -> mapOf("type" to "string", "format" to "uuid")
        ParamType.Month -> mapOf("type" to "string", "pattern" to "^\\d{4}-\\d{2}$", "examples" to listOf("2026-11"))
        ParamType.Date -> mapOf("type" to "string", "format" to "date")
        ParamType.Boolean -> mapOf("type" to "boolean")
        ParamType.Int -> mapOf("type" to "integer", "format" to "int32")
    }

    private fun json(schema: Any?) = mapOf("application/json" to mapOf("schema" to schema))

    private fun ref(name: String, section: String = "schemas") = mapOf("\$ref" to "#/components/$section/$name")

    /** Walks descriptors into `components.schemas`, one per @Serializable class, named by its simple name. */
    private class Schemas {
        val all = linkedMapOf<String, Map<String, Any?>>()
        val usedEnumKeys = mutableSetOf<String>()
        private val serialNames = mutableMapOf<String, String>()
        private val requestNames = mutableSetOf<String>()
        private val structs = mutableMapOf<String, SerialDescriptor>()

        fun collect(d: SerialDescriptor, inRequest: Boolean) {
            visit(d, inRequest)
            // Re-render every class: whether a schema is a request one is only known once everything is visited.
            structs.forEach { (name, desc) -> all[name] = objectSchema(name, desc) }
        }

        private fun visit(d: SerialDescriptor, inRequest: Boolean) {
            when (d.kind) {
                StructureKind.CLASS, StructureKind.OBJECT -> {
                    val name = nameOf(d)
                    val seen = name in structs
                    val newlyRequest = inRequest && requestNames.add(name)
                    structs[name] = d
                    if (!seen || newlyRequest) for (i in 0 until d.elementsCount) visit(d.getElementDescriptor(i), inRequest)
                }
                StructureKind.LIST -> visit(d.getElementDescriptor(0), inRequest)
                StructureKind.MAP -> visit(d.getElementDescriptor(1), inRequest)
                is PolymorphicKind, SerialKind.CONTEXTUAL -> error("${d.serialName}: polymorphic/contextual types aren't supported in the spec")
                else -> Unit
            }
        }

        private fun nameOf(d: SerialDescriptor): String {
            val full = d.serialName.removeSuffix("?")
            val simple = full.substringAfterLast('.')
            val prev = serialNames.putIfAbsent(simple, full)
            require(prev == null || prev == full) { "Two DTOs are both called $simple ($prev, $full)" }
            return simple
        }

        private fun objectSchema(name: String, d: SerialDescriptor): Map<String, Any?> {
            val props = linkedMapOf<String, Any?>()
            val required = mutableListOf<String>()
            for (i in 0 until d.elementsCount) {
                val prop = d.getElementName(i)
                var schema = schemaFor(d.getElementDescriptor(i))
                enumValues["$name.$prop"]?.let { values ->
                    usedEnumKeys += "$name.$prop"
                    val element = d.getElementDescriptor(i)
                    schema = if (element.kind == StructureKind.LIST) {
                        // A list of such strings: the values go on the items.
                        @Suppress("UNCHECKED_CAST")
                        schema + ("items" to (schema["items"] as Map<String, Any?>) + ("enum" to values))
                    } else {
                        schema + ("enum" to if (element.isNullable) values + listOf(null) else values)
                    }
                }
                when {
                    prop.endsWith("Cents") -> schema = schema + ("description" to "Integer cents.")
                    prop.endsWith("Bp") -> schema = schema + ("description" to "Basis points (1/100 of a percent).")
                }
                props[prop] = schema
                if (name !in requestNames || !d.isElementOptional(i)) required += prop
            }
            return linkedMapOf<String, Any?>("type" to "object").apply {
                if (required.isNotEmpty()) put("required", required)
                put("properties", props)
            }
        }

        fun schemaFor(d: SerialDescriptor): Map<String, Any?> {
            val base: Map<String, Any?> = when (val k = d.kind) {
                PrimitiveKind.STRING, PrimitiveKind.CHAR -> mapOf("type" to "string")
                PrimitiveKind.BOOLEAN -> mapOf("type" to "boolean")
                PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT -> mapOf("type" to "integer", "format" to "int32")
                PrimitiveKind.LONG -> mapOf("type" to "integer", "format" to "int64")
                PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE -> mapOf("type" to "number")
                SerialKind.ENUM -> mapOf("type" to "string", "enum" to (0 until d.elementsCount).map(d::getElementName))
                StructureKind.LIST -> mapOf("type" to "array", "items" to schemaFor(d.getElementDescriptor(0)))
                StructureKind.MAP -> mapOf("type" to "object", "additionalProperties" to schemaFor(d.getElementDescriptor(1)))
                StructureKind.CLASS, StructureKind.OBJECT -> ref(nameOf(d))
                else -> error("${d.serialName}: unsupported kind $k")
            }
            if (!d.isNullable) return base
            return if ("\$ref" in base) {
                mapOf("oneOf" to listOf(base, mapOf("type" to "null")))
            } else {
                base + ("type" to listOf(base["type"], "null"))
            }
        }
    }

    private val HEADER = """
        |# GENERATED: don't edit. Regenerate with `$REGENERATE` after changing the routes
        |# (backend/src/main/kotlin/com/qualityspend/routes/ApiSpec.kt) or the DTOs (shared/.../api/Dtos.kt).
        |
    """.trimMargin()

    private val INFO = """
        |Pre-release API for the QualitySpend apps (Android, iOS, web). Money is integer cents (positive = spent,
        |negative = refund or payment); rates are basis points; months are YYYY-MM, dates YYYY-MM-DD, instants
        |ISO-8601 UTC. Errors are ErrorResponse {code, message, field}: `code` is stable and machine-readable.
        |Responses always include every property (defaults and nulls are written out); in request bodies a property
        |that isn't required may be left out. Clients must ignore unknown properties and treat unknown enum values
        |leniently. Lists that page take `limit` + `cursor` and return {items, nextCursor} (null on the last page).
    """.trimMargin()

    private val HEADERS = listOf(
        Triple("X-Device-Id", true, "A random id the app makes once per install and keeps (8-128 characters)."),
        Triple("X-Device-Name", false, "Shown in Signed-in devices, e.g. \"Matt's iPhone\"."),
        Triple("X-Device-Platform", false, "ios, android or web."),
        Triple("X-Time-Zone", false, "IANA zone id (America/Chicago); decides which month \"now\" is."),
        Triple("X-Client-Version", false, "The app's version name (0.1.0)."),
        Triple(
            "X-Client-Platform", false,
            "ios, android or web; with X-Client-Version, checked against that platform's minimum client version " +
                "(MIN_CLIENT_VERSION_IOS/ANDROID/WEB). The server accepts any other value as \"other\" (never checked, never " +
                "rejected); without this header and X-Device-Platform nothing is checked.",
        ),
    )

    /** The platforms clients send (X-Client-Platform, LinkTokenRequest.platform); a getter, as [enumValues] is built first. */
    private val CLIENT_PLATFORMS: List<String>
        get() = com.qualityspend.ClientPlatform.entries.filter { it != com.qualityspend.ClientPlatform.Other }.map { it.wire }

    /** Headers with a fixed set of values (the server is lenient: see each description). */
    private val HEADER_VALUES = mapOf("X-Client-Platform" to CLIENT_PLATFORMS)

    private val ERRORS = linkedMapOf(
        400 to "Bad request (validation; `field` names the property or parameter when known)",
        401 to "Not signed in: unauthorized, account_deleted or device_signed_out",
        403 to "not_invited: sign-up is invite-only (ALLOWED_EMAILS or a family invite) and this verified email has neither; " +
            "owner_only: only the family's owner may do this (the caller is a member)",
        404 to "Not found (also someone else's row)",
        426 to "upgrade_required: this app build is older than the minimum version",
        429 to "rate_limited: too many calls this second; retry after the Retry-After seconds",
        502 to "plaid_error: Plaid refused or failed the request",
    )
}

/** `./gradlew :backend:openApi`: writes the spec to the path given (default: api/openapi.yaml under the working dir). */
fun main(args: Array<String>) {
    val file = File(args.firstOrNull() ?: OpenApi.SPEC_PATH)
    file.parentFile?.mkdirs()
    file.writeText(OpenApi.generate())
    println("Wrote ${file.path}")
}

/** A minimal block-style YAML writer for maps, lists, strings, numbers, booleans and null. Deterministic output. */
internal object Yaml {
    fun write(root: Map<*, *>): String = StringBuilder().apply { map(root, 0) }.toString()

    private fun StringBuilder.map(m: Map<*, *>, indent: Int) {
        for ((k, v) in m) {
            append(" ".repeat(indent)).append(key(k.toString())).append(':')
            afterKey(v, indent)
        }
    }

    private fun StringBuilder.afterKey(v: Any?, indent: Int) {
        when {
            v is Map<*, *> && v.isNotEmpty() -> { append('\n'); map(v, indent + 2) }
            v is List<*> && v.isNotEmpty() && v.all { isScalar(it) } -> append(' ').append(v.joinToString(", ", "[", "]") { scalar(it) }).append('\n')
            v is List<*> && v.isNotEmpty() -> { append('\n'); list(v, indent + 2) }
            else -> append(' ').append(scalar(v)).append('\n')
        }
    }

    private fun StringBuilder.list(l: List<*>, indent: Int) {
        for (item in l) {
            append(" ".repeat(indent)).append('-')
            when {
                item is Map<*, *> && item.isNotEmpty() -> item.entries.forEachIndexed { i, (k, v) ->
                    append(if (i == 0) " " else " ".repeat(indent + 2)).append(key(k.toString())).append(':')
                    afterKey(v, indent + 2)
                }
                item is List<*> && item.isNotEmpty() -> { append('\n'); list(item, indent + 2) }
                else -> append(' ').append(scalar(item)).append('\n')
            }
        }
    }

    private fun isScalar(v: Any?) = v !is Map<*, *> && v !is List<*>

    private val plainKey = Regex("^[A-Za-z_][A-Za-z0-9_.-]*$")
    private val plainValue = Regex("^[A-Za-z][A-Za-z0-9_ .,/()'-]*[A-Za-z0-9_.)]$|^[A-Za-z]$")
    private val reserved = setOf("true", "false", "null", "yes", "no", "on", "off", "y", "n")

    private fun key(k: String) = if (plainKey.matches(k) && k.lowercase() !in reserved) k else quote(k)

    private fun scalar(v: Any?): String = when (v) {
        null -> "null"
        is Boolean, is Int, is Long -> v.toString()
        is Map<*, *> -> "{}"
        is List<*> -> "[]"
        is String -> if (plainValue.matches(v) && v.lowercase() !in reserved) v else quote(v)
        else -> error("Can't write ${v::class} to YAML")
    }

    private fun quote(s: String) = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}
