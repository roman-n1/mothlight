package io.github.mothlight

import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
internal fun <T : Any, U : Any> StateFlow<T>.projectState(transform: (T) -> U): StateFlow<U> =
    object : StateFlow<U> {
        override val value: U get() = transform(this@projectState.value)
        override val replayCache: List<U> get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<U>): Nothing {
            this@projectState.map(transform).distinctUntilChanged().collect(collector)
            error("StateFlow cannot complete")
        }
    }
