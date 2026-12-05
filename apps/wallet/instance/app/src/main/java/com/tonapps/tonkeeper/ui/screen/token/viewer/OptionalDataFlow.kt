package com.tonapps.tonkeeper.ui.screen.token.viewer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

internal fun <T> optionalDataFlow(load: suspend () -> T): Flow<T?> = flow {
	emit(null)
	val data = try {
		load()
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		return@flow
	}
	emit(data)
}
