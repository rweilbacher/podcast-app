package app.murmur.playback

import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Runs [block] and hands its result to Media3, which speaks Guava futures. */
fun <T : Any> CoroutineScope.future(
    context: CoroutineContext = EmptyCoroutineContext, block: suspend () -> T,
): ListenableFuture<T> {
    val future = SettableFuture.create<T>()
    launch(context) {
        try {
            future.set(block())
        } catch (e: Throwable) {
            future.setException(e)
        }
    }.invokeOnCompletion { if (!future.isDone) future.cancel(false) }
    return future
}
