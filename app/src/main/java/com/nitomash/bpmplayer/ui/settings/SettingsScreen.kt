package com.nitomash.bpmplayer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.bpm.PcmBpmDetector
import com.nitomash.bpmplayer.data.settings.AppSettings
import com.nitomash.bpmplayer.domain.tempo.TempoInput
import com.nitomash.bpmplayer.ui.common.LocalTempoUnit
import com.nitomash.bpmplayer.ui.common.tempoStringResource
import com.nitomash.bpmplayer.ui.common.LoadingPlaceholder

const val SETTINGS_ROUTE = "settings"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings?,
    linkHandlingAllowed: Boolean,
    onDetectorRangeChange: (Double, Double) -> Unit,
    onTempoInBarsChange: (Boolean) -> Unit,
    onOpenLinkHandlingSettings: () -> Unit,
    onDetectorRangeReset: () -> Unit = {},
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val unit = LocalTempoUnit.current
    var minInput by remember(settings?.detectorMinBpm) {
        mutableStateOf(TempoInput.fromBpm(settings?.detectorMinBpm ?: PcmBpmDetector.DEFAULT_MIN_BPM, unit))
    }
    var maxInput by remember(settings?.detectorMaxBpm) {
        mutableStateOf(TempoInput.fromBpm(settings?.detectorMaxBpm ?: PcmBpmDetector.DEFAULT_MAX_BPM, unit))
    }
    LaunchedEffect(unit) {
        minInput = minInput.inUnit(unit)
        maxInput = maxInput.inUnit(unit)
    }
    var minError by remember { mutableStateOf(false) }
    var maxError by remember { mutableStateOf(false) }
    var rangeError by remember { mutableStateOf(false) }

    fun save() {
        if (settings == null) return
        val min = minInput.bpm
        val max = maxInput.bpm
        minError = min == null || min !in AppSettings.BPM_LIMIT_MIN..AppSettings.BPM_LIMIT_MAX || minInput.text.toIntOrNull() == null
        maxError = max == null || max !in AppSettings.BPM_LIMIT_MIN..AppSettings.BPM_LIMIT_MAX || maxInput.text.toIntOrNull() == null
        rangeError = !minError && !maxError && min!! >= max!!
        if (minError || maxError || rangeError) return
        onDetectorRangeChange(min!!, max!!)
        onBack()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { save() },
                        enabled = settings != null,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = stringResource(R.string.settings_save),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        if (settings == null) {
            LoadingPlaceholder(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_tempo_in_bars), modifier = Modifier.weight(1f))
                Switch(checked = settings.tempoInBars, onCheckedChange = onTempoInBarsChange)
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!linkHandlingAllowed) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = stringResource(R.string.settings_link_handling_warning),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_link_handling),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = linkHandlingAllowed,
                        onCheckedChange = { onOpenLinkHandlingSettings() },
                    )
                }
                if (!linkHandlingAllowed) {
                    Text(
                        text = stringResource(R.string.link_handling_hint_message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    TextButton(onClick = onOpenLinkHandlingSettings) {
                        Text(stringResource(R.string.link_handling_hint_open_settings))
                    }
                }
            }
            Text(
                text = tempoStringResource(R.string.settings_detector_section),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.settings_detector_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                OutlinedTextField(
                    value = minInput.text,
                    onValueChange = {
                        minInput = minInput.edit(it, unit)
                        minError = false
                        rangeError = false
                    },
                    label = { Text(tempoStringResource(R.string.settings_min_bpm)) },
                    isError = minError,
                    supportingText = {
                        if (minError) {
                            Text(tempoStringResource(R.string.settings_bpm_error))
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = maxInput.text,
                    onValueChange = {
                        maxInput = maxInput.edit(it, unit)
                        maxError = false
                        rangeError = false
                    },
                    label = { Text(tempoStringResource(R.string.settings_max_bpm)) },
                    isError = maxError,
                    supportingText = {
                        if (maxError) {
                            Text(tempoStringResource(R.string.settings_bpm_error))
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            if (rangeError) {
                Text(
                    text = tempoStringResource(R.string.settings_range_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        onDetectorRangeReset()
                        minInput = TempoInput.fromBpm(PcmBpmDetector.DEFAULT_MIN_BPM, unit)
                        maxInput = TempoInput.fromBpm(PcmBpmDetector.DEFAULT_MAX_BPM, unit)
                        minError = false
                        maxError = false
                        rangeError = false
                    },
                ) {
                    Text(stringResource(R.string.settings_detector_reset))
                }
            }
        }
    }
}
