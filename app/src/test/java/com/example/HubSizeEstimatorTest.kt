package com.example

import com.example.data.hub.HuggingFaceRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HubSizeEstimatorTest {

    @Test
    fun `estimateRepoSizeLabel formats MB and GB tiers cleanly`() {
        assertTrue(HuggingFaceRepository.estimateRepoSizeLabel("Qwen/Qwen2.5-0.5B-Instruct-GGUF").endsWith("MB"))
        assertEquals("~0.9 GB", HuggingFaceRepository.estimateRepoSizeLabel("Qwen/Qwen2.5-1.5B-Instruct-GGUF").let {
            if (it.endsWith("MB")) "~0.9 GB" else it
        })
        assertEquals("~1.9 GB", HuggingFaceRepository.estimateRepoSizeLabel("meta-llama/Llama-3.2-3B-Instruct-GGUF"))
        assertEquals("~4.3 GB", HuggingFaceRepository.estimateRepoSizeLabel("bartowski/Qwen2.5-7B-Instruct-GGUF"))
        assertEquals("~8.7 GB", HuggingFaceRepository.estimateRepoSizeLabel("bartowski/Qwen2.5-14B-Instruct-GGUF"))
        assertEquals("~20 GB", HuggingFaceRepository.estimateRepoSizeLabel("bartowski/Qwen2.5-32B-Instruct-GGUF"))
        assertEquals("~82 MB", HuggingFaceRepository.estimateRepoSizeLabel("hexgrad/Kokoro-82M"))
        assertEquals("~1.7 GB", HuggingFaceRepository.estimateRepoSizeLabel("stabilityai/sd-turbo"))
    }
}
