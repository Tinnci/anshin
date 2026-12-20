package com.driezy.medlog.capability.ocr

import androidx.camera.core.ImageProxy
import androidx.lifecycle.viewModelScope
import com.driezy.medlog.data.model.Drug
import com.driezy.medlog.data.repository.DrugRepository
import com.driezy.medlog.data.repository.FeaturePreferences
import com.driezy.medlog.di.MlKitOcr
import com.driezy.medlog.ui.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class OcrScannerUiState(
    val recognitionOutput: OcrRecognitionOutput = OcrRecognitionOutput.Empty,
    val suggestedDrugs: List<Drug> = emptyList(),
    val isProcessing: Boolean = false,
    val showResults: Boolean = false,
    val hasEmptyResult: Boolean = false,
)

sealed interface OcrScannerUiAction {
    data object CaptureRequested : OcrScannerUiAction
    data class LanguageChanged(val language: String) : OcrScannerUiAction
    data class ImageCaptured(val imageProxy: ImageProxy, val recognitionRegion: OcrRecognitionRegion) :
        OcrScannerUiAction
    data object Retry : OcrScannerUiAction
}

@HiltViewModel
class OcrScannerViewModel @Inject constructor(
    @param:MlKitOcr private val pipeline: OcrPipeline,
    private val drugRepository: DrugRepository,
    private val featurePreferences: FeaturePreferences,
) : BaseViewModel() {

    private val _uiState = MutableStateFlow(OcrScannerUiState())
    val uiState: StateFlow<OcrScannerUiState> = _uiState.asStateFlow()
    private var currentLanguage: String = "en"

    fun onAction(action: OcrScannerUiAction) {
        when (action) {
            OcrScannerUiAction.CaptureRequested -> onCaptureRequested()
            is OcrScannerUiAction.LanguageChanged -> currentLanguage = action.language
            is OcrScannerUiAction.ImageCaptured -> onImageCaptured(action.imageProxy, action.recognitionRegion)
            OcrScannerUiAction.Retry -> onRetry()
        }
    }

    fun onCaptureRequested() {
        _uiState.update { it.copy(isProcessing = true) }
    }

    fun onImageCaptured(imageProxy: ImageProxy, recognitionRegion: OcrRecognitionRegion) {
        pipeline.recognize(imageProxy, recognitionRegion) { output ->
            _uiState.update {
                it.copy(
                    recognitionOutput = output,
                    suggestedDrugs = emptyList(),
                    isProcessing = false,
                    showResults = true,
                    hasEmptyResult = output.mergedTexts.isEmpty(),
                )
            }
            if (output.mergedTexts.isNotEmpty()) {
                matchDrugs(output.mergedTexts)
            }
        }
    }

    private fun matchDrugs(texts: List<String>) {
        val language = currentLanguage
        viewModelScope.launch {
            val includeTcm = runCatching { featurePreferences.features.first().showTcmInCatalog }.getOrDefault(false)
            val allDrugs = runCatching { drugRepository.getAllDrugs() }.getOrDefault(emptyList())
            val candidates = allDrugs.filter { includeTcm || !it.isTcm }
            val matched = withContext(Dispatchers.Default) {
                matchDrugsFromOcrTexts(texts = texts, drugs = candidates, language = language, limit = 3)
            }
            _uiState.update { state ->
                if (state.recognitionOutput.mergedTexts == texts) state.copy(suggestedDrugs = matched) else state
            }
        }
    }

    fun onRetry() {
        _uiState.update { OcrScannerUiState() }
    }

    override fun onCleared() {
        (pipeline as? AutoCloseable)?.close()
        super.onCleared()
    }
}
