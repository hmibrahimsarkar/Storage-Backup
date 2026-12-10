package com.example.cloud

import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class CloudErrorCategory {
    RETRYABLE,
    FATAL
}

sealed class CloudError(
    open val message: String,
    open val cause: Throwable? = null
) {
    abstract val category: CloudErrorCategory

    val isRetryable: Boolean
        get() = category == CloudErrorCategory.RETRYABLE

    // --- Retryable errors (transient network, timeouts, rate limits, 5xx) ---

    data class Network(
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.RETRYABLE
    }

    data class Timeout(
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.RETRYABLE
    }

    data class ServerError(
        val httpCode: Int,
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.RETRYABLE
    }

    data class RateLimited(
        val retryAfterSeconds: Long? = null,
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.RETRYABLE
    }

    // --- Fatal errors (bad auth, insufficient quota, permission denied, oversized file, invalid config) ---

    data class AuthExpired(
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.FATAL
    }

    data class PermissionDenied(
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.FATAL
    }

    data class QuotaExceeded(
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.FATAL
    }

    data class FileTooLarge(
        val fileSizeBytes: Long,
        val maxAllowedBytes: Long,
        override val message: String
    ) : CloudError(message, null) {
        override val category: CloudErrorCategory = CloudErrorCategory.FATAL
    }

    data class NotFound(
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.FATAL
    }

    data class InvalidConfiguration(
        override val message: String,
        override val cause: Throwable? = null
    ) : CloudError(message, cause) {
        override val category: CloudErrorCategory = CloudErrorCategory.FATAL
    }
}

sealed class CloudResult<out T> {
    data class Success<T>(val value: T) : CloudResult<T>()
    data class Failure(val error: CloudError) : CloudResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.value
    fun errorOrNull(): CloudError? = (this as? Failure)?.error

    inline fun <R> map(transform: (T) -> R): CloudResult<R> = when (this) {
        is Success -> Success(transform(value))
        is Failure -> this
    }
}

object CloudErrorClassifier {

    fun fromHttpStatus(
        statusCode: Int,
        bodyMessage: String? = null,
        retryAfterSeconds: Long? = null
    ): CloudError {
        val detail = bodyMessage?.takeIf { it.isNotBlank() }
        return when (statusCode) {
            401 -> CloudError.AuthExpired(
                detail ?: "Cloud authentication expired or invalid. Please reconnect your account."
            )
            403 -> {
                val lower = detail?.lowercase().orEmpty()
                if (lower.contains("quota") || lower.contains("storage") || lower.contains("insufficient")) {
                    CloudError.QuotaExceeded(detail ?: "Cloud storage quota exceeded.")
                } else {
                    CloudError.PermissionDenied(detail ?: "Permission denied by cloud provider.")
                }
            }
            404 -> CloudError.NotFound(detail ?: "Requested remote file or folder was not found.")
            408 -> CloudError.Timeout(detail ?: "Cloud request timed out (HTTP 408).")
            413 -> CloudError.FileTooLarge(
                fileSizeBytes = -1L,
                maxAllowedBytes = -1L,
                message = detail ?: "File exceeds maximum upload size allowed by the provider (HTTP 413)."
            )
            429 -> CloudError.RateLimited(
                retryAfterSeconds = retryAfterSeconds,
                message = detail ?: "Rate limit reached. Retrying later${retryAfterSeconds?.let { " (${it}s)" }.orEmpty()}."
            )
            507 -> CloudError.QuotaExceeded(detail ?: "Cloud storage quota exceeded (HTTP 507).")
            in 500..599 -> CloudError.ServerError(
                httpCode = statusCode,
                message = detail ?: "Cloud server error (HTTP $statusCode)."
            )
            else -> CloudError.InvalidConfiguration(
                detail ?: "Cloud request failed with HTTP status $statusCode."
            )
        }
    }

    fun fromThrowable(throwable: Throwable, fallbackMessage: String? = null): CloudError {
        return when (throwable) {
            is SocketTimeoutException,
            is TimeoutCancellationException -> CloudError.Timeout(
                fallbackMessage ?: throwable.localizedMessage ?: "Connection timed out.",
                throwable
            )
            is UnknownHostException,
            is ConnectException -> CloudError.Network(
                fallbackMessage ?: "Unable to reach cloud host. Check your internet connection.",
                throwable
            )
            is SecurityException -> CloudError.PermissionDenied(
                fallbackMessage ?: throwable.localizedMessage ?: "Access permission denied.",
                throwable
            )
            is IllegalArgumentException -> CloudError.InvalidConfiguration(
                fallbackMessage ?: throwable.localizedMessage ?: "Invalid cloud configuration.",
                throwable
            )
            is IOException -> CloudError.Network(
                fallbackMessage ?: throwable.localizedMessage ?: "Network I/O error.",
                throwable
            )
            else -> CloudError.InvalidConfiguration(
                fallbackMessage ?: throwable.localizedMessage ?: "Unexpected cloud provider error.",
                throwable
            )
        }
    }
}
