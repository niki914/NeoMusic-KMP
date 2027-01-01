package com.niki914.neomusic.protocol.transport

import com.niki914.neomusic.domain.model.DomainError
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

private const val CODE_UNKNOWN = 0
private const val CODE_TIMED_OUT = -1001
private const val CODE_CANNOT_CONNECT_TO_HOST = -1004
private const val CODE_CONNECTION_LOST = -1005
private const val CODE_DNS_LOOKUP_FAILED = -1006
private const val CODE_TLS_FAILED = -1200
private const val CODE_CERT_INVALID = -1202

actual fun createNeteaseHttpEngine(): HttpClientEngine = OkHttp.create {
    config {
        followRedirects(false)
        followSslRedirects(false)
    }
}

actual fun createRawHttpEngine(): HttpClientEngine = OkHttp.create {}

private fun isCertTrustError(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
        if (current is SSLPeerUnverifiedException ||
            current is CertificateException ||
            current is CertPathValidatorException
        ) {
            return true
        }
        current = current.cause
    }
    return false
}

actual fun isTlsConnectionError(error: Throwable): Boolean {
    if (isCertTrustError(error)) return false
    var current: Throwable? = error
    while (current != null) {
        if (current is SSLException) return true
        current = current.cause
    }
    return false
}

actual fun classifyNetworkError(error: Throwable): Throwable {
    if (isCertTrustError(error)) {
        return DomainError.Network(CODE_CERT_INVALID, error.message, isTransient = false, cause = error)
    }
    if (isTlsConnectionError(error)) {
        return DomainError.Network(CODE_TLS_FAILED, error.message, isTransient = false, cause = error)
    }
    var current: Throwable? = error
    while (current != null) {
        when (current) {
            is UnknownHostException ->
                return DomainError.Network(CODE_DNS_LOOKUP_FAILED, error.message, isTransient = false, cause = error)
            is NoRouteToHostException, is ConnectException ->
                return DomainError.Network(CODE_CANNOT_CONNECT_TO_HOST, error.message, isTransient = false, cause = error)
            is SocketTimeoutException, is InterruptedIOException ->
                return DomainError.Network(CODE_TIMED_OUT, error.message, isTransient = true, cause = error)
            is EOFException ->
                return DomainError.Network(CODE_CONNECTION_LOST, error.message, isTransient = true, cause = error)
        }
        current = current.cause
    }
    return DomainError.Network(CODE_UNKNOWN, error.message, isTransient = true, cause = error)
}

actual fun currentTimeMillis(): Long = System.currentTimeMillis()
