package io.github.pahwaranger.podcasts.feed

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/** The header for a link with a name and password in it, such as https://name:password@example.com/feed. */
fun HttpUrl.signIn(): String? =
    if (username.isEmpty() && password.isEmpty()) null else Credentials.basic(username, password, Charsets.UTF_8)

/** Signs in to private feeds. OkHttp drops the header again if a server sends it on to another host. */
object SignIn : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val signIn = request.url.signIn() ?: return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("Authorization", signIn).build())
    }
}

/** A private feed's own server wants the same sign-in for its audio. Any other server must not see it. */
fun HttpUrl.signInTo(audioUrl: String): String {
    val audio = audioUrl.toHttpUrlOrNull() ?: return audioUrl
    if (signIn() == null || audio.signIn() != null) return audioUrl
    if (audio.scheme != scheme || audio.host != host || audio.port != port) return audioUrl
    return audio.newBuilder().username(username).password(password).build().toString()
}
