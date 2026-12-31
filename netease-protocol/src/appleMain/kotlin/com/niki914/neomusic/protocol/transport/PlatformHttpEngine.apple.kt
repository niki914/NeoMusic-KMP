package com.niki914.neomusic.protocol.transport

import com.niki914.neomusic.domain.model.DomainError
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import io.ktor.client.engine.darwin.KtorNSURLSessionDelegate
import kotlinx.coroutines.CancellationException
import platform.Foundation.NSDate
import platform.Foundation.NSURLErrorCallIsActive
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorClientCertificateRejected
import platform.Foundation.NSURLErrorClientCertificateRequired
import platform.Foundation.NSURLErrorDNSLookupFailed
import platform.Foundation.NSURLErrorDataNotAllowed
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorInternationalRoamingOff
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorSecureConnectionFailed
import platform.Foundation.NSURLErrorServerCertificateHasBadDate
import platform.Foundation.NSURLErrorServerCertificateHasUnknownRoot
import platform.Foundation.NSURLErrorServerCertificateNotYetValid
import platform.Foundation.NSURLErrorServerCertificateUntrusted
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.setHTTPShouldHandleCookies
import platform.Foundation.timeIntervalSince1970

actual fun createNeteaseHttpEngine(): HttpClientEngine =
    createNeteaseHttpEngine(configuration = null)

actual fun createRawHttpEngine(): HttpClientEngine = createRawDarwinHttpEngine(configuration = null)

fun createNeteaseHttpEngine(configuration: NSURLSessionConfiguration?): HttpClientEngine =
    Darwin.create {
        val sessionDelegate = KtorNSURLSessionDelegate()
        val resolvedConfiguration = buildEphemeralConfiguration(configuration)
        val session = NSURLSession.sessionWithConfiguration(
            configuration = resolvedConfiguration,
            delegate = sessionDelegate,
            delegateQueue = null,
        )
        usePreconfiguredSession(session, sessionDelegate)
        configureRequest {
            setHTTPShouldHandleCookies(false)
            setCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
        }
    }

fun createRawDarwinHttpEngine(configuration: NSURLSessionConfiguration? = null): HttpClientEngine =
    createNeteaseHttpEngine(configuration = configuration)

private fun buildEphemeralConfiguration(
    source: NSURLSessionConfiguration?,
): NSURLSessionConfiguration = NSURLSessionConfiguration.ephemeralSessionConfiguration().apply {
    setHTTPCookieStorage(null)
    setHTTPShouldSetCookies(false)
    setURLCredentialStorage(null)
    setURLCache(null)
    setRequestCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
    if (source != null) {
        source.protocolClasses?.let { setProtocolClasses(it) }
        if (source.timeoutIntervalForRequest > 0.0) {
            setTimeoutIntervalForRequest(source.timeoutIntervalForRequest)
        }
        if (source.timeoutIntervalForResource > 0.0) {
            setTimeoutIntervalForResource(source.timeoutIntervalForResource)
        }
    }
}

private fun findDarwinError(error: Throwable): DarwinHttpRequestException? {
    var current: Throwable? = error
    while (current != null) {
        if (current is DarwinHttpRequestException) return current
        current = current.cause
    }
    return null
}

actual fun isTlsConnectionError(error: Throwable): Boolean {
    val origin = findDarwinError(error)?.origin ?: return false
    return origin.domain == NSURLErrorDomain && origin.code == NSURLErrorSecureConnectionFailed
}

actual fun classifyNetworkError(error: Throwable): Throwable {
    val darwin = findDarwinError(error)
    if (darwin != null) {
        val origin = darwin.origin
        if (origin.domain == NSURLErrorDomain) {
            if (origin.code == NSURLErrorCancelled) {
                return CancellationException(origin.localizedDescription, error)
            }
            val isTransient = when (origin.code) {
                NSURLErrorNotConnectedToInternet,
                NSURLErrorCannotConnectToHost,
                NSURLErrorCannotFindHost,
                NSURLErrorDNSLookupFailed,
                NSURLErrorDataNotAllowed,
                NSURLErrorInternationalRoamingOff,
                NSURLErrorCallIsActive,
                NSURLErrorSecureConnectionFailed,
                NSURLErrorServerCertificateHasBadDate,
                NSURLErrorServerCertificateUntrusted,
                NSURLErrorServerCertificateHasUnknownRoot,
                NSURLErrorServerCertificateNotYetValid,
                NSURLErrorClientCertificateRejected,
                NSURLErrorClientCertificateRequired,
                -> false
                else -> true
            }
            return DomainError.Network(
                code = origin.code.toInt(),
                message = origin.localizedDescription,
                isTransient = isTransient,
                cause = error,
            )
        }
        return DomainError.Network(
            code = origin.code.toInt(),
            message = origin.localizedDescription,
            isTransient = true,
            cause = error,
        )
    }
    return DomainError.Network(
        code = 0,
        message = error.message,
        isTransient = !isTlsConnectionError(error),
        cause = error,
    )
}

actual fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
