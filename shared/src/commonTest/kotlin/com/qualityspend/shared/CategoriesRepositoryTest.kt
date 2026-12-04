package com.qualityspend.shared

import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.ReorderRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.repo.CacheCoordinator
import com.qualityspend.shared.repo.CategoriesRepositoryImpl
import com.qualityspend.shared.repo.TransactionStore
import io.ktor.http.HttpStatusCode
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The server's reorder wants every category once, archived too; Manage categories only moves the active ones. The
 * repository appends the archived ids itself (so Android and iOS both send a list the server accepts), shows the new
 * order at once and puts it back on a failure.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CategoriesRepositoryTest {
    private val cats = listOf(
        CategoryDto("cat-groceries", "Groceries", 0, 90000, true, false),
        CategoryDto("cat-dining", "Dining out", 1, 35000, false, false),
        CategoryDto("cat-old", "Old stuff", 2, null, false, true),
        CategoryDto("cat-gas", "Gas", 3, 25000, false, false),
        CategoryDto("cat-pets", "Pets", 4, null, false, true),
    )

    private fun test(block: suspend (FakeServer, CategoriesRepositoryImpl) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val server = FakeServer()
        server.on("GET /v1/categories") { ok(json(cats)) }
        val repo = CategoriesRepositoryImpl(testApi(server), TransactionStore(), CacheCoordinator(), backgroundScope)
        assertIs<ApiResult.Ok<*>>(repo.refresh())
        block(server, repo)
    }

    private fun FakeServer.sentIds() =
        QualitySpendJson.decodeFromString(ReorderRequest.serializer(), bodyOf(requests.last { it.url.encodedPath == "/v1/categories/reorder" })).ids

    @Test fun `reorder sends the active ids in the new order, then the archived ones`() = test { server, repo ->
        server.on("POST /v1/categories/reorder") { respond("", HttpStatusCode.NoContent) }
        val r = repo.reorder(listOf("cat-dining", "cat-gas", "cat-groceries"))
        assertIs<ApiResult.Ok<Unit>>(r)
        assertEquals(listOf("cat-dining", "cat-gas", "cat-groceries", "cat-old", "cat-pets"), server.sentIds())
        assertEquals(listOf("cat-dining", "cat-gas", "cat-groceries", "cat-old", "cat-pets"), repo.allCategories.value.value!!.map { it.id })
    }

    @Test fun `a failed reorder puts the order back`() = test { server, repo ->
        server.on("POST /v1/categories/reorder") { error(HttpStatusCode.BadRequest, "bad_request", "ids must list all 5 categories once") }
        val r = repo.reorder(listOf("cat-gas", "cat-groceries", "cat-dining"))
        assertIs<ApiResult.Err>(r)
        assertEquals(listOf("cat-gas", "cat-groceries", "cat-dining", "cat-old", "cat-pets"), server.sentIds())
        assertEquals(listOf("cat-groceries", "cat-dining", "cat-old", "cat-gas", "cat-pets"), repo.allCategories.value.value!!.map { it.id })
    }
}
