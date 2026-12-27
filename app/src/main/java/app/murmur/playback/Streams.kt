package app.murmur.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import java.util.concurrent.TimeUnit

/**
 * Streaming that keeps the listener's place. ExoPlayer takes audio of unknown length for live radio: it can't seek in
 * it, and starts over after a dropped connection. Some podcast hosts leave the length out.
 */
@OptIn(UnstableApi::class)
object Streams {
    fun sources(context: Context, http: OkHttpClient) = DefaultMediaSourceFactory(
        DefaultDataSource.Factory(context, OkHttpDataSource.Factory(client(http))),
        // Lets MP3 files without an index be seeked, also when the length stays unknown.
        DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).setConstantBitrateSeekingAlwaysEnabled(true),
    ).setLoadErrorHandlingPolicy(KeepTrying)

    /**
     * A phone that wakes up, changes from Wi-Fi to mobile or drives through a tunnel has no connection for a while. The
     * player stays in the buffering state meanwhile, so the listener sees it working and Android leaves it alone.
     */
    private object KeepTrying : DefaultLoadErrorHandlingPolicy(/* about two minutes */ 25) {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val status = (info.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            // The server has answered, and will say the same again.
            val refused = status != null && status in 400..499 && status != 408 && status != 429
            return if (refused) C.TIME_UNSET else super.getRetryDelayMsFor(info)
        }
    }

    /** Its own short-lived connections, because one from before a long pause is often dead without anyone noticing. */
    private fun client(http: OkHttpClient) = http.newBuilder().addInterceptor(::askForLength)
        .connectionPool(ConnectionPool(2, 30, TimeUnit.SECONDS))
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    /** Asking for a range, even for all of it, makes most servers state the full length. */
    private fun askForLength(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var response = chain.proceed(
            if (request.header("Range") != null) request else request.newBuilder().header("Range", "bytes=0-").build(),
        )
        if (response.code == 416 && request.header("Range") == null) {
            response.close()
            response = chain.proceed(request)
        }
        if (response.code != 206 || response.body.contentLength() >= 0) return response
        // "bytes 100-999/1000", with the length of this part missing elsewhere.
        val (from, to) = Regex("bytes (\\d+)-(\\d+)").find(response.header("Content-Range").orEmpty())?.destructured ?: return response
        val body = response.body
        return response.newBuilder().body(body.source().asResponseBody(body.contentType(), to.toLong() - from.toLong() + 1)).build()
    }
}
