package dev.chungjungsoo.gptmobile.presentation.ui.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.localruntime.AcceleratorOption
import dev.chungjungsoo.gptmobile.data.localruntime.AcceleratorUnavailableReason
import dev.chungjungsoo.gptmobile.data.localruntime.LocalAccelerators
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.model.GeminiSafetySettings
import dev.chungjungsoo.gptmobile.data.model.ThinkingEffort
import dev.chungjungsoo.gptmobile.data.model.automaticOfferedThinkingEfforts
import dev.chungjungsoo.gptmobile.data.model.nearestThinkingEffort
import dev.chungjungsoo.gptmobile.data.model.offeredThinkingEfforts
import dev.chungjungsoo.gptmobile.data.model.parseSupportedEffortOverride
import dev.chungjungsoo.gptmobile.data.model.thinkingEffortSuppressed
import dev.chungjungsoo.gptmobile.presentation.common.PlatformCheckBoxItem
import dev.chungjungsoo.gptmobile.presentation.common.RadioItem
import dev.chungjungsoo.gptmobile.presentation.common.isPlatformApiKeyValid
import dev.chungjungsoo.gptmobile.presentation.common.isPlatformApiUrlValid
import dev.chungjungsoo.gptmobile.presentation.ui.setup.DownloadedLocalModelOption
import dev.chungjungsoo.gptmobile.presentation.ui.setup.LocalModelPicker
import dev.chungjungsoo.gptmobile.util.isValidUrl
import kotlin.math.roundToInt

@Composable
fun PlatformNameDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    initialValue: String,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isPlatformNameDialogOpen) {
        PlatformNameDialog(
            initialValue = initialValue,
            onDismissRequest = settingViewModel::closePlatformNameDialog,
            onConfirmRequest = { name ->
                settingViewModel.updatePlatformName(name)
            }
        )
    }
}

@Composable
fun APIUrlDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    initialValue: String,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isApiUrlDialogOpen) {
        val platform by settingViewModel.platformState.collectAsStateWithLifecycle()
        APIUrlDialog(
            initialValue = initialValue,
            clientType = platform?.compatibleType,
            onDismissRequest = settingViewModel::closeApiUrlDialog,
            onConfirmRequest = { apiUrl ->
                settingViewModel.updateApiUrl(apiUrl)
            }
        )
    }
}

@Composable
fun APIKeyDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isApiTokenDialogOpen) {
        val platform by settingViewModel.platformState.collectAsStateWithLifecycle()
        APIKeyDialog(
            clientType = platform?.compatibleType,
            onDismissRequest = settingViewModel::closeApiTokenDialog
        ) { apiToken ->
            settingViewModel.updateApiToken(apiToken)
        }
    }
}

@Composable
fun ModelDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    model: String,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isApiModelDialogOpen) {
        ModelDialog(
            initModel = model,
            onDismissRequest = settingViewModel::closeApiModelDialog
        ) { m ->
            settingViewModel.updateApiModel(m)
        }
    }
}

@Composable
fun LocalModelDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    selectedCatalogEntryId: String,
    models: List<DownloadedLocalModelOption>,
    onNavigateToLocalModels: () -> Unit,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isApiModelDialogOpen) {
        LocalModelDialog(
            selectedCatalogEntryId = selectedCatalogEntryId,
            models = models,
            onDismissRequest = settingViewModel::closeApiModelDialog,
            onModelSelected = settingViewModel::updateApiModel,
            onNavigateToLocalModels = onNavigateToLocalModels
        )
    }
}

@Composable
fun TopKDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    topK: Int?,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isTopKDialogOpen) {
        TopKDialog(
            topK = topK,
            onDismissRequest = settingViewModel::closeTopKDialog
        ) { value ->
            settingViewModel.updateTopK(value)
        }
    }
}

@Composable
fun MaxTokensDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    maxTokens: Int?,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isMaxTokensDialogOpen) {
        MaxTokensDialog(
            maxTokens = maxTokens,
            maxTokensCap = settingViewModel.maxTokensCap(),
            onDismissRequest = settingViewModel::closeMaxTokensDialog
        ) { value ->
            settingViewModel.updateMaxTokens(value)
        }
    }
}

