package com.example

import com.example.core.security.VaultNetworkLock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultNetworkLockTest {

    @Test
    fun `allows official Hugging Face and CDN redirect hosts`() {
        assertTrue(VaultNetworkLock.isAllowedHost("huggingface.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("hf.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("cdn-lfs-us-1.hf.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("cas-server.xethub.hf.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("transfer.xethub-eu.hf.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("us.aws.cdn.hf.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("d12345.cloudfront.net"))
        assertTrue(VaultNetworkLock.isAllowedHost("s3.us-east-1.amazonaws.com"))
        assertTrue(VaultNetworkLock.isAllowedHost("storage.googleapis.com"))
    }

    @Test
    fun `blocks analytics and unrelated outbound hosts`() {
        assertFalse(VaultNetworkLock.isAllowedHost("google-analytics.com"))
        assertFalse(VaultNetworkLock.isAllowedHost("telemetry.example.com"))
        assertFalse(VaultNetworkLock.isAllowedHost("evil-huggingface.co"))
        assertFalse(VaultNetworkLock.isAllowedHost("fakehf.co"))
    }

    @Test
    fun `distinguishes primary HF hosts for auth header safety`() {
        assertTrue(VaultNetworkLock.isPrimaryHfHost("huggingface.co"))
        assertTrue(VaultNetworkLock.isPrimaryHfHost("cdn-lfs-us-1.hf.co"))
        assertFalse(VaultNetworkLock.isPrimaryHfHost("d12345.cloudfront.net"))
        assertFalse(VaultNetworkLock.isPrimaryHfHost("s3.us-east-1.amazonaws.com"))
    }
}
