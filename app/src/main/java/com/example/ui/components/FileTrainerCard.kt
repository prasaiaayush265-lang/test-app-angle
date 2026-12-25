package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.FileTrainingUiState
import com.example.data.TargetPackageRule
import com.example.data.TrainedFileRecord
import com.example.domain.FileTrainingProcessor
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldTertiary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileTrainerCard(
    trainedFiles: List<TrainedFileRecord>,
    targetPackages: List<TargetPackageRule>,
    fileTrainingState: FileTrainingUiState,
    onTrainFromFiles: (uris: List<Uri>, pastedCode: String, focusHint: String, selectedPackage: String, customPrompt: String, hookRule: String, blockRule: String, speedMult: Float) -> Unit,
    onRemoveTrainedFile: (String) -> Unit,
    onClearTrainedFiles: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focusHint by remember { mutableStateOf("") }
    var pastedCode by remember { mutableStateOf("") }
    var actionDirective by remember { mutableStateOf("Instantly snap to Head on jump/crouch, skip body/chest, bypass all skins.") }
    var hookDirective by remember { mutableStateOf("Direct head hook & 120 FPS high-precision snap vector.") }
    var blockDirective by remember { mutableStateOf("Block chest, torso, legs, feet, and aside HUD regions all time.") }
    var speedMultiplier by remember { mutableStateOf("1.25x") }
    var missCount by remember { mutableStateOf(0) }

    var selectedPackage by remember(targetPackages) {
        mutableStateOf(targetPackages.firstOrNull { it.enabled }?.packageName.orEmpty())
    }
    var customPackageDraft by remember { mutableStateOf("") }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val chosenPkg = customPackageDraft.trim().ifBlank { selectedPackage }
            val mult = speedMultiplier.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 1.0f
            onTrainFromFiles(uris, pastedCode, "Focus: $focusHint | Action: $actionDirective | Hook: $hookDirective | Block: $blockDirective", chosenPkg, actionDirective, hookDirective, blockDirective, mult)
        }
    }

    val isBusy = fileTrainingState is FileTrainingUiState.Processing ||
        fileTrainingState is FileTrainingUiState.Streaming
    val cpuBudget = remember { FileTrainingProcessor.getProcessorBudget() }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, CyanPrimary.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        tint = CyanPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Autonomous AI Prompt Command Center & Trainer",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Max CPU power (${cpuBudget.cpuCores} cores, ${cpuBudget.maxHeapMb}MB heap) • Self-trains on misses",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (trainedFiles.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearTrainedFiles,
                        enabled = !isBusy,
                        modifier = Modifier.testTag("clear_trained_files_btn")
                    ) {
                        Text("Clear")
                    }
                }
            }

            // Target Package Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Target Package to Hook & Apply AI Rules To:",
                    style = MaterialTheme.typography.labelLarge,
                    color = AmberSecondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedPackage.isBlank() && customPackageDraft.isBlank(),
                        onClick = {
                            selectedPackage = ""
                            customPackageDraft = ""
                        },
                        label = { Text("All Active Apps", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EmeraldTertiary.copy(alpha = 0.22f),
                            selectedLabelColor = EmeraldTertiary
                        )
                    )
                    targetPackages.forEach { pkgRule ->
                        FilterChip(
                            selected = selectedPackage == pkgRule.packageName && customPackageDraft.isBlank(),
                            onClick = {
                                selectedPackage = pkgRule.packageName
                                customPackageDraft = ""
                            },
                            label = {
                                Text(
                                    "${pkgRule.label} (${pkgRule.packageName})",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanPrimary.copy(alpha = 0.22f),
                                selectedLabelColor = CyanPrimary
                            )
                        )
                    }
                }
                OutlinedTextField(
                    value = customPackageDraft,
                    onValueChange = { customPackageDraft = it },
                    label = { Text("Or type target package (e.g. com.dts.freefireth)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("file_trainer_package_input")
                )
            }

            // Prompt Command Section (What to do, what to hook, what to block, how fast)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Live AI Autonomous Steering & Prompt Center:",
                    style = MaterialTheme.typography.labelLarge,
                    color = CyanPrimary
                )
                OutlinedTextField(
                    value = actionDirective,
                    onValueChange = { actionDirective = it },
                    label = { Text("What to do / Target (e.g. track jumping/crouching heads instantly)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hookDirective,
                    onValueChange = { hookDirective = it },
                    label = { Text("What to Hook / Snap (e.g. direct head bone vector, 120 FPS snap)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = blockDirective,
                    onValueChange = { blockDirective = it },
                    label = { Text("What to Block (e.g. chest, legs, side HUD buttons)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = speedMultiplier,
                        onValueChange = { speedMultiplier = it },
                        label = { Text("Speed / Multiplier (e.g. 1.5x)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = {
                            missCount++
                            val chosenPkg = customPackageDraft.trim().ifBlank { selectedPackage }
                            val mult = speedMultiplier.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 1.0f
                            onTrainFromFiles(emptyList(), pastedCode, "Miss-Correction #${missCount}: $focusHint", chosenPkg, actionDirective, hookDirective, blockDirective, mult)
                        },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("miss_recalibrate_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Missed? Retrain ($missCount)")
                    }
                }
            }

            OutlinedTextField(
                value = pastedCode,
                onValueChange = { pastedCode = it },
                label = { Text("Paste Code / Engine / Hitbox Script (optional)") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("file_trainer_code_input")
            )

            OutlinedTextField(
                value = focusHint,
                onValueChange = { focusHint = it },
                label = { Text("Additional Notes (optional)") },
                maxLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("file_trainer_focus_input")
            )

            Button(
                onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pick_training_files_btn"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanPrimary,
                    contentColor = Color(0xFF061018)
                )
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF061018)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Running Strongest AI & Self-Training...", fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(
                        imageVector = Icons.Default.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Pick Files / ZIPs (Up to 1 GB) & Train AI",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (pastedCode.isNotBlank()) {
                OutlinedButton(
                    onClick = {
                        val chosenPkg = customPackageDraft.trim().ifBlank { selectedPackage }
                        val mult = speedMultiplier.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 1.0f
                        onTrainFromFiles(emptyList(), pastedCode, focusHint, chosenPkg, actionDirective, hookDirective, blockDirective, mult)
                    },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("train_code_only_btn")
                ) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Train From Pasted Code & Apply AI Hook")
                }
            }

            when (fileTrainingState) {
                is FileTrainingUiState.Processing -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = fileTrainingState.statusText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CyanPrimary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                is FileTrainingUiState.Streaming -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Analyzing with strongest AI reasoning: ${fileTrainingState.partialText.take(200)}...",
                            style = MaterialTheme.typography.labelSmall,
                            color = CyanPrimary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                is FileTrainingUiState.Success -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = EmeraldTertiary.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, EmeraldTertiary.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = EmeraldTertiary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "AI Trained & Hook Active (${fileTrainingState.appliedPackage.ifBlank { "All Apps" }}): ${fileTrainingState.headsFound} Heads • ${fileTrainingState.bodiesFound} Bodies • ${fileTrainingState.blocksFound} Blocks",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = EmeraldTertiary
                                )
                                Text(
                                    text = fileTrainingState.summary,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (fileTrainingState.headSitAndLand.isNotBlank()) {
                                    Text(
                                        text = "Head Sit & Land: ${fileTrainingState.headSitAndLand}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CyanPrimary
                                    )
                                }
                                if (fileTrainingState.shootSummary.isNotBlank()) {
                                    Text(
                                        text = "Shoot & Hook: ${fileTrainingState.shootSummary}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AmberSecondary
                                    )
                                }
                            }
                        }
                    }
                }
                is FileTrainingUiState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = fileTrainingState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                FileTrainingUiState.Idle -> Unit
            }

            if (trainedFiles.isNotEmpty()) {
                Text(
                    text = "Trained Knowledge Files & Code (${trainedFiles.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = AmberSecondary
                )
                trainedFiles.forEach { rec ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = CyanPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = rec.fileName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${FileTrainingProcessor.formatFileSize(rec.sizeBytes)} • ${rec.headsFound}H/${rec.bodiesFound}B/${rec.blocksFound}Blk • ${rec.appliedPackage.ifBlank { "All Apps" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldTertiary
                                )
                                if (rec.headSitAndLandSummary.isNotBlank()) {
                                    Text(
                                        text = "Sit/Land: ${rec.headSitAndLandSummary}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CyanPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onRemoveTrainedFile(rec.id) },
                                enabled = !isBusy,
                                modifier = Modifier.testTag("remove_trained_file_${rec.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Remove trained file ${rec.fileName}",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
