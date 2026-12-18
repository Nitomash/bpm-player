package com.nitomash.bpmplayer.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.domain.tempo.TempoUnit

val LocalTempoUnit = staticCompositionLocalOf { TempoUnit.BPM }

@Composable
fun tempoStringResource(id: Int, vararg formatArgs: Any): String {
    val resource = if (LocalTempoUnit.current == TempoUnit.BARS) barsResource(id) else id
    return stringResource(resource, *formatArgs)
}

fun barsResource(id: Int): Int = when (id) {
    R.string.bpm_unknown -> R.string.bars_unknown
    R.string.bpm_value, R.string.editor_bpm_value -> R.string.bars_value
    R.string.bpm_value_source -> R.string.bars_value_source
    R.string.editor_manual_label -> R.string.bars_manual_label
    R.string.editor_tap_hint -> R.string.bars_tap_hint
    R.string.editor_detect_label, R.string.library_detect_bpm, R.string.library_bpm_prompt_title -> R.string.bars_detect
    R.string.editor_detect_hint_cd -> R.string.bars_detect_hint_cd
    R.string.editor_detect_hint -> R.string.bars_detect_hint
    R.string.editor_detect_running -> R.string.bars_detect_running
    R.string.mass_title, R.string.mass_notification_title, R.string.settings_detector_section -> R.string.bars_detection
    R.string.mass_setup_title, R.string.library_mass_bpm -> R.string.bars_mass_detection
    R.string.mass_notification_done -> R.string.bars_notification_done
    R.string.mass_notification_denied -> R.string.bars_notification_denied
    R.string.mass_existing_title -> R.string.bars_existing_title
    R.string.mass_conflict_detail -> R.string.bars_conflict_detail
    R.string.library_bpm_prompt_message -> R.string.bars_prompt_message
    R.string.library_sort_by_bpm -> R.string.bars_sort
    R.string.playlist_sort_bpm_asc -> R.string.bars_sort_asc
    R.string.playlist_sort_bpm_desc -> R.string.bars_sort_desc
    R.string.playlist_min_bpm, R.string.settings_min_bpm -> R.string.bars_min
    R.string.playlist_max_bpm, R.string.settings_max_bpm -> R.string.bars_max
    R.string.settings_bpm_error -> R.string.bars_range_error
    R.string.settings_range_error -> R.string.bars_range_order_error
    R.string.playlist_empty -> R.string.bars_playlist_empty
    R.string.player_edit_bpm -> R.string.bars_edit
    R.string.player_tempo_adjustment_bpm -> R.string.bars_adjustment
    R.string.import_bpmmeta_added -> R.string.bars_import_added
    else -> id
}
