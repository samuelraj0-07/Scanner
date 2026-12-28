package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.PageFilterMode
import com.example.data.ScanDocumentWithPages
import com.example.data.ScanPageEntity
import com.example.data.ScanRepository
import com.example.usb.ColorMode
import com.example.usb.ConnectionState
import com.example.usb.NormalizedCropRect
import com.example.usb.OutputFormat
import com.example.usb.PagePreset
import com.example.usb.ProtocolLogEntry
import com.example.usb.ScanSettings
import com.example.usb.UsbDeviceDescriptorInfo
import com.example.usb.UsbScannerManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface UiEvent {
    data class ShowMessage(val message: String) : UiEvent
    data class OpenDocument(val docId: Long) : UiEvent
    data class LaunchShareIntent(val intent: Intent) : UiEvent
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    PDF("PDF"),
    IMAGES("Images"),
    USB("USB Scan"),
    IMPORTED("Imported"),
}

class DeskScanViewModel(
    private val usbManager: UsbScannerManager,
    private val repository: ScanRepository,
) : ViewModel() {

    val isUsbHostSupported: StateFlow<Boolean> = usbManager.isUsbHostSupported
    val attachedDevices: StateFlow<List<UsbDeviceDescriptorInfo>> = usbManager.attachedDevices
    val connectionState: StateFlow<ConnectionState> = usbManager.connectionState
    val protocolLogs: StateFlow<List<ProtocolLogEntry>> = usbManager.protocolLogs

    private val _scanSettings = MutableStateFlow(ScanSettings())
    val scanSettings: StateFlow<ScanSettings> = _scanSettings.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val allDocuments: StateFlow<List<ScanDocumentWithPages>> = repository.allDocuments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredDocuments: StateFlow<List<ScanDocumentWithPages>> = combine(
        repository.allDocuments,
        _searchQuery,
        _libraryFilter,
    ) { docs, query, filter ->
        val q = query.trim().lowercase()
        docs.filter { item ->
            val matchesFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.PDF -> item.document.primaryFormat.equals("PDF", ignoreCase = true)
                LibraryFilter.IMAGES -> !item.document.primaryFormat.equals("PDF", ignoreCase = true)
                LibraryFilter.USB -> item.document.sourceType.equals("USB", ignoreCase = true)
                LibraryFilter.IMPORTED -> item.document.sourceType.equals("IMPORT", ignoreCase = true)
            }
            val matchesQuery = q.isEmpty() ||
                item.document.title.lowercase().contains(q) ||
                item.document.colorMode.lowercase().contains(q) ||
                item.document.primaryFormat.lowercase().contains(q)
            matchesFilter && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun observeDocument(docId: Long): StateFlow<ScanDocumentWithPages?> =
        repository.observeDocument(docId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // --- USB Actions ---
    fun refreshUsbDevices() {
        usbManager.refreshDevices(autoConnect = true)
    }

    fun requestUsbPermission(deviceName: String? = null) {
        usbManager.requestPermission(deviceName)
    }

    fun testScannerStatus() {
        viewModelScope.launch {
            val result = usbManager.queryStatusNow()
            result.onSuccess { status ->
                _events.emit(UiEvent.ShowMessage("Scanner status: $status"))
            }.onFailure { err ->
                _events.emit(UiEvent.ShowMessage(err.message ?: "Status check failed"))
            }
        }
    }

    fun resetUsbSession() {
        usbManager.disconnectAndReset()
        _events.tryEmit(UiEvent.ShowMessage("USB connection reset"))
    }

    fun clearLogs() {
        usbManager.clearLogs()
    }

    // --- Scan Settings ---
    fun setColorMode(mode: ColorMode) {
        _scanSettings.update { it.copy(colorMode = mode) }
    }

    fun setDpi(dpi: Int) {
        _scanSettings.update { it.copy(dpi = dpi) }
    }

    fun setPagePreset(preset: PagePreset) {
        val readyState = connectionState.value as? ConnectionState.Ready
        val maxW = readyState?.capabilities?.maxWidthInches ?: 8.5f
        val maxH = readyState?.capabilities?.maxHeightInches ?: 11.69f
        _scanSettings.update {
            it.copy(
                preset = preset,
                cropRect = if (preset == PagePreset.CUSTOM) it.cropRect
                else NormalizedCropRect.forPreset(preset, maxW, maxH),
            )
        }
    }

    fun setCustomCrop(rect: NormalizedCropRect) {
        _scanSettings.update { it.copy(preset = PagePreset.CUSTOM, cropRect = rect) }
    }

    fun setOutputFormat(format: OutputFormat) {
        _scanSettings.update { it.copy(outputFormat = format) }
    }

    fun setJpegQuality(quality: Int) {
        _scanSettings.update { it.copy(jpegQuality = quality.coerceIn(50, 100)) }
    }

    // --- Scan / Import Actions ---
    fun startUsbScan() {
        val settings = _scanSettings.value
        viewModelScope.launch {
            val scanResult = usbManager.performScan(settings)
            scanResult.onSuccess { bytes ->
                _isBusy.value = true
                val saveRes = repository.saveScannedImageBytes(
                    imageBytes = bytes,
                    colorMode = settings.colorMode,
                    dpi = settings.dpi,
                    outputFormat = settings.outputFormat,
                    jpegQuality = settings.jpegQuality,
                )
                _isBusy.value = false
                saveRes.onSuccess { docId ->
                    _events.emit(UiEvent.ShowMessage("Scan saved"))
                    _events.emit(UiEvent.OpenDocument(docId))
                }.onFailure { err ->
                    _events.emit(UiEvent.ShowMessage(err.message ?: "Failed to save scan"))
                }
            }.onFailure { err ->
                _events.emit(UiEvent.ShowMessage(err.message ?: "USB scan failed"))
            }
        }
    }

    fun cancelUsbScan() {
        usbManager.cancelActiveScan()
    }

    fun importImage(uri: Uri, targetDocumentId: Long? = null) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.importImageUri(
                uri = uri,
                targetDocumentId = targetDocumentId,
                outputFormat = _scanSettings.value.outputFormat,
            )
            _isBusy.value = false
            res.onSuccess { docId ->
                val msg = if (targetDocumentId != null) "Page added" else "Image imported"
                _events.emit(UiEvent.ShowMessage(msg))
                if (targetDocumentId == null) {
                    _events.emit(UiEvent.OpenDocument(docId))
                }
            }.onFailure { err ->
                _events.emit(UiEvent.ShowMessage(err.message ?: "Import failed"))
            }
        }
    }

    // --- Library & Document Actions ---
    fun updateSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun updateLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun renameDocument(docId: Long, newTitle: String) {
        viewModelScope.launch {
            repository.renameDocument(docId, newTitle)
            _events.emit(UiEvent.ShowMessage("Renamed document"))
        }
    }

    fun deleteDocument(doc: ScanDocumentWithPages) {
        viewModelScope.launch {
            repository.deleteDocument(doc)
            _events.emit(UiEvent.ShowMessage("Document deleted"))
        }
    }

    fun deletePage(page: ScanPageEntity) {
        viewModelScope.launch {
            repository.deletePage(page)
            _events.emit(UiEvent.ShowMessage("Page removed"))
        }
    }

    fun applyPageEnhancement(
        page: ScanPageEntity,
        rotationDegrees: Float,
        brightnessOffset: Float,
        contrastScale: Float,
        filterMode: PageFilterMode,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.enhancePage(page, rotationDegrees, brightnessOffset, contrastScale, filterMode)
            _isBusy.value = false
            res.onSuccess {
                _events.emit(UiEvent.ShowMessage("Page updated"))
            }.onFailure { err ->
                _events.emit(UiEvent.ShowMessage(err.message ?: "Could not update page"))
            }
        }
    }

    fun saveToDevice(doc: ScanDocumentWithPages, asPdf: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.saveDocumentToDevice(doc, asPdf)
            _isBusy.value = false
            res.onSuccess { location ->
                _events.emit(UiEvent.ShowMessage("Saved to $location"))
            }.onFailure { err ->
                _events.emit(UiEvent.ShowMessage(err.message ?: "Export failed"))
            }
        }
    }

    fun shareDocument(doc: ScanDocumentWithPages, asPdf: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createShareIntent(doc, asPdf)
            _isBusy.value = false
            res.onSuccess { intent ->
                _events.emit(UiEvent.LaunchShareIntent(intent))
            }.onFailure { err ->
                _events.emit(UiEvent.ShowMessage(err.message ?: "Could not share document"))
            }
        }
    }

    class Factory(
        private val usbManager: UsbScannerManager,
        private val repository: ScanRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DeskScanViewModel(usbManager, repository) as T
        }
    }
}
