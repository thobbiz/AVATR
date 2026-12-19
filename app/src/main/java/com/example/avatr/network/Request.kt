package com.example.avatr.network

import com.google.gson.annotations.SerializedName



data class PromptRequest(
    val inputs: String,
    val parameters: Parameters? = null
)

data class Parameters(
    val guidanceScale: Float? = null,
//    val negativePrompt: String? = null,
    val num_inference_steps: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val scheduler: String? = null,
    val seed: Int? = null
)

/** Request body for fal-ai text-to-image models. */
data class FalPromptRequest(
    val prompt: String,
    /** Ask fal to return the image inline as a data URI instead of a CDN link. */
    @SerializedName("sync_mode") val syncMode: Boolean = true,
)

data class FalImageResponse(
    val images: List<FalImage>? = null,
)

data class FalImage(
    val url: String? = null,
    @SerializedName("content_type") val contentType: String? = null,
)
