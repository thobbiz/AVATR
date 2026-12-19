package com.example.avatr.ui.viewmodels

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.avatr.data.AIModel
import com.example.avatr.data.ImageRepository
import com.example.avatr.data.ModelsRepository
import com.example.avatr.data.SavedPhoto
import com.example.avatr.data.SavedPhotosRepository
import com.example.avatr.data.UserPreferencesRepository
import com.example.avatr.ui.AvatrApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val ERROR_DISPLAY_MILLIS = 5_000L
private const val MAX_DETAIL_LENGTH = 150

sealed interface HomeScreenUiState {
    data class Success(val image: ByteArray) : HomeScreenUiState
    data class Error(val error: String) : HomeScreenUiState
    data object Loading : HomeScreenUiState
    data object NoRequest : HomeScreenUiState
}

class HomeScreenViewModel(
    private val modelsRepository: ModelsRepository,
    private val imageRepository: ImageRepository,
    private val savedPhotosRepository: SavedPhotosRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    application: Application
): AndroidViewModel(application) {

    var homeScreenUiState: HomeScreenUiState by mutableStateOf(HomeScreenUiState.NoRequest)
        private set

    private var latestPrompt: String? = null
    private var latestGeneratedImage: ByteArray? = null

    private val _decodedBitmap = MutableStateFlow<Bitmap?>(null)
    val decodedBitmap: StateFlow<Bitmap?> = _decodedBitmap

    @RequiresExtension(extension = Build.VERSION_CODES.S, version = 7)
    @RequiresApi(Build.VERSION_CODES.O)
    fun onGenerate(
        context: Context,
        prompt: String,
        negativePrompt: String?,
        uri: Uri?
    ) {
        viewModelScope.launch {
            if (uri == null) {
                generateImageFromText(prompt, negativePrompt)
            } else {
                val imagePart = prepareImagePart(context, uri)
                Log.d("image-part", imagePart.toString())
                generateImageFromImage(prompt, negativePrompt, imagePart)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    @RequiresExtension(extension = Build.VERSION_CODES.S, version = 7)
    fun generateImageFromText(prompt: String, negativePrompt : String? = null) {
        viewModelScope.launch{
            startLoading()
            try {
                val response = withContext(Dispatchers.IO) {
                    modelsRepository.GenerateImageFromText(
                        url = getAIModelUrl(),
                        prompt = prompt,
                        negativePrompt = negativePrompt
                    )
                }
                val bytes = withContext(Dispatchers.IO) { response.bytes() }
                if (bytes.isEmpty()) {
                    showError("The server returned an empty image. Please try again.")
                } else {
                    latestPrompt = prompt
                    latestGeneratedImage = bytes
                    homeScreenUiState = HomeScreenUiState.Success(bytes)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d("error:", e.toString())
                showError(describeError(e))
            }
        }
    }

    fun generateImageFromImage(prompt: String, negativePrompt: String? = null, imagePart: MultipartBody.Part){
        viewModelScope.launch {
            startLoading()
            try {
                val response = withContext(Dispatchers.IO) {
                    modelsRepository.sdGenerateImageFromImage(
                        prompt = prompt, negativePrompt = negativePrompt, image = imagePart
                    )
                }
                if (!response.isSuccessful) {
                    val body = withContext(Dispatchers.IO) { response.errorBody()?.string() }
                    Log.d("error:", "HTTP ${response.code()}: $body")
                    showError(describeHttpError(response.code(), body))
                    return@launch
                }
                val bytes = withContext(Dispatchers.IO) { response.body()?.bytes() }
                if (bytes == null || bytes.isEmpty()) {
                    showError("The server returned an empty image. Please try again.")
                } else {
                    latestPrompt = prompt
                    latestGeneratedImage = bytes
                    homeScreenUiState = HomeScreenUiState.Success(bytes)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d("error:", e.toString())
                showError(describeError(e))
            }
        }
    }

    private var errorResetJob: Job? = null

    private fun startLoading() {
        errorResetJob?.cancel()
        homeScreenUiState = HomeScreenUiState.Loading
    }

    /** Shows [message] briefly, then returns to the empty "not generated yet" state. */
    private fun showError(message: String) {
        errorResetJob?.cancel()
        val error = HomeScreenUiState.Error(message)
        homeScreenUiState = error
        errorResetJob = viewModelScope.launch {
            delay(ERROR_DISPLAY_MILLIS)
            if (homeScreenUiState === error) {
                homeScreenUiState = HomeScreenUiState.NoRequest
            }
        }
    }

    private suspend fun describeError(e: Throwable): String = when (e) {
        is retrofit2.HttpException -> {
            val body = withContext(Dispatchers.IO) {
                runCatching { e.response()?.errorBody()?.string() }.getOrNull()
            }
            describeHttpError(e.code(), body)
        }
        is UnknownHostException -> "No internet connection.\nCheck your network and try again."
        is SocketTimeoutException -> "The request timed out.\nThe model may be busy, please try again."
        is SSLException -> "Secure connection failed.\nCheck your network and try again."
        is IOException -> "Couldn't reach the server.\nCheck your connection and try again."
        is IllegalArgumentException -> "Invalid request: ${e.message ?: "check your prompt and settings."}"
        else -> "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
    }

    private fun describeHttpError(code: Int, body: String?): String {
        val message = when (code) {
            400 -> "Invalid request (400).\nCheck your prompt and options."
            401 -> "Unauthorized (401).\nYour API key or token is missing or invalid."
            402 -> "Payment required (402).\nPlease update your subscription or add credits."
            403 -> "Request refused (403).\nYour prompt may have been flagged, or access is denied."
            404 -> "Model not found (404).\nTry selecting a different AI model."
            413 -> "Request too large (413).\nTry a smaller image or a shorter prompt."
            422 -> "Request couldn't be processed (422).\nCheck your prompt and image."
            429 -> "Too many requests (429).\nYou've hit the rate limit, wait a moment and try again."
            503 -> "Model unavailable (503).\nIt may still be loading, try again in a few seconds."
            504 -> "Server timed out (504).\nThe model took too long, please try again."
            in 500..599 -> "Server error ($code).\nThe service is having problems, try again later."
            else -> "Request failed ($code)."
        }
        val detail = extractServerMessage(body)
        return if (detail != null) "$message\n\n$detail" else message
    }

    /** Pulls a short human-readable message out of a JSON error body, if there is one. */
    private fun extractServerMessage(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val text = runCatching {
            val json = JSONObject(body)
            json.optString("error").takeIf { it.isNotBlank() }
                ?: json.optJSONArray("errors")?.optString(0)?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull() ?: return null
        return if (text.length > MAX_DETAIL_LENGTH) text.take(MAX_DETAIL_LENGTH).trimEnd() + "…" else text
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun savePhotoToCollection() {
        val prompt = latestPrompt
        val raw = latestGeneratedImage
        if(prompt != null && raw != null) {
            viewModelScope.launch(Dispatchers.IO) {
                val savedPhoto = SavedPhoto(
                    prompt = prompt,
                    filePath = saveImageToStorage(context = getApplication(), bitmap = convertRAWToBitmap(raw), prompt = prompt),
                    model = getAIModelName(),
                    date = displayDate(),
                    id = 0
                )
                savedPhotosRepository.insertSavedPhoto(savedPhoto)
            }
        }
    }

    fun saveImageToGallery(raw: ByteArray) {
        viewModelScope.launch(Dispatchers.IO) {
            val bitmap = convertRAWToBitmap(raw)
            imageRepository.saveImageToGallery(bitmap)
        }
    }

    private suspend fun saveImageToStorage(context: Context, bitmap: Bitmap?, prompt: String): String {
        return withContext(Dispatchers.IO) {
            val directory = File(context.filesDir, "images")
            if (!directory.exists()) {
                directory.mkdirs()
            }
            val file = File(directory, "${prompt}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out ->
                val bmp = bitmap ?: throw IllegalArgumentException("Bitmap conversion failed")
                bmp.compress(Bitmap.CompressFormat.JPEG, 100, out)
            }
            file.absolutePath
        }
    }

    private fun prepareImagePart(context: Context, uri: Uri): MultipartBody.Part {
        val contentResolver = context.contentResolver
        val inputStream = contentResolver.openInputStream(uri) ?: throw IllegalStateException("Cannot open input stream")
        val fileName = "upload_${System.currentTimeMillis()}.png"

        val requestBody = inputStream.readBytes().toRequestBody("image/*".toMediaTypeOrNull())

        return MultipartBody.Part.createFormData(
            "image",
            fileName,
            requestBody
        )
    }


    private suspend fun convertRAWToBitmap(imageBytes: ByteArray): Bitmap? = withContext(Dispatchers.Default) {
        try {
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
        } catch (e: IllegalArgumentException) {
            Log.d("error:",  e.toString())
            null
        }
    }

    private fun getAIModel(): AIModel {
        return when (aiModelState.value.aiModel) {
            0 -> AIModel.STABLE_DIFFUSION
            1 -> AIModel.BLACK_FOREST_FLUX
            else -> AIModel.STABLE_DIFFUSION
        }
    }

    private fun getAIModelUrl() :String {
        return getAIModel().postUrl
    }

    private fun getAIModelName() :String {
        return getAIModel().displayName
    }

    fun decodeImage(raw: ByteArray) {
        viewModelScope.launch(Dispatchers.Default) {
            val bitmap = convertRAWToBitmap(raw)
            _decodedBitmap.value = bitmap
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun displayDate(): String {
        val currentDate = LocalDate.now()
        val dayOfMonth = currentDate.dayOfMonth
        val monthAndYear = currentDate.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
        val ordinalSuffix = getOrdinalSuffix(dayOfMonth)
        val formattedDate = "$dayOfMonth$ordinalSuffix $monthAndYear"

        return formattedDate
    }

    private fun getOrdinalSuffix(day: Int): String {
        return when {
            day in 11..13 -> "th"
            day % 10 == 1 -> "st"
            day % 10 == 2 -> "nd"
            day % 10 == 3 -> "rd"
            else -> "th"
        }
    }

    val aiModelState: StateFlow<AiModelUiState> =
        userPreferencesRepository.aiModel.map { ai_model ->
            AiModelUiState(ai_model)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = runBlocking {
                AiModelUiState(
                    aiModel = userPreferencesRepository.aiModel.first()
                )
            }
        )

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val application = (this[APPLICATION_KEY] as AvatrApplication)
                val modelsRepository = application.container.modelsRepository
                val savedPhotosRepository = application.container.savedPhotoRepository
                val imageRepository = application.container.imageRepository
                val userPreferencesRepository = application.userPreferencesRepository
                HomeScreenViewModel(modelsRepository = modelsRepository, imageRepository = imageRepository, savedPhotosRepository = savedPhotosRepository, userPreferencesRepository = userPreferencesRepository, application = application)
            }
        }
    }
}

data class AiModelUiState(
    val aiModel: Int = 0,
)