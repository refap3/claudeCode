package uk.deprec.drsmobile

import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit

/** OkHttp client that adds the Cloudflare Access service-token headers to every request. */
class Http(private val settings: Settings) {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        // HTTP/1.1 = one TCP connection per request. Over HTTP/2 the player's paused stream
        // holds the shared connection window and starves the prefetcher to a trickle.
        .protocols(listOf(Protocol.HTTP_1_1))
        // A redirect means Cloudflare wants a login: treat it as an error instead of parsing the login page.
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            val c = settings.credentials.value
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", USER_AGENT)
                    .header("CF-Access-Client-Id", c.clientId)
                    .header("CF-Access-Client-Secret", c.clientSecret)
                    .build()
            )
        }
        .build()

    fun url(path: String): String = settings.credentials.value.baseUrl + Paths.encode(path)

    companion object {
        const val USER_AGENT = "drsMOBILE/1.6 (Android)"
    }
}
