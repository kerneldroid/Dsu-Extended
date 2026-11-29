package com.dsu.extended.ui.screen.inspector

import com.dsu.extended.compat.GsiCompatibilityReport
import com.dsu.extended.model.DsuSystemMetadata

data class InspectorImageOption(
    val prefix: String,
    val name: String,
) {
    val label: String get() = "${prefix.trim('/')}/$name"
}

sealed interface InspectorPanelState {
    data object Loading : InspectorPanelState
    data object PrivilegedRequired : InspectorPanelState
    data object Ready : InspectorPanelState
    data class Error(val messageRes: Int) : InspectorPanelState
}

enum class InspectorSheetState {
    NONE,
    IMAGE_PICKER,
}

data class GsiInspectorUiState(
    val panel: InspectorPanelState = InspectorPanelState.Loading,
    val images: List<InspectorImageOption> = emptyList(),
    val selectedImage: InspectorImageOption? = null,
    val metadata: DsuSystemMetadata? = null,
    val metadataLoading: Boolean = false,
    val scanning: Boolean = false,
    val report: GsiCompatibilityReport? = null,
    val sheet: InspectorSheetState = InspectorSheetState.NONE,
)
