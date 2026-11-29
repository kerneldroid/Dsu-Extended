package com.dsu.extended.ui.screen.inspector

import android.app.Application
import android.net.Uri
import android.os.RemoteException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import com.dsu.extended.R
import com.dsu.extended.compat.GsiCompatibilityChecker
import com.dsu.extended.core.BaseViewModel
import com.dsu.extended.core.StorageManager
import com.dsu.extended.model.DSUInstallationSource
import com.dsu.extended.model.DsuSystemMetadata
import com.dsu.extended.model.Session
import com.dsu.extended.service.PrivilegedProvider
import com.dsu.extended.util.OperationMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class GsiInspectorViewModel @Inject constructor(
    application: Application,
    override val dataStore: DataStore<Preferences>,
    private val session: Session,
    storageManager: StorageManager,
) : BaseViewModel(dataStore) {

    private val checker = GsiCompatibilityChecker(application, session, storageManager)
    private val _uiState = MutableStateFlow(GsiInspectorUiState())
    val uiState: StateFlow<GsiInspectorUiState> = _uiState.asStateFlow()

    private var installedImageJob: Job? = null
    private var scanJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        installedImageJob?.cancel()
        if (!isRootMode()) {
            _uiState.update {
                it.copy(
                    panel = InspectorPanelState.PrivilegedRequired,
                    images = emptyList(),
                    selectedImage = null,
                    metadata = null,
                    metadataLoading = false,
                    sheet = InspectorSheetState.NONE,
                )
            }
            return
        }
        _uiState.update { it.copy(panel = InspectorPanelState.Loading, sheet = InspectorSheetState.NONE) }
        installedImageJob = viewModelScope.launch {
            try {
                val images = withContext(Dispatchers.IO) {
                    var options: List<InspectorImageOption>? = null
                    PrivilegedProvider.run {
                        options = getImagePrefixes()
                            .flatMap { prefix -> getDsuImages(prefix).map { InspectorImageOption(prefix, it) } }
                    }
                    options
                }
                if (images == null) {
                    showServiceError()
                    return@launch
                }
                val selected = _uiState.value.selectedImage?.takeIf { it in images } ?: images.firstOrNull()
                _uiState.update { it.copy(images = images, panel = InspectorPanelState.Ready) }
                loadMetadata(selected)
            } catch (_: RemoteException) {
                showServiceError()
            }
        }
    }

    fun selectImage(image: InspectorImageOption) {
        installedImageJob?.cancel()
        installedImageJob = viewModelScope.launch {
            try {
                loadMetadata(image)
            } catch (_: RemoteException) {
                showServiceError()
            }
        }
    }

    private suspend fun loadMetadata(image: InspectorImageOption?) {
        _uiState.update {
            it.copy(
                selectedImage = image,
                metadata = null,
                metadataLoading = image != null,
                sheet = InspectorSheetState.NONE,
            )
        }
        if (image == null) return
        val metadata = withContext(Dispatchers.IO) {
            var result: DsuSystemMetadata? = null
            PrivilegedProvider.run { result = inspectGsiMetadata(image.prefix, image.name) }
            result
        }
        _uiState.update { it.copy(metadata = metadata, metadataLoading = false) }
    }

    private fun showServiceError() {
        _uiState.update {
            it.copy(panel = InspectorPanelState.Error(R.string.partitions_service_unavailable), metadataLoading = false)
        }
    }

    fun scanImage(uri: Uri) {
        scanJob?.cancel()
        _uiState.update { it.copy(scanning = true, report = null) }
        scanJob = viewModelScope.launch {
            val report = checker.inspect(DSUInstallationSource.SingleSystemImage(uri))
            _uiState.update { it.copy(scanning = false, report = report) }
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
        _uiState.update { it.copy(scanning = false) }
    }

    fun dismissReport() {
        _uiState.update { it.copy(report = null) }
    }

    fun openImagePicker() {
        _uiState.update { it.copy(sheet = InspectorSheetState.IMAGE_PICKER) }
    }

    fun dismissImagePicker() {
        _uiState.update { it.copy(sheet = InspectorSheetState.NONE) }
    }

    private fun isRootMode(): Boolean {
        return when (session.getOperationMode()) {
            OperationMode.ROOT, OperationMode.SYSTEM, OperationMode.SYSTEM_AND_ROOT -> true
            else -> false
        }
    }
}
