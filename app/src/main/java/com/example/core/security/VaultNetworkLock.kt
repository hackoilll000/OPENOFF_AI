package com.example.core.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Global Strict Offline Lock ("Vault Mode") and application-level OkHttp whitelist
 * permitting ONLY explicit HTTPS calls to Hugging Face domains and its official
 * LFS/Xet/CDN redirect endpoints.
 */
object VaultNetworkLock {
    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    fun setLocked(locked: Boolean) {
        _isLocked.value = locked
    }

    fun isPrimaryHfHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "huggingface.co" ||
            h == "hf.co" ||
            h.endsWith(".huggingface.co") ||
            h.endsWith(".hf.co")
    }

    fun isAllowedHost(host: String): Boolean {
        val h = host.lowercase()
        return isPrimaryHfHost(h) ||
            h.endsWith(".cloudfront.net") ||
            h.endsWith(".amazonaws.com") ||
            h.endsWith(".r2.cloudflarestorage.com") ||
            h == "storage.googleapis.com" ||
            h.endsWith(".storage.googleapis.com")
    }
}

class NetworkWhitelistInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (VaultNetworkLock.isLocked.value) {
            throw IOException("Vault Mode is ON — turn off Offline Lock in the top bar to download models.")
        }
        val orig = chain.request()
        val url = orig.url
        if (!url.isHttps) {
            throw IOException("Cleartext HTTP blocked by LocalVault policy.")
        }
        if (!VaultNetworkLock.isAllowedHost(url.host)) {
            throw IOException("Outbound host '${url.host}' blocked by LocalVault domain whitelist.")
        }
        val builder = orig.newBuilder()
        if (orig.header("User-Agent").isNullOrBlank()) {
            builder.header("User-Agent", "LocalVault/1.0 (Android; Offline AI Runner)")
        }
        // Never leak HF Bearer tokens onto pre-signed CDN / S3 / CloudFront redirect URLs.
        if (!VaultNetworkLock.isPrimaryHfHost(url.host) && orig.header("Authorization") != null) {
            builder.removeHeader("Authorization")
        }
        return chain.proceed(builder.build())
    }
}
