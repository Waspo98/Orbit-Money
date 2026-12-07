package app.overbay.orbit.ui.transactions.components

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MerchantLogoImageCacheTest {

    @AfterTest
    fun tearDown() {
        MerchantLogoImageCache.clearSelfHosted()
    }

    @Test
    fun webSelfHostedRewritesExternalLogoUrlsThroughSameOriginProxy() {
        MerchantLogoImageCache.configureSelfHosted(
            baseUrlProvider = { "" },
            cookieProvider = { null }
        )
        val target = MerchantLogoImageCache.resolveFetchTarget(
            rawUrl = "https://www.google.com/s2/favicons?domain=chase.com&sz=128",
            isWeb = true
        )
        assertTrue(target.usesSelfHostedBackend)
        assertTrue(target.fetchUrl.startsWith("/api/merchant-logos/proxy?url="))
        assertTrue(target.fetchUrl.contains("google.com"))
    }

    @Test
    fun webSelfHostedKeepsRelativeApiArtworkPathsSameOrigin() {
        MerchantLogoImageCache.configureSelfHosted(
            baseUrlProvider = { "" },
            cookieProvider = { null }
        )
        val target = MerchantLogoImageCache.resolveFetchTarget(
            rawUrl = "/api/card-catalog/chase_sapphire_preferred/artwork",
            isWeb = true
        )
        assertTrue(target.usesSelfHostedBackend)
        assertEquals("/api/card-catalog/chase_sapphire_preferred/artwork", target.fetchUrl)
    }

    @Test
    fun nativeAndroidFetchesExternalLogoDirectlyAndResolvesRelativeApiWithBaseUrl() {
        MerchantLogoImageCache.configureSelfHosted(
            baseUrlProvider = { "https://orbit.example.com/" },
            cookieProvider = { "orbit_sid=abc" }
        )
        val external = MerchantLogoImageCache.resolveFetchTarget(
            rawUrl = "https://img.logo.dev/chase.com?format=png",
            isWeb = false
        )
        assertFalse(external.usesSelfHostedBackend)
        assertEquals("https://img.logo.dev/chase.com?format=png", external.fetchUrl)

        val relative = MerchantLogoImageCache.resolveFetchTarget(
            rawUrl = "/api/card-catalog/amex_gold/artwork",
            isWeb = false
        )
        assertTrue(relative.usesSelfHostedBackend)
        assertEquals("https://orbit.example.com/api/card-catalog/amex_gold/artwork", relative.fetchUrl)
    }

    @Test
    fun webDoesNotReportUnconfirmedFailureToBackend() {
        val url = "https://www.google.com/s2/favicons?domain=ally.com&sz=128"
        assertFalse(MerchantLogoImageCache.shouldReportFailure(url, isWeb = true))
        assertTrue(MerchantLogoImageCache.shouldReportFailure(url, isWeb = false))
    }
}
