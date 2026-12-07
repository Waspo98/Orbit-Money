package app.overbay.orbit.ui.transactions.components

import androidx.compose.ui.graphics.ImageBitmap
import app.overbay.orbit.data.network.ServerUrlNormalizer
import app.overbay.orbit.util.PlatformRuntime
import app.overbay.orbit.util.PlatformStorage
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.encodeURLQueryComponent
import io.ktor.http.isSuccess
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap

/**
 * Shared thread-safe bitmap cache, in-flight request deduplicator, persistent native disk cache,
 * Web same-origin logo proxy router, and status-report tracker for vendor/merchant/card imagery.
 */
object MerchantLogoImageCache {
    private val httpClient = HttpClient()
    private val fetchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateMutex = Mutex()
    private val webDecodeMutex = Mutex()
    private val diskStorage by lazy { PlatformStorage() }

    @Volatile
    private var selfHostedBaseUrlProvider: (() -> String)? = null

    @Volatile
    private var selfHostedCookieProvider: (() -> String?)? = null

    @Volatile
    private var bitmapSnapshot: Map<String, ImageBitmap> = emptyMap()

    @Volatile
    private var failedUrlsSnapshot: Set<String> = emptySet()

    @Volatile
    private var confirmedUpstreamFailedUrlsSnapshot: Set<String> = emptySet()

    @Volatile
    private var configGeneration: Int = 0

    private val inFlightRequests = HashMap<String, Deferred<ImageBitmap?>>()
    private val reportedLogoStatuses = HashSet<String>()

    fun configureSelfHosted(
        baseUrlProvider: () -> String,
        cookieProvider: () -> String?
    ) {
        selfHostedBaseUrlProvider = baseUrlProvider
        selfHostedCookieProvider = cookieProvider
        configGeneration += 1
        // Clear any previously failed URLs (e.g. pre-auth/CORS misses) so they retry through the proxy.
        failedUrlsSnapshot = emptySet()
        confirmedUpstreamFailedUrlsSnapshot = emptySet()
    }

    fun clearSelfHosted() {
        selfHostedBaseUrlProvider = null
        selfHostedCookieProvider = null
        configGeneration += 1
    }

    internal data class ResolvedFetchTarget(
        val fetchUrl: String,
        val usesSelfHostedBackend: Boolean
    )

    internal fun resolveFetchTarget(
        rawUrl: String,
        isWeb: Boolean = PlatformRuntime.isWeb
    ): ResolvedFetchTarget {
        val trimmed = rawUrl.trim()
        val baseProvider = selfHostedBaseUrlProvider
        val base = baseProvider?.invoke()?.let { ServerUrlNormalizer.normalize(it) }.orEmpty()

        if (trimmed.startsWith("/")) {
            val resolved = if (base.isNotEmpty()) "$base$trimmed" else trimmed
            return ResolvedFetchTarget(fetchUrl = resolved, usesSelfHostedBackend = true)
        }

        val isHttpUrl = trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        if (isWeb && baseProvider != null && isHttpUrl) {
            val encoded = trimmed.encodeURLQueryComponent()
            val prefix = if (base.isNotEmpty()) base else ""
            return ResolvedFetchTarget(
                fetchUrl = "$prefix/api/merchant-logos/proxy?url=$encoded",
                usesSelfHostedBackend = true
            )
        }

        return ResolvedFetchTarget(fetchUrl = trimmed, usesSelfHostedBackend = false)
    }

    fun getCached(url: String?): ImageBitmap? =
        if (url.isNullOrBlank()) null else bitmapSnapshot[url]

    fun isKnownFailed(url: String?): Boolean =
        !url.isNullOrBlank() && url in failedUrlsSnapshot

    /**
     * Prevents browser CORS blocks or transient offline/network errors on Web from permanently
     * marking valid logos as `"failed"` in the shared backend database.
     */
    fun shouldReportFailure(url: String?, isWeb: Boolean = PlatformRuntime.isWeb): Boolean {
        if (url.isNullOrBlank()) return false
        return if (isWeb) url in confirmedUpstreamFailedUrlsSnapshot else true
    }

