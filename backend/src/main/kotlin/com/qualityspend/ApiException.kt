package com.qualityspend

import io.ktor.http.HttpStatusCode
import java.util.UUID

/**
 * An error the client should see, with a stable machine-readable [code]. [field] names the request field a
 * validation error is about (the JSON property or query parameter, e.g. "goalCents"), when there is one.
 */
class ApiException(
    val status: HttpStatusCode,
    val code: String,
    override val message: String,
    val field: String? = null,
) : RuntimeException(message)

fun badRequest(message: String, code: String = "bad_request", field: String? = null) =
    ApiException(HttpStatusCode.BadRequest, code, message, field)
fun notFound(what: String) = ApiException(HttpStatusCode.NotFound, "not_found", "$what not found")
fun conflict(message: String, code: String = "conflict") = ApiException(HttpStatusCode.Conflict, code, message)

fun String.toUuidOr400(field: String = "id"): UUID =
    runCatching { UUID.fromString(this) }.getOrElse { throw badRequest("$field is not a valid id", field = field) }
