package app.overbay.orbit

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.window.ComposeViewport
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.isSuccess
import kotlinx.browser.document
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val root = document.getElementById("compose-root") ?: document.body ?: return
    ComposeViewport(root) {
        val fontFamilyResolver = LocalFontFamilyResolver.current
        var emojiFontReady by remember { mutableStateOf(false) }

        LaunchedEffect(fontFamilyResolver) {
            withTimeoutOrNull(2500L) {
                runCatching {
                    val client = HttpClient()
                    try {
                        val response = client.get("./fonts/TwemojiMozilla.ttf")
                        if (response.status.isSuccess()) {
                            val bytes: ByteArray = response.body()
                            if (bytes.size > 1024) {
                                val emojiFamily = FontFamily(
                                    Font(
                                        identity = "TwemojiMozilla",
                                        data = bytes,
                                        weight = FontWeight.Normal,
                                        style = FontStyle.Normal
                                    )
                                )
                                fontFamilyResolver.preload(emojiFamily)
                            }
                        }
                    } finally {
                        client.close()
                    }
                }
            }
            emojiFontReady = true
        }

        if (emojiFontReady) {
            App(onInitialized = ::hideLoadingScrim)
        }
    }
}

private fun hideLoadingScrim() {
    js("window.hideOrbitLoadingScrim && window.hideOrbitLoadingScrim()")
}