@Composable
fun AcceleratorDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    accelerator: String?,
    options: List<AcceleratorOption>,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isAcceleratorDialogOpen) {
        AcceleratorDialog(
            accelerator = accelerator,
            options = options,
            onDismissRequest = settingViewModel::closeAcceleratorDialog,
            onConfirmRequest = settingViewModel::updateAccelerator
        )
    }
}

@Composable
fun ThinkingEffortDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    platform: dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isThinkingEffortDialogOpen) {
        ThinkingEffortPickerDialog(
            platform = platform,
            onDismissRequest = settingViewModel::closeThinkingEffortDialog,
            onConfirmRequest = settingViewModel::updateThinkingEffort
        )
    }
}

@Composable
internal fun ThinkingEffortPickerDialog(
    platform: dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (String) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    val offered = offeredThinkingEfforts(platform)
    val stored = ThinkingEffort.fromStorage(platform.thinkingEffort)
    val selected = nearestThinkingEffort(stored, offered)
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.thinking_effort)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.thinking_effort_description))
                if (selected != stored && offered.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.thinking_effort_adjusted_description,
                            thinkingEffortLabel(selected),
                            thinkingEffortLabel(stored)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                offered.forEach { effort ->
                    RadioItem(
                        title = thinkingEffortLabel(effort),
                        description = thinkingEffortDescription(effort),
                        value = effort.storageValue,
                        selected = selected == effort
                    ) { value ->
                        onConfirmRequest(value)
                    }
                }
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
fun SupportedEffortLevelsDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    platform: dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isSupportedEffortLevelsDialogOpen) {
        SupportedEffortLevelsPickerDialog(
            platform = platform,
            onDismissRequest = settingViewModel::closeSupportedEffortLevelsDialog,
            onConfirmRequest = settingViewModel::updateSupportedEffortLevels,
            onAllowEffortAgain = settingViewModel::clearEffortRejectionForCurrentModel
        )
    }
}

@Composable
private fun SupportedEffortLevelsPickerDialog(
    platform: dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (List<ThinkingEffort>?) -> Unit,
    onAllowEffortAgain: () -> Unit
) {
    val automaticLevels = automaticOfferedThinkingEfforts(platform.compatibleType, platform.model)
    var useAutomatic by remember { mutableStateOf(platform.supportedEffortLevels == null) }
    var selected by remember {
        mutableStateOf(
            (parseSupportedEffortOverride(platform.supportedEffortLevels) ?: automaticLevels).toSet()
        )
    }
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.thinking_effort_supported_levels)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(stringResource(R.string.thinking_effort_supported_levels_description))
                if (thinkingEffortSuppressed(platform)) {
                    Text(stringResource(R.string.thinking_effort_rejected_description))
                    TextButton(onClick = onAllowEffortAgain) {
                        Text(stringResource(R.string.thinking_effort_allow_again))
                    }
                }
                PlatformCheckBoxItem(
                    selected = useAutomatic,
                    title = stringResource(R.string.thinking_effort_supported_levels_automatic),
                    description = thinkingEffortNames(automaticLevels),
                    onClickEvent = { useAutomatic = !useAutomatic }
                )
                ThinkingEffort.entries.forEach { effort ->
                    PlatformCheckBoxItem(
                        selected = effort in selected,
                        enabled = !useAutomatic,
                        title = thinkingEffortLabel(effort),
                        description = thinkingEffortDescription(effort),
                        onClickEvent = {
                            selected = if (effort in selected) selected - effort else selected + effort
                        }
                    )
                }
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = useAutomatic || selected.isNotEmpty(),
                onClick = {
                    onConfirmRequest(
                        if (useAutomatic) {
                            null
                        } else {
                            selected.sortedBy { effort -> effort.ordinal }
                        }
                    )
                }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun thinkingEffortDescription(effort: ThinkingEffort): String = when (effort) {
    ThinkingEffort.MINIMAL -> stringResource(R.string.thinking_effort_minimal_description)
    ThinkingEffort.LOW -> stringResource(R.string.thinking_effort_low_description)
    ThinkingEffort.MEDIUM -> stringResource(R.string.thinking_effort_medium_description)
    ThinkingEffort.HIGH -> stringResource(R.string.thinking_effort_high_description)
    ThinkingEffort.MAX -> stringResource(R.string.thinking_effort_max_description)
}

