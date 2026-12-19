# Feature toggles for LocalVault native C++20 inference core.
option(LOCALVAULT_ENABLE_LLAMA "Build llama.cpp LLM/Code/Vision engine" ON)
option(LOCALVAULT_ENABLE_WHISPER "Build whisper.cpp STT engine" ON)
option(LOCALVAULT_ENABLE_SD "Build stable-diffusion.cpp image engine" ON)
option(LOCALVAULT_ENABLE_SHERPA "Link Sherpa-ONNX TTS/VAD engine" ON)
option(LOCALVAULT_ENABLE_VULKAN "Enable optional Vulkan GPU offloading on Android" ON)
option(LOCALVAULT_ENABLE_VIDEO_STUB "Expose tier-gated VideoGenEngine interface" ON)

# Enforce strict offline guarantees inside native libraries
set(GGML_RPC OFF CACHE BOOL "Disable remote RPC execution in ggml" FORCE)
set(LLAMA_SERVER_SSL OFF CACHE BOOL "Disable TLS server support" FORCE)
