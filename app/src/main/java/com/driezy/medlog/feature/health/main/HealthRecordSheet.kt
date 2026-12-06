package com.driezy.medlog.feature.health

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.driezy.medlog.R
import com.driezy.medlog.capability.voice.VoiceInputPhase
import com.driezy.medlog.capability.voice.VoiceInputUiState
import com.driezy.medlog.data.model.HealthType
import com.driezy.medlog.ui.components.VoiceInputTrailingIcon
import com.driezy.medlog.ui.components.messageText
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.emphasizedTypography
import com.driezy.medlog.ui.util.BloodPressureClassBadge
import com.driezy.medlog.ui.util.MedLogHapticEffect
import com.driezy.medlog.ui.util.labelRes
import com.driezy.medlog.ui.util.rememberMedLogHaptics
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddEditHealthSheet(
    draft: HealthDraftState,
    onDismiss: () -> Unit,
    onTypeChange: (HealthType) -> Unit,
    onValueChange: (String) -> Unit,
    onSecondaryChange: (String) -> Unit,
    onNotesChange: (String) -> Unit,
    onTimeChange: (Long) -> Unit,
    onOcrScan: () -> Unit,
    onBpx1Sync: () -> Unit,
    voiceInput: VoiceInputUiState,
    onStartVoiceInput: () -> Unit,
    onStopVoiceInput: () -> Unit,
    onSave: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, HealthRecordSheetEnabledStates)
    val performHaptic = rememberMedLogHaptics()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                if (draft.editingId ==
                    null
                ) {
                    stringResource(R.string.health_sheet_add_title)
                } else {
                    stringResource(R.string.health_sheet_edit_title)
                },
                style = MaterialTheme.emphasizedTypography.titleLarge,
            )

            // ── 记录时间选择器 ─────────────────────────────────────────
            HealthTimePicker(
                timestampMs = draft.timestamp,
                onTimeChange = onTimeChange,
            )

            // ── 类型选择器 ─────────────────────────────────────────────
            Text(
                stringResource(R.string.health_type_selector_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HealthType.entries.forEach { type ->
                    FilterChip(
                        selected = draft.type == type,
                        onClick = {
                            performHaptic(MedLogHapticEffect.SEGMENT_TICK)
                            onTypeChange(type)
                        },
                        label = { Text(stringResource(type.labelRes)) },
                        leadingIcon = {
                            MedLogIcon(healthTypeIcon(type), null, Modifier.size(16.dp))
                        },
                    )
                }
            }

            // ── 数值输入 ───────────────────────────────────────────────
            if (draft.type == HealthType.BLOOD_PRESSURE) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = draft.value,
                        onValueChange = onValueChange,
                        label = { Text(stringResource(R.string.health_bp_systolic)) },
                        suffix = { Text("mmHg") },
                        supportingText = { Text("90–140 mmHg") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = draft.secondaryValue,
                        onValueChange = onSecondaryChange,
                        label = { Text(stringResource(R.string.health_bp_diastolic)) },
                        suffix = { Text("mmHg") },
                        supportingText = { Text("60–90 mmHg") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                val systolic = draft.value.toDoubleOrNull()
                val diastolic = draft.secondaryValue.toDoubleOrNull()
                if (systolic != null && diastolic != null && systolic > 0 && diastolic > 0) {
                    BloodPressureClassBadge(
                        classification = HealthType.classifyBloodPressure(systolic, diastolic),
                    )
                }
            } else {
                OutlinedTextField(
                    value = draft.value,
                    onValueChange = onValueChange,
                    label = { Text(stringResource(draft.type.labelRes)) },
                    suffix = { Text(draft.type.unit) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = {
                        val type = draft.type
                        if (type != HealthType.WEIGHT) {
                            Text(
                                stringResource(
                                    R.string.health_normal_range,
                                    type.normalMin.toString(),
                                    type.normalMax.toString(),
                                    type.unit,
                                ),
                            )
                        }
                    },
                )
            }

            // ── 录入辅助动作（拍照识别 / 蓝牙血压计） ───────────────
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                AssistChip(
                    onClick = {
                        performHaptic(MedLogHapticEffect.CONFIRM)
                        onOcrScan()
                    },
                    label = { Text(stringResource(R.string.ocr_health_scan_chip)) },
                    leadingIcon = { MedLogIcon(MedLogIcons.CameraAlt, null, Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f),
                )
                if (draft.type == HealthType.BLOOD_PRESSURE) {
                    AssistChip(
                        onClick = {
                            performHaptic(MedLogHapticEffect.CONFIRM)
                            onBpx1Sync()
                        },
                        label = { Text(stringResource(R.string.bpx1_sync_chip)) },
                        leadingIcon = { MedLogIcon(MedLogIcons.MonitorHeart, null, Modifier.size(18.dp)) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // ── 备注 ──────────────────────────────────────────────────
            OutlinedTextField(
                value = draft.notes,
                onValueChange = onNotesChange,
                label = { Text(stringResource(R.string.common_notes_hint)) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
                leadingIcon = { MedLogIcon(MedLogIcons.Notes, null) },
                trailingIcon = {
                    VoiceInputTrailingIcon(
                        voiceInput = voiceInput,
                        onStartVoiceInput = onStartVoiceInput,
                        onStopVoiceInput = onStopVoiceInput,
                    )
                },
                supportingText = {
                    voiceInput.messageText()?.let { Text(it) }
                },
                isError = voiceInput.phase == VoiceInputPhase.ERROR,
            )

            // ── 操作按钮 ──────────────────────────────────────────────
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.common_action_cancel)) }
                val isValid = draft.value.toDoubleOrNull() != null &&
                    (draft.type != HealthType.BLOOD_PRESSURE || draft.secondaryValue.toDoubleOrNull() != null)
                Button(
                    onClick = {
                        performHaptic(MedLogHapticEffect.CONFIRM)
                        onSave()
                    },
                    enabled = isValid,
                    modifier = Modifier.weight(2f),
                ) { Text(stringResource(R.string.common_action_save)) }
            }
        }
    }
}

// ─── 时间选择器组件 ──────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HealthTimePicker(timestampMs: Long, onTimeChange: (Long) -> Unit) {
    val zoned = remember(timestampMs) { Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()) }
    val dateFmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd") }
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm") }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    Text(
        stringResource(R.string.health_record_time),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        AssistChip(
            onClick = { showDatePicker = true },
            label = { Text(dateFmt.format(zoned.toLocalDate())) },
            leadingIcon = { MedLogIcon(MedLogIcons.CalendarMonth, null, Modifier.size(18.dp)) },
            modifier = Modifier.weight(1f),
        )
        AssistChip(
            onClick = { showTimePicker = true },
            label = { Text(timeFmt.format(zoned.toLocalTime())) },
            leadingIcon = { MedLogIcon(MedLogIcons.Schedule, null, Modifier.size(18.dp)) },
            modifier = Modifier.weight(1f),
        )
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = timestampMs)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { selectedMs ->
                        val selectedDate = Instant.ofEpochMilli(selectedMs).atZone(ZoneId.systemDefault()).toLocalDate()
                        val merged = zoned
                            .withYear(selectedDate.year)
                            .withMonth(selectedDate.monthValue)
                            .withDayOfMonth(selectedDate.dayOfMonth)
                        onTimeChange(merged.toInstant().toEpochMilli())
                    }
                    showDatePicker = false
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        ) {
            DatePicker(state = datePickerState, showModeToggle = false)
        }
    }

    if (showTimePicker) {
        val tpState = rememberTimePickerState(
            initialHour = zoned.hour,
            initialMinute = zoned.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val merged = zoned
                        .withHour(tpState.hour)
                        .withMinute(tpState.minute)
                        .withSecond(0)
                        .withNano(0)
                    onTimeChange(merged.toInstant().toEpochMilli())
                    showTimePicker = false
                }) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            text = { TimePicker(state = tpState) },
            title = null,
        )
    }
}
