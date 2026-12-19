package com.example.avatr.data

/** Hugging Face router backends. Each one has its own request and response format. */
enum class InferenceProvider {
    /** Hugging Face's own inference: JSON prompt in, raw image bytes out. */
    HF_INFERENCE,
    /** fal-ai via the Hugging Face router: fal JSON in, JSON with image URLs out. */
    FAL_AI,
}

/** [postUrl] is relative to https://router.huggingface.co/. */
enum class AIModel(val displayName: String, val provider: InferenceProvider, val postUrl: String) {
    STABLE_DIFFUSION(
        "Stable Diffusion 3",
        InferenceProvider.HF_INFERENCE,
        "hf-inference/models/stabilityai/stable-diffusion-3-medium-diffusers"
    ),
    BLACK_FOREST_FLUX(
        "Black Forest - Flux",
        InferenceProvider.FAL_AI,
        "fal-ai/fal-ai/flux/schnell"
    )
}
