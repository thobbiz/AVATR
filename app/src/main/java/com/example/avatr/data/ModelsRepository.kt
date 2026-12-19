package com.example.avatr.data

import android.util.Base64
import com.example.avatr.network.FalPromptRequest
import com.example.avatr.network.ModelsApi
import com.example.avatr.network.Parameters
import com.example.avatr.network.PromptRequest
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response

interface ModelsRepository {
    /** Generates an image with [model] and returns its encoded bytes (PNG/JPEG). */
    suspend fun generateImageFromText(model: AIModel, prompt: String, negativePrompt: String?): ByteArray
    suspend fun sdGenerateImageFromImage(prompt: String, negativePrompt: String?, image: MultipartBody.Part): Response<ResponseBody>
}

class NetworkModelsRepository(private val modelsApi: ModelsApi): ModelsRepository {

    override suspend fun sdGenerateImageFromImage(prompt: String, negativePrompt: String?, image: MultipartBody.Part): Response<ResponseBody> = modelsApi.sdGenerateImageFromImage(prompt = prompt.toRequestBody(), negativePrompt = negativePrompt?.toRequestBody(), image = image)

    override suspend fun generateImageFromText(model: AIModel, prompt: String, negativePrompt: String?): ByteArray =
        when (model.provider) {
            InferenceProvider.HF_INFERENCE -> modelsApi.GenerateImageFromText(
                url = model.postUrl,
                body = PromptRequest(
                    inputs = prompt,
                    parameters = Parameters(
//                        negativePrompt = negativePrompt
                    )
                )
            ).use { it.bytes() }

            InferenceProvider.FAL_AI -> {
                val response = modelsApi.falGenerateImageFromText(
                    url = model.postUrl,
                    body = FalPromptRequest(prompt = prompt)
                )
                val imageUrl = response.images?.firstOrNull()?.url
                    ?: throw IllegalStateException("The provider returned no image.")
                if (imageUrl.startsWith("data:")) {
                    Base64.decode(imageUrl.substringAfter(","), Base64.DEFAULT)
                } else {
                    modelsApi.downloadImage(imageUrl).use { it.bytes() }
                }
            }
        }
}
