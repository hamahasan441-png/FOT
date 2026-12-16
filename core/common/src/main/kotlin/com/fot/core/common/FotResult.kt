package com.fot.core.common

/** Standard result type for all FOT client operations. Errors are explicit and typed. */
sealed interface FotResult<out T> {
    data class Success<T>(val value: T) : FotResult<T>
    data class Failure(val error: FotError) : FotResult<Nothing>

    val isSuccess: Boolean get() = this is Success

    fun getOrNull(): T? = (this as? Success)?.value
}

inline fun <T, R> FotResult<T>.map(transform: (T) -> R): FotResult<R> = when (this) {
    is FotResult.Success -> FotResult.Success(transform(value))
    is FotResult.Failure -> this
}

inline fun <T> FotResult<T>.onSuccess(action: (T) -> Unit): FotResult<T> {
    if (this is FotResult.Success) action(value)
    return this
}

inline fun <T> FotResult<T>.onFailure(action: (FotError) -> Unit): FotResult<T> {
    if (this is FotResult.Failure) action(error)
    return this
}
