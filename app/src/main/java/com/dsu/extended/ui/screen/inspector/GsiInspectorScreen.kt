package com.dsu.extended.ui.screen.inspector

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dsu.extended.R
import com.dsu.extended.model.DsuSystemMetadata
import com.dsu.extended.ui.components.AppScaffold
import com.dsu.extended.ui.components.PreferenceItem
import com.dsu.extended.ui.components.buttons.SecondaryButton
import com.dsu.extended.ui.components.CardBox
import com.dsu.extended.ui.components.DialogLikeBottomSheet
import com.dsu.extended.ui.components.ExpressiveIndeterminateLoadingBar
import com.dsu.extended.ui.components.SimpleCard
import com.dsu.extended.ui.screen.Destinations
import com.dsu.extended.ui.sdialogs.GsiCompatibilitySheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GsiInspectorScreen(
    navigate: (String) -> Unit,
    viewModel: GsiInspectorViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.scanImage(uri)
    }

    AppScaffold(
        title = { Text(text = stringResource(id = R.string.inspector_title), style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
            IconButton(onClick = { navigate(Destinations.Up) }) {
                Icon(imageVector = Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
            }
        },
        actions = {
            IconButton(onClick = { viewModel.refresh() }) {
                Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null)
            }
        },
        scrollBehavior = null,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "scan") {
                SimpleCard(
                    modifier = Modifier.fillMaxWidth(),
                    cardTitle = stringResource(id = R.string.inspector_scan_title),
                    text = stringResource(id = R.string.inspector_scan_description),
                ) {
                    if (uiState.scanning) {
                        ExpressiveIndeterminateLoadingBar(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            progressColor = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.primaryContainer,
                        )
                        TextButton(onClick = viewModel::cancelScan) {
                            Text(stringResource(id = R.string.partitions_cancel))
                        }
                    } else {
                        TextButton(onClick = { imageLauncher.launch(arrayOf("*/*")) }) {
                            Text(stringResource(id = R.string.inspector_scan_choose))
                        }
                    }
                }
            }
            item(key = "installed") {
                when (val panel = uiState.panel) {
                    InspectorPanelState.Loading -> InfoCard(stringResource(id = R.string.inspector_loading_images))
                    InspectorPanelState.PrivilegedRequired -> PrivilegedRequiredPanel()
                    is InspectorPanelState.Error -> ErrorPanel(panel.messageRes, viewModel::refresh)
                    InspectorPanelState.Ready -> SimpleCard(
                        modifier = Modifier.fillMaxWidth(),
                        cardTitle = stringResource(id = R.string.inspector_installed_title),
                        text = uiState.selectedImage?.label ?: stringResource(id = R.string.partitions_empty),
                    ) {
                        if (uiState.images.isNotEmpty()) {
                            TextButton(onClick = viewModel::openImagePicker) {
                                Text(stringResource(id = R.string.inspector_pick_image))
                            }
                        }
                    }
                }
            }
            if (uiState.panel == InspectorPanelState.Ready && uiState.selectedImage != null) {
                item(key = "metadata") { MetadataCard(uiState) }
            }
        }
    }

    uiState.report?.let { report ->
        GsiCompatibilitySheet(report = report, onCancel = viewModel::dismissReport)
    }

    if (uiState.sheet == InspectorSheetState.IMAGE_PICKER) {
        ImagePickerSheet(uiState = uiState, viewModel = viewModel)
    }
}

@Composable
private fun InfoCard(text: String) {
    SimpleCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        cardTitle = stringResource(id = R.string.inspector_title),
    ) {
        ExpressiveIndeterminateLoadingBar(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            progressColor = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PrivilegedRequiredPanel() {
    SimpleCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        cardTitle = stringResource(id = R.string.partitions_privileged_title),
        text = stringResource(id = R.string.inspector_privileged_description),
        cardColor = MaterialTheme.colorScheme.errorContainer,
    )
}

@Composable
private fun ErrorPanel(messageRes: Int, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SimpleCard(cardTitle = stringResource(id = messageRes))
        SecondaryButton(text = stringResource(id = R.string.partitions_retry), onClick = onRetry)
    }
}

@Composable
private fun MetadataCard(uiState: GsiInspectorUiState) {
    CardBox(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(id = R.string.inspector_metadata_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        if (uiState.metadataLoading) {
            ExpressiveIndeterminateLoadingBar(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                progressColor = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
            )
        } else {
            MetadataRows(metadata = uiState.metadata)
        }
    }
}

@Composable
private fun MetadataRows(metadata: DsuSystemMetadata?) {
    if (metadata == null) {
        Text(
            text = stringResource(id = R.string.inspector_mount_failed),
            style = MaterialTheme.typography.bodyMedium,
        )
        return
    }
    val rows = listOf(
        stringResource(id = R.string.inspector_meta_android_version) to metadata.androidVersion,
        stringResource(id = R.string.inspector_meta_sdk_version) to metadata.sdkVersion.takeIf { it > 0 }?.toString().orEmpty(),
        stringResource(id = R.string.inspector_meta_cpu_abi) to metadata.cpuAbi,
        stringResource(id = R.string.inspector_meta_vndk) to metadata.vndkVersion,
        stringResource(id = R.string.inspector_meta_security_patch) to metadata.securityPatch,
        stringResource(id = R.string.inspector_meta_fingerprint) to metadata.buildFingerprint,
        stringResource(id = R.string.inspector_meta_treble) to stringResource(
            id = if (metadata.isTrebleCompliant) R.string.yes else R.string.no,
        ),
    )
    rows.forEach { (label, value) ->
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value.ifBlank { stringResource(id = R.string.inspector_unknown_value) },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun ImagePickerSheet(
    uiState: GsiInspectorUiState,
    viewModel: GsiInspectorViewModel,
) {
    DialogLikeBottomSheet(
        icon = Icons.Rounded.Folder,
        title = stringResource(id = R.string.inspector_pick_image),
        confirmText = stringResource(id = R.string.partitions_confirm),
        cancelText = stringResource(id = R.string.partitions_cancel),
        onClickCancel = { viewModel.dismissImagePicker() },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                uiState.images.forEachIndexed { index, image ->
                    PreferenceItem(
                        shapes = ListItemDefaults.segmentedShapes(index = index, count = uiState.images.size),
                        title = image.name,
                        description = image.prefix.trim('/'),
                        icon = Icons.Rounded.Folder,
                        onClick = { viewModel.selectImage(image) },
                    )
                }
            }
        },
    )
}
