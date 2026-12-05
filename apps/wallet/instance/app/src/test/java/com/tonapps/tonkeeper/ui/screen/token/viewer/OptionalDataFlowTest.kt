package com.tonapps.tonkeeper.ui.screen.token.viewer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionalDataFlowTest {
	@Test
	fun combinedRequestsPublishWhileBothAreBlocked() = runBlocking {
		val rates = CompletableDeferred<String>()
		val ethena = CompletableDeferred<String>()
		val first = withTimeout(1_000) {
			combine(optionalDataFlow { rates.await() }, optionalDataFlow { ethena.await() }) { a, b -> a to b }.first()
		}
		assertEquals(null to null, first)
	}

	@Test
	fun emitsBeforeBlockedRequestCompletes() = runBlocking {
		val gate = CompletableDeferred<String>()
		val values = mutableListOf<String?>()
		val job = async { optionalDataFlow { gate.await() }.toList(values) }
		withTimeout(1_000) { while (values.isEmpty()) kotlinx.coroutines.yield() }
		assertEquals(listOf(null), values)
		gate.complete("data")
		job.await()
		assertEquals(listOf(null, "data"), values)
	}

	@Test
	fun ignoresFailureButNotCancellation() = runBlocking {
		assertEquals(listOf(null), optionalDataFlow<String> { error("failed") }.toList())
		var cancelled = false
		try {
			optionalDataFlow<String> { throw CancellationException() }.toList()
		} catch (e: CancellationException) {
			cancelled = true
		}
		assertTrue(cancelled)
	}
}