@Composable
fun TemperatureDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    temperature: Float?,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isTemperatureDialogOpen) {
        TemperatureDialog(
            temperature = temperature,
            onDismissRequest = settingViewModel::closeTemperatureDialog
        ) { temp ->
            settingViewModel.updateTemperature(temp)
        }
    }
}

@Composable
fun TopPDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    topP: Float?,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isTopPDialogOpen) {
        TopPDialog(
            topP = topP,
            onDismissRequest = settingViewModel::closeTopPDialog
        ) { p ->
            settingViewModel.updateTopP(p)
        }
    }
}

@Composable
fun SystemPromptDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    systemPrompt: String,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isSystemPromptDialogOpen) {
        SystemPromptDialog(
            prompt = systemPrompt,
            onDismissRequest = settingViewModel::closeSystemPromptDialog
        ) {
            settingViewModel.updateSystemPrompt(it)
        }
    }
}

@Composable
fun TimeoutDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    timeoutSeconds: Int,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isTimeoutDialogOpen) {
        TimeoutDialog(
            initialValue = timeoutSeconds,
            onDismissRequest = settingViewModel::closeTimeoutDialog,
            onConfirmRequest = settingViewModel::updateTimeout
        )
    }
}

@Composable
fun GeminiSafetySettingsDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    platform: PlatformV2,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isGeminiSafetyDialogOpen) {
        GeminiSafetySettingsDialog(
            platform = platform,
            onDismissRequest = settingViewModel::closeGeminiSafetyDialog,
            onConfirmRequest = settingViewModel::updateGeminiSafetySettings
        )
    }
}