    fun clearFailed(url: String?) {
        if (!url.isNullOrBlank()) {
            if (url in failedUrlsSnapshot) failedUrlsSnapshot = failedUrlsSnapshot - url
            if (url in confirmedUpstreamFailedUrlsSnapshot) {
                confirmedUpstreamFailedUrlsSnapshot = confirmedUpstreamFailedUrlsSnapshot - url
            }
        }
    }

    fun markReported(merchantKey: String, status: String): Boolean {
        if (merchantKey.isBlank()) return false
        val key = "$merchantKey:$status"
        if (reportedLogoStatuses.contains(key)) return false
        reportedLogoStatuses.add(key)
        return true
    }

    @OptIn(ExperimentalResourceApi::class, ExperimentalEncodingApi::class)
    suspend fun fetchBitmap(url: String): ImageBitmap? {
        bitmapSnapshot[url]?.let { return it }
        if (url in failedUrlsSnapshot) return null

        val deferred = stateMutex.withLock {
            bitmapSnapshot[url]?.let { return it }
            if (url in failedUrlsSnapshot) return null
            inFlightRequests.getOrPut(url) {
                val requestGeneration = configGeneration
                fetchScope.async {
                    var confirmedUpstreamFailure = false
                    try {
                        val diskKey = if (!PlatformRuntime.isWeb) buildDiskCacheKey(url) else null
                        if (diskKey != null) {
                            val cachedBase64 = runCatching { diskStorage.loadString(diskKey) }.getOrNull()
                            if (!cachedBase64.isNullOrBlank()) {
                                val decodedDisk = runCatching {
                                    Base64.decode(cachedBase64).decodeToImageBitmap()
                                }.getOrNull()
                                if (decodedDisk != null) {
                                    stateMutex.withLock {
                                        bitmapSnapshot = bitmapSnapshot + (url to decodedDisk)
                                    }
                                    return@async decodedDisk
                                }
                            }
                        }

                        val target = resolveFetchTarget(url)
                        val response = httpClient.get(target.fetchUrl) {
                            if (target.usesSelfHostedBackend && !PlatformRuntime.isWeb) {
                                selfHostedCookieProvider?.invoke()?.let { cookie ->
                                    header("Cookie", cookie)
                                }
                            }
                        }
                        if (!response.status.isSuccess()) {
                            val code = response.status.value
                            if (code == 404 || code == 410 || code == 415) {
                                confirmedUpstreamFailure = true
                            }
                            throw IllegalStateException("HTTP $code")
                        }
                        val bytes: ByteArray = response.body()
                        val bitmap = if (PlatformRuntime.isWeb) {
                            // Spread single-threaded Wasm bitmap decodes across frames while scrolling.
                            webDecodeMutex.withLock {
                                yield()
                                bytes.decodeToImageBitmap()
                            }
                        } else {
                            bytes.decodeToImageBitmap()
                        }
                        if (diskKey != null && bytes.size <= MAX_DISK_LOGO_BYTES) {
                            runCatching { diskStorage.saveString(diskKey, Base64.encode(bytes)) }
                        }
                        stateMutex.withLock {
                            bitmapSnapshot = bitmapSnapshot + (url to bitmap)
                        }
                        bitmap
                    } catch (_: Throwable) {
                        stateMutex.withLock {
                            if (configGeneration == requestGeneration) {
                                failedUrlsSnapshot = failedUrlsSnapshot + url
                                if (confirmedUpstreamFailure) {
                                    confirmedUpstreamFailedUrlsSnapshot = confirmedUpstreamFailedUrlsSnapshot + url
                                }
                            }
                        }
                        null
                    } finally {
                        stateMutex.withLock {
                            inFlightRequests.remove(url)
                        }
                    }
                }
            }
        }
        return deferred.await()
    }

    private fun buildDiskCacheKey(url: String): String {
        // 64-bit FNV-1a hash for compact, collision-resistant filename keys
        var hash = -3750763034362895579L // 0xcbf29ce484222325uL
        for (i in url.indices) {
            hash = hash xor url[i].code.toLong()
            hash *= 1099511628211L // 0x100000001b3L
        }
        return "orbit_logo_cache_${hash.toULong().toString(16)}.b64"
    }

    private const val MAX_DISK_LOGO_BYTES = 256 * 1024
}
