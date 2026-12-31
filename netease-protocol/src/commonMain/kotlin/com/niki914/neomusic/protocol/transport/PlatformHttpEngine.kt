package com.niki914.neomusic.protocol.transport

import io.ktor.client.engine.HttpClientEngine

expect fun createNeteaseHttpEngine(): HttpClientEngine

expect fun createRawHttpEngine(): HttpClientEngine

expect fun isTlsConnectionError(error: Throwable): Boolean

expect fun classifyNetworkError(error: Throwable): Throwable

expect fun currentTimeMillis(): Long
