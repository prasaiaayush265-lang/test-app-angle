package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.AngleDragRepository
import com.example.data.MAX_TRAINING_FILE_BYTES
import com.example.data.ObjectRole
import com.example.data.TrainedFileRecord
import com.example.domain.AiTrackingEngine
import com.example.domain.FileInspectionResult
import com.example.domain.FileTrainingProcessor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FileTrainingRobolectricTest {

    @Test
    fun fileSizeLimit_acceptsUpTo1GbAndRejectsAbove() {
        assertTrue(FileTrainingProcessor.validateFileSize(MAX_TRAINING_FILE_BYTES))
        assertTrue(FileTrainingProcessor.validateFileSize(512L * 1024L * 1024L))
        assertFalse(FileTrainingProcessor.validateFileSize(MAX_TRAINING_FILE_BYTES + 1L))
        assertEquals("1.00 GB", FileTrainingProcessor.formatFileSize(MAX_TRAINING_FILE_BYTES))
    }

    @Test
    fun extract_decodesZipWithSpriteCodeAndDirectCodeInput(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val zipFile = File(context.cacheDir, "engine_pack.zip")

        val sprite = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.CYAN)
        }
        val pngBytes = ByteArrayOutputStream().apply {
            sprite.compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        sprite.recycle()

        ZipOutputStream(zipFile.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("jumping_character.png"))
            zos.write(pngBytes)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("scripts/HeadHitboxController.cs"))
            zos.write("float headOffsetY = 0.17f; void OnShootFire() { LockHead(); }".toByteArray())
            zos.closeEntry()
        }

        val result = FileTrainingProcessor.extract(
            context = context,
            uris = listOf(Uri.fromFile(zipFile)),
            pastedCode = "if (isJumping) headLandingOffset = -0.15f;"
        )
        assertTrue(result is FileInspectionResult.Success)
        val bundles = (result as FileInspectionResult.Success).bundles
        assertEquals(2, bundles.size)
        assertEquals(1, bundles[0].frames.size)
        assertTrue(bundles[0].textNotes.contains("HeadHitboxController.cs"))
        assertTrue(bundles[1].textNotes.contains("headLandingOffset"))
        FileTrainingProcessor.recycleBundles(bundles)
        zipFile.delete()
    }

    @Test
    fun parseFileTrainingResult_extractsSitLandShootEngineAndBlockDetections() {
        val json = """
            {
              "charactersSummary": "Found moving characters jumping, landing, and shooting",
              "headSitAndLandAnalysis": "Head sits at +16% above chest and dips 4% on jump landing",
              "shootAndTriggerAnalysis": "Shoot triggers from bottom-right fire button and snaps center reticle",
              "engineProcessingModel": "Engine applies world bone head offset relative to capsule root",
              "learnedTrackPrompt": "Track heads across jump and land",
              "learnedBlockPrompt": "Block chest, legs, and side HUD",
              "skinInvariantCues": "Head bone silhouette",
              "recommendedSwipeMode": "DIRECT_HEAD",
              "headAboveBodyOffsetRatio": 0.16,
              "detections": [
                {
                  "frameIndex": 0,
                  "headXNorm": 520.0,
                  "headYNorm": 340.0,
                  "bodyXNorm": 518.0,
                  "bodyYNorm": 480.0,
                  "blockXNorm": 518.0,
                  "blockYNorm": 640.0,
                  "boxSizeNorm": 90.0,
                  "activityLabel": "jumping",
                  "confidence": 0.94
                }
              ]
            }
        """.trimIndent()

        val parsed = AiTrackingEngine.parseFileTrainingResult(json, frameCount = 2)
        assertEquals(1, parsed.detections.size)
        val det = parsed.detections.first()
        assertEquals("jumping", det.activityLabel)
        assertNotNull(det.blockXNorm)
        assertEquals(0.64f, det.blockYNorm!!, 0.001f)
        assertTrue(parsed.headSitAndLandAnalysis.contains("jump landing"))
        assertTrue(parsed.shootAndTriggerAnalysis.contains("reticle"))
        assertTrue(parsed.engineProcessingModel.contains("capsule root"))
    }

    @Test
    fun repository_recordsTrainedFileWithAppliedPackageAndSavesCrops(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = AngleDragRepository(context)
        repo.clearAllObjects()
        repo.clearTrainedFiles()

        val headBmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val bodyBmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }

        val added = repo.addTrainedCropsToBank(
            listOf(
                Triple("Head (jumping)", ObjectRole.AIM_HEAD, headBmp),
                Triple("Body (jumping)", ObjectRole.AIM_BODY, bodyBmp)
            )
        )
        headBmp.recycle()
        bodyBmp.recycle()

        assertEquals(2, added)

        val record = TrainedFileRecord(
            id = "file1",
            fileName = "game_assets_900mb.zip",
            sizeBytes = 900L * 1024L * 1024L,
            mimeType = "application/zip",
            headsFound = 1,
            bodiesFound = 1,
            blocksFound = 1,
            charactersSummary = "Jumping character heads and engine offsets",
            headSitAndLandSummary = "Head sits 16% above chest",
            shootTriggerSummary = "Fires on tap",
            engineBehaviorSummary = "Bone head transform",
            appliedPackage = "com.dts.freefireth",
            trainedAtMs = 1234567L
        )
        repo.recordTrainedFile(record)
        val afterAdd = withTimeout(3_000L) {
            repo.config.first { it.trainedFiles.any { f -> f.id == "file1" } }
        }
        assertEquals(1, afterAdd.trainedFiles.size)
        assertEquals("com.dts.freefireth", afterAdd.trainedFiles.first().appliedPackage)

        repo.removeTrainedFile("file1")
        val afterRemove = withTimeout(3_000L) {
            repo.config.first { it.trainedFiles.isEmpty() }
        }
        assertTrue(afterRemove.trainedFiles.isEmpty())
    }
}
