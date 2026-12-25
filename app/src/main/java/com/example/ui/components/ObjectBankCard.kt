package com.example.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.MAX_TRACKED_OBJECTS
import com.example.data.ObjectRole
import com.example.data.TargetRange
import com.example.data.TrackedObjectEntry
import com.example.ui.screens.StatusChip
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldTertiary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ObjectBankCard(
    objectBank: List<TrackedObjectEntry>,
    objectBitmaps: Map<String, Bitmap>,
    defaultRange: TargetRange,
    onBatchAddPhotos: (List<Uri>, ObjectRole, TargetRange, String) -> Unit,
    onAddRuleObject: (String, ObjectRole, TargetRange, String) -> Unit,
    onToggleObject: (String, Boolean) -> Unit,
    onRemoveObject: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedRole by remember { mutableStateOf(ObjectRole.AIM_HEAD) }
    var selectedRange by remember(defaultRange) { mutableStateOf(defaultRange) }
    var labelInput by remember { mutableStateOf("") }
    var ruleInput by remember { mutableStateOf("") }

    val remainingSlots = (MAX_TRACKED_OBJECTS - objectBank.size).coerceAtLeast(2)
    val multiPhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(remainingSlots.coerceIn(2, MAX_TRACKED_OBJECTS))
    ) { uris ->
        if (uris.isNotEmpty()) {
            onBatchAddPhotos(uris, selectedRole, selectedRange, ruleInput)
            ruleInput = ""
        }
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.ViewModule, contentDescription = null, tint = CyanPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Multi-Object Bank", style = MaterialTheme.typography.titleLarge)
                }
                StatusChip(
                    label = "${objectBank.size} / $MAX_TRACKED_OBJECTS",
                    color = if (objectBank.isNotEmpty()) EmeraldTertiary else AmberSecondary
                )
            }

            Text(
                "Add up to 80 objects (photos or text AI targets/blocks). All enabled objects track across short, mid, long, and zoomed scope ranges at 60–120 FPS.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LinearProgressIndicator(
                progress = { (objectBank.size.toFloat() / MAX_TRACKED_OBJECTS.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp)),
                color = EmeraldTertiary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Text("Role for Next Object(s):", style = MaterialTheme.typography.labelLarge, color = AmberSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ObjectRole.entries.forEach { role ->
                    val chipColor = when (role) {
                        ObjectRole.AIM_HEAD -> EmeraldTertiary
                        ObjectRole.AIM_BODY -> CyanPrimary
                        ObjectRole.BLOCK -> CrimsonError
                    }
                    FilterChip(
                        selected = selectedRole == role,
                        onClick = { selectedRole = role },
                        label = { Text(role.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = chipColor.copy(alpha = 0.22f),
                            selectedLabelColor = chipColor
                        )
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TargetRange.entries.forEach { rng ->
                    FilterChip(
                        selected = selectedRange == rng,
                        onClick = { selectedRange = rng },
                        label = { Text(rng.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CyanPrimary.copy(alpha = 0.2f),
                            selectedLabelColor = CyanPrimary
                        )
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    label = { Text("Object Name") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("bank_object_label_input")
                )
                OutlinedTextField(
                    value = ruleInput,
                    onValueChange = { ruleInput = it },
                    label = { Text("AI Rule (aim/block)") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1.25f)
                        .testTag("bank_object_rule_input")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        multiPhotoLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = objectBank.size < MAX_TRACKED_OBJECTS,
                    modifier = Modifier
                        .weight(1.25f)
                        .testTag("batch_upload_80_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanPrimary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Batch Photos (1–80)")
                }

                OutlinedButton(
                    onClick = {
                        val name = labelInput.trim().ifBlank {
                            if (selectedRole == ObjectRole.BLOCK) "Block Rule #${objectBank.size + 1}" else "AI Target #${objectBank.size + 1}"
                        }
                        onAddRuleObject(name, selectedRole, selectedRange, ruleInput)
                        labelInput = ""
                        ruleInput = ""
                    },
                    enabled = objectBank.size < MAX_TRACKED_OBJECTS,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("add_rule_object_btn")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add AI Rule")
                }
            }

            if (objectBank.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Active: ${objectBank.count { it.enabled }} (${objectBank.count { it.role == ObjectRole.BLOCK && it.enabled }} blocked)",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanPrimary
                    )
                    TextButton(onClick = onClearAll) {
                        Text("Clear All", color = CrimsonError)
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(objectBank, key = { it.id }) { item ->
                        val bmp = objectBitmaps[item.id]
                        val roleColor = when (item.role) {
                            ObjectRole.AIM_HEAD -> EmeraldTertiary
                            ObjectRole.AIM_BODY -> CyanPrimary
                            ObjectRole.BLOCK -> CrimsonError
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF080B10))
                                        .border(1.dp, roleColor.copy(alpha = 0.7f), RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (bmp != null) {
                                        val img = remember(bmp) { bmp.asImageBitmap() }
                                        Image(
                                            bitmap = img,
                                            contentDescription = item.label,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Text(
                                            text = if (item.role == ObjectRole.BLOCK) "BLK" else "AI",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = roleColor
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.label, style = MaterialTheme.typography.titleSmall, color = roleColor)
                                    Text(
                                        "${item.range.label}${if (item.customRule.isNotBlank()) " • ${item.customRule}" else ""}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2
                                    )
                                }
                                Switch(
                                    checked = item.enabled,
                                    onCheckedChange = { onToggleObject(item.id, it) }
                                )
                                IconButton(onClick = { onRemoveObject(item.id) }) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete ${item.label}",
                                        tint = CrimsonError,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
