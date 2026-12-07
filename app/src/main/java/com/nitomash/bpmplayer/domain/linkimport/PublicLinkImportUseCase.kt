package com.nitomash.bpmplayer.domain.linkimport

import kotlinx.coroutines.flow.Flow

interface PublicLinkImportUseCase {
    suspend fun resolveName(link: String): ResolvedImportName
    suspend fun inspect(link: String): ImportPreview
    suspend fun enqueue(request: ImportRequest): ImportJobId
    suspend fun enqueueChain(requests: List<ImportRequest>): List<ImportJobId>
    suspend fun cancel(jobId: ImportJobId)
    suspend fun resume(jobId: ImportJobId?): ImportJobSnapshot?
    suspend fun chain(jobId: ImportJobId): List<ImportJobSnapshot> = listOfNotNull(resume(jobId))
    fun observe(jobId: ImportJobId): Flow<ImportJobState>
    fun observeDetails(jobId: ImportJobId): Flow<ImportJobDetails>
}
