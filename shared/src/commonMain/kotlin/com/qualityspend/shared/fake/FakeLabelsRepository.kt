package com.qualityspend.shared.fake

import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.repo.LabelsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class FakeLabelsRepository(private val b: FakeBackend) : LabelsRepository {
    private val flow = MutableStateFlow(Loadable(b.labels.value))
    override val labels: StateFlow<Loadable<List<Label>>> = flow.asStateFlow()
    private fun publish() { flow.update { Loadable(b.labels.value) } }
    override suspend fun refresh() = ok(b.labels.value).also { publish() }
    override suspend fun create(name: String): ApiResult<Label> {
        b.arrive(FakeCall.Create)
        b.takeFailure()?.let { return ApiResult.Err(it) }
        b.labels.value.firstOrNull { it.name.equals(name.trim(), true) }?.let { return ok(it) }
        val l = Label(b.newId("label"), name.trim())
        b.labels.update { (it + l).sortedBy { x -> x.name.lowercase() } }
        publish()
        return ok(l)
    }
    override suspend fun delete(id: String): ApiResult<Unit> {
        b.labels.update { l -> l.filterNot { it.id == id } }
        publish()
        return ok(Unit)
    }
    override fun nameOf(id: String): String? = b.labels.value.firstOrNull { it.id == id }?.name
}
