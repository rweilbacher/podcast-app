package app.murmur.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody

/**
 * Streaming that keeps the listener's place. ExoPlayer takes audio of unknown length for live radio: it can't seek in
 * it, and starts over after a dropped connection. Some podcast hosts leave the length out.
 */
@OptIn(UnstableApi::class)
object Streams {
    fun sources(context: Context, http: OkHttpClient) = DefaultMediaSourceFactory(
        DefaultDataSource.Factory(context, OkHttpDataSource.Factory(http.newBuilder().addInterceptor(::askForLength).build())),
        // Lets MP3 files without an index be seeked, also when the length stays unknown.
        DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).setConstantBitrateSeekingAlwaysEnabled(true),
    )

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