@Composable
private fun PlatformNameDialog(
    initialValue: String,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (name: String) -> Unit
) {
    var platformName by remember { mutableStateOf(initialValue) }
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.platform_name)) },
        text = {
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = platformName,
                onValueChange = { platformName = it },
                label = { Text(stringResource(R.string.platform_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                supportingText = {
                    Text(stringResource(R.string.platform_name_supporting))
                }
            )
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = platformName.isNotBlank(),
                onClick = { onConfirmRequest(platformName) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun APIUrlDialog(
    initialValue: String,
    clientType: ClientType?,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (url: String) -> Unit
) {
    var apiUrl by remember { mutableStateOf(initialValue) }
    val isValid = if (clientType == ClientType.MISTRAL) {
        isPlatformApiUrlValid(clientType, apiUrl)
    } else {
        apiUrl.isNotBlank() && apiUrl.isValidUrl() && apiUrl.endsWith("/")
    }
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.api_url)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.api_url_cautions)
                )
                OutlinedTextField(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    value = apiUrl,
                    singleLine = true,
                    isError = !isValid,
                    onValueChange = { apiUrl = it },
                    label = {
                        Text(stringResource(R.string.api_url))
                    },
                    supportingText = {
                        if (clientType == ClientType.MISTRAL) {
                            Text(stringResource(R.string.mistral_api_url_requirement))
                        } else if (!isValid) {
                            Text(text = stringResource(R.string.invalid_api_url))
                        }
                    }
                )
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = isValid,
                onClick = { onConfirmRequest(apiUrl) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun APIKeyDialog(
    clientType: ClientType?,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (token: String) -> Unit
) {
    var token by remember { mutableStateOf("") }
    val isValid = isPlatformApiKeyValid(clientType, token)
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.api_key)) },
        text = {
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = token,
                onValueChange = { token = it },
                label = { Text(stringResource(R.string.api_key)) },
                singleLine = true,
                isError = !isValid,
                supportingText = {
                    if (!isValid) Text(stringResource(R.string.field_required))
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
            )
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = isValid,
                onClick = { onConfirmRequest(token) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun TimeoutDialog(
    initialValue: Int,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (timeoutSeconds: Int) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    var timeoutSeconds by remember { mutableStateOf(initialValue.toString()) }
    val parsedTimeout = timeoutSeconds.toIntOrNull()
    val isValidTimeout = parsedTimeout != null && parsedTimeout >= 0

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.timeout)) },
        text = {
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = timeoutSeconds,
                onValueChange = { timeoutSeconds = it },
                label = { Text(stringResource(R.string.timeout_seconds_label)) },
                singleLine = true,
                isError = !isValidTimeout,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                supportingText = {
                    Text(
                        text = if (isValidTimeout) {
                            stringResource(R.string.timeout_setting_description)
                        } else {
                            stringResource(R.string.timeout_invalid)
                        }
                    )
                }
            )
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = isValidTimeout,
                onClick = { onConfirmRequest(parsedTimeout!!) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun ModelDialog(
    initModel: String,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (model: String) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    var model by remember { mutableStateOf(initModel) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.api_model)) },
        text = {
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = model,
                onValueChange = { model = it },
                label = { Text(stringResource(R.string.model_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                supportingText = {
                    Text(stringResource(R.string.model_supporting))
                }
            )
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = model.isNotBlank(),
                onClick = { onConfirmRequest(model) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun LocalModelDialog(
    selectedCatalogEntryId: String,
    models: List<DownloadedLocalModelOption>,
    onDismissRequest: () -> Unit,
    onModelSelected: (String) -> Unit,
    onNavigateToLocalModels: () -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.api_model)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                LocalModelPicker(
                    models = models,
                    selectedCatalogEntryId = selectedCatalogEntryId,
                    onModelSelected = onModelSelected,
                    onNavigateToLocalModels = onNavigateToLocalModels
                )
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

@Composable
private fun TopKDialog(
    topK: Int?,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (topK: Int?) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    var textFieldTopK by remember { mutableStateOf(topK?.toString() ?: "") }
    val parsedTopK = textFieldTopK.toIntOrNull()
    val isUnset = textFieldTopK.isBlank()
    val isValid = isUnset || (parsedTopK != null && parsedTopK in PlatformSettingViewModel.MIN_TOP_K..PlatformSettingViewModel.MAX_TOP_K)

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.top_k_setting)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.top_k_setting_description))
                OutlinedTextField(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    value = textFieldTopK,
                    onValueChange = { textFieldTopK = it },
                    label = { Text(stringResource(R.string.top_k)) },
                    singleLine = true,
                    isError = !isValid,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    placeholder = { Text(stringResource(R.string.not_set)) },
                    supportingText = {
                        if (!isValid) {
                            Text(stringResource(R.string.top_k_invalid))
                        }
                    }
                )
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = isValid,
                onClick = { onConfirmRequest(if (isUnset) null else parsedTopK) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun MaxTokensDialog(
    maxTokens: Int?,
    maxTokensCap: Int = PlatformSettingViewModel.DEFAULT_MAX_TOKENS_CAP,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (maxTokens: Int?) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    var textFieldMaxTokens by remember { mutableStateOf(maxTokens?.toString() ?: "") }
    val parsedMaxTokens = textFieldMaxTokens.toIntOrNull()
    val isUnset = textFieldMaxTokens.isBlank()
    val isValid = isUnset ||
        (
            parsedMaxTokens != null &&
                parsedMaxTokens in PlatformSettingViewModel.MIN_MAX_TOKENS..maxTokensCap
            )

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.max_tokens_setting)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.max_tokens_setting_description))
                OutlinedTextField(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    value = textFieldMaxTokens,
                    onValueChange = { textFieldMaxTokens = it },
                    label = { Text(stringResource(R.string.max_tokens)) },
                    singleLine = true,
                    isError = !isValid,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    placeholder = { Text(stringResource(R.string.not_set)) },
                    supportingText = {
                        if (!isValid) {
                            Text(
                                stringResource(
                                    R.string.max_tokens_invalid,
                                    maxTokensCap
                                )
                            )
                        }
                    }
                )
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = isValid,
                onClick = { onConfirmRequest(if (isUnset) null else parsedMaxTokens) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun AcceleratorDialog(
    accelerator: String?,
    options: List<AcceleratorOption>,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (String) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.accelerator_setting)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.accelerator_setting_description))
                options.forEach { option ->
                    RadioItem(
                        title = acceleratorTitle(option.accelerator),
                        description = acceleratorUnavailableReason(option),
                        value = option.accelerator,
                        selected = LocalAccelerators.normalize(accelerator) == option.accelerator,
                        enabled = option.enabled
                    ) {
                        if (option.enabled) {
                            onConfirmRequest(option.accelerator)
                        }
                    }
                }
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

@Composable
private fun acceleratorTitle(accelerator: String): String = when (accelerator) {
    LocalAccelerators.AUTO -> stringResource(R.string.accelerator_auto)
    LocalAccelerators.GPU -> stringResource(R.string.accelerator_gpu)
    LocalAccelerators.NPU -> stringResource(R.string.accelerator_npu)
    else -> stringResource(R.string.accelerator_cpu)
}

@Composable
private fun acceleratorUnavailableReason(option: AcceleratorOption): String? {
    if (option.enabled) return null
    return when (option.unavailableReason) {
        AcceleratorUnavailableReason.DEVICE_NOT_SUPPORTED -> stringResource(R.string.accelerator_unavailable_device_npu)

        AcceleratorUnavailableReason.RUNTIME_NOT_INCLUDED -> stringResource(R.string.accelerator_unavailable_npu_runtime_missing)

        AcceleratorUnavailableReason.MODEL_HAS_NO_BUILD -> when (option.accelerator) {
            LocalAccelerators.GPU -> stringResource(R.string.accelerator_unavailable_model_no_gpu_build)
            LocalAccelerators.NPU -> stringResource(R.string.accelerator_unavailable_model_no_npu_build)
            else -> stringResource(R.string.accelerator_unavailable_model_no_cpu_build)
        }

        null -> null
    }
}

@Composable
private fun TemperatureDialog(
    temperature: Float?,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (temp: Float?) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    var textFieldTemperature by remember { mutableStateOf(temperature?.let { "%.1f".format(it) } ?: "") }
    var sliderTemperature by remember { mutableFloatStateOf(temperature ?: 1F) }
    var isUnset by remember { mutableStateOf(temperature == null) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.temperature_setting)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(stringResource(R.string.temperature_setting_description))
                OutlinedTextField(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    value = textFieldTemperature,
                    onValueChange = { t ->
                        textFieldTemperature = t
                        if (t.isBlank()) {
                            isUnset = true
                        } else {
                            val converted = t.toFloatOrNull()
                            converted?.let {
                                sliderTemperature = it.coerceIn(0F, 2F)
                                isUnset = false
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = {
                        Text(stringResource(R.string.temperature))
                    },
                    placeholder = {
                        Text(stringResource(R.string.not_set))
                    }
                )
                Slider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    value = sliderTemperature,
                    valueRange = 0F..2F,
                    steps = 19,
                    enabled = !isUnset,
                    onValueChange = { t ->
                        val rounded = (t * 10).roundToInt() / 10F
                        sliderTemperature = rounded
                        textFieldTemperature = "%.1f".format(rounded)
                        isUnset = false
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            textFieldTemperature = ""
                            isUnset = true
                        }
                    ) {
                        Text(stringResource(R.string.reset))
                    }
                }
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                onClick = { onConfirmRequest(if (isUnset) null else sliderTemperature) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun TopPDialog(
    topP: Float?,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (topP: Float?) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    var textFieldTopP by remember { mutableStateOf(topP?.let { "%.1f".format(it) } ?: "") }
    var sliderTopP by remember { mutableFloatStateOf(topP ?: 1F) }
    var isUnset by remember { mutableStateOf(topP == null) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.top_p_setting)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(stringResource(R.string.top_p_setting_description))
                OutlinedTextField(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    value = textFieldTopP,
                    onValueChange = { p ->
                        textFieldTopP = p
                        if (p.isBlank()) {
                            isUnset = true
                        } else {
                            p.toFloatOrNull()?.let {
                                val rounded = (it.coerceIn(0.1F, 1F) * 10).roundToInt() / 10F
                                sliderTopP = rounded
                                isUnset = false
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = {
                        Text(stringResource(R.string.top_p))
                    },
                    placeholder = {
                        Text(stringResource(R.string.not_set))
                    }
                )
                Slider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    value = sliderTopP,
                    valueRange = 0.1F..1F,
                    steps = 8,
                    enabled = !isUnset,
                    onValueChange = { t ->
                        val rounded = (t * 10).roundToInt() / 10F
                        sliderTopP = rounded
                        textFieldTopP = "%.1f".format(rounded)
                        isUnset = false
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            textFieldTopP = ""
                            isUnset = true
                        }
                    ) {
                        Text(stringResource(R.string.reset))
                    }
                }
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                onClick = { onConfirmRequest(if (isUnset) null else sliderTopP) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun SystemPromptDialog(
    prompt: String,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (text: String) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    var textFieldPrompt by remember { mutableStateOf(prompt) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.system_prompt_setting)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(stringResource(R.string.system_prompt_description))
                OutlinedTextField(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    value = textFieldPrompt,
                    onValueChange = { textFieldPrompt = it },
                    label = {
                        Text(stringResource(R.string.system_prompt))
                    }
                )
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                onClick = { onConfirmRequest(textFieldPrompt) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun GeminiSafetySettingsDialog(
    platform: PlatformV2,
    onDismissRequest: () -> Unit,
    onConfirmRequest: (String, String, String, String) -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }
    var harassment by remember { mutableStateOf(GeminiSafetySettings.normalizeThreshold(platform.harassmentSafetyThreshold)) }
    var hateSpeech by remember { mutableStateOf(GeminiSafetySettings.normalizeThreshold(platform.hateSpeechSafetyThreshold)) }
    var sexuallyExplicit by remember { mutableStateOf(GeminiSafetySettings.normalizeThreshold(platform.sexuallyExplicitSafetyThreshold)) }
    var dangerousContent by remember { mutableStateOf(GeminiSafetySettings.normalizeThreshold(platform.dangerousContentSafetyThreshold)) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.gemini_safety_settings)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                SafetyThresholdDropdown(
                    label = stringResource(R.string.gemini_safety_harassment),
                    selectedThreshold = harassment,
                    onThresholdSelected = { harassment = it }
                )
                SafetyThresholdDropdown(
                    label = stringResource(R.string.gemini_safety_hate_speech),
                    selectedThreshold = hateSpeech,
                    onThresholdSelected = { hateSpeech = it }
                )
                SafetyThresholdDropdown(
                    label = stringResource(R.string.gemini_safety_sexually_explicit),
                    selectedThreshold = sexuallyExplicit,
                    onThresholdSelected = { sexuallyExplicit = it }
                )
                SafetyThresholdDropdown(
                    label = stringResource(R.string.gemini_safety_dangerous_content),
                    selectedThreshold = dangerousContent,
                    onThresholdSelected = { dangerousContent = it }
                )
            }
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                onClick = { onConfirmRequest(harassment, hateSpeech, sexuallyExplicit, dangerousContent) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SafetyThresholdDropdown(
    label: String,
    selectedThreshold: String,
    onThresholdSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it }
    ) {
        OutlinedTextField(
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, true)
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            value = stringResource(GeminiSafetySettings.labelResFor(selectedThreshold)),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            }
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            GeminiSafetySettings.supportedThresholds.forEach { threshold ->
                DropdownMenuItem(
                    text = { Text(stringResource(GeminiSafetySettings.labelResFor(threshold))) },
                    onClick = {
                        onThresholdSelected(threshold)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun DeletePlatformDialog(
    dialogState: PlatformSettingViewModel.DialogState,
    settingViewModel: PlatformSettingViewModel
) {
    if (dialogState.isDeleteDialogOpen) {
        DeletePlatformDialog(
            onDismissRequest = settingViewModel::closeDeleteDialog,
            onConfirmRequest = settingViewModel::deletePlatform
        )
    }
}

@Composable
private fun DeletePlatformDialog(
    onDismissRequest: () -> Unit,
    onConfirmRequest: () -> Unit
) {
    val configuration = LocalWindowInfo.current
    val screenWidth = with(LocalDensity.current) { configuration.containerSize.width.toDp() }
    val screenHeight = with(LocalDensity.current) { configuration.containerSize.height.toDp() }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = screenWidth - 40.dp)
            .heightIn(max = screenHeight - 80.dp),
        title = { Text(text = stringResource(R.string.delete_platform)) },
        text = {
            Text(stringResource(R.string.delete_platform_confirmation))
        },
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(onClick = onConfirmRequest) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
