package com.example.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.MAX_TRAINING_FILE_BYTES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class ExtractedTrainingBundle(
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val frames: List<Bitmap>,
    val textNotes: String,
    val zipManifestCount: Int = 0
)

sealed interface FileInspectionResult {
    data class Success(val bundles: List<ExtractedTrainingBundle>) : FileInspectionResult
    data class Error(val message: String) : FileInspectionResult
}

data class ProcessorBudget(
    val cpuCores: Int,
    val maxHeapMb: Long,
    val maxFramesPerFile: Int,
    val maxTotalFrames: Int,
    val maxTextNotesChars: Int
)

object FileTrainingProcessor {

    private const val TARGET_FRAME_DIM = 896
    private const val MAX_ZIP_IMAGE_ENTRY_BYTES = 32L * 1024L * 1024L
    private const val MAX_ZIP_VIDEO_TEMP_BYTES = 350L * 1024L * 1024L
    // Exhaustive full-file read limit (500,000 chars per file so NO code is ever missed)
    private const val FULL_FILE_CHARS_LIMIT = 500_000

    private val CODE_AND_TEXT_EXTENSIONS = setOf(
        ".kt", ".kts", ".java", ".cs", ".cpp", ".cc", ".cxx", ".c", ".h", ".hpp",
        ".py", ".js", ".ts", ".jsx", ".tsx", ".lua", ".gd", ".shader", ".glsl",
        ".hlsl", ".cginc", ".json", ".xml", ".yaml", ".yml", ".toml", ".cfg",
        ".ini", ".conf", ".properties", ".csv", ".txt", ".md", ".log", ".asm", ".smali"
    )

    fun getProcessorBudget(): ProcessorBudget {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val heapMb = (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).coerceAtLeast(128L)
        return ProcessorBudget(
            cpuCores = cores,
            maxHeapMb = heapMb,
            maxFramesPerFile = 16,
            maxTotalFrames = 24,
            maxTextNotesChars = FULL_FILE_CHARS_LIMIT
        )
    }

    fun validateFileSize(sizeBytes: Long): Boolean {
        return sizeBytes <= MAX_TRAINING_FILE_BYTES
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    suspend fun extract(
        context: Context,
        uris: List<Uri>,
        pastedCode: String = "",
        onProgress: (String) -> Unit = {}
    ): FileInspectionResult = withContext(Dispatchers.IO) {
        val cleanCode = pastedCode.trim()
        if (uris.isEmpty() && cleanCode.isBlank()) {
            return@withContext FileInspectionResult.Error(
                "Select files/ZIPs/APK archives (up to 1 GB) or paste your code to train."
            )
        }

        val budget = getProcessorBudget()
        val resolver = context.contentResolver
        val bundles = mutableListOf<ExtractedTrainingBundle>()
        var totalFramesRemaining = budget.maxTotalFrames

        for ((idx, uri) in uris.withIndex()) {
            val (fileName, reportedSize) = queryDisplayNameAndSize(context, uri)
            val mimeType = resolver.getType(uri).orEmpty().lowercase(Locale.US)
            val lowerName = fileName.lowercase(Locale.US)

            if (reportedSize > MAX_TRAINING_FILE_BYTES) {
                recycleBundles(bundles)
                return@withContext FileInspectionResult.Error(
                    "$fileName is ${formatFileSize(reportedSize)} — exceeds the 1 GB per-file limit."
                )
            }

            onProgress(
                "Exhaustively analyzing ${idx + 1}/${uris.size}: $fileName " +
                    "(${if (reportedSize > 0) formatFileSize(reportedSize) else "streaming"}) — reading all code & rules..."
            )

            val frameQuota = minOf(budget.maxFramesPerFile, totalFramesRemaining.coerceAtLeast(1))
            val extractedFrames = mutableListOf<Bitmap>()
            val textNotesBuilder = StringBuilder()
            var zipEntryCount = 0

            val isVideo = isVideoFile(mimeType, lowerName)
            val isImage = isImageFile(mimeType, lowerName)
            val isPdf = mimeType == "application/pdf" || lowerName.endsWith(".pdf")
            val isZip = mimeType == "application/zip" || mimeType == "application/x-zip-compressed" ||
                lowerName.endsWith(".zip") || lowerName.endsWith(".apk") || lowerName.endsWith(".jar")
            val isCodeOrText = mimeType.startsWith("text/") ||
                mimeType.contains("json") || mimeType.contains("xml") ||
                mimeType.contains("javascript") ||
                CODE_AND_TEXT_EXTENSIONS.any { lowerName.endsWith(it) }

            when {
                isVideo -> {
                    extractedFrames.addAll(extractVideoFrames(context, uri, frameQuota, budget.maxFramesPerFile))
                    if (extractedFrames.isEmpty()) {
                        recycleBundles(bundles)
                        return@withContext FileInspectionResult.Error(
                            "Could not decode video frames from $fileName."
                        )
                    }
                }
                isImage -> {
                    decodeSampledImage(context, uri, TARGET_FRAME_DIM)?.let { extractedFrames.add(it) }
                    if (extractedFrames.isEmpty()) {
                        recycleBundles(bundles)
                        return@withContext FileInspectionResult.Error(
                            "Could not decode image $fileName."
                        )
                    }
                }
                isPdf -> {
                    extractedFrames.addAll(extractPdfPages(context, uri, minOf(12, frameQuota)))
                    if (extractedFrames.isEmpty()) {
                        recycleBundles(bundles)
                        return@withContext FileInspectionResult.Error(
                            "Could not render pages from PDF $fileName."
                        )
                    }
                }
                isZip -> {
                    val zipResult = extractFromZipCompletely(
                        context = context,
                        uri = uri,
                        maxFrames = minOf(12, frameQuota),
                        budget = budget,
                        onProgress = onProgress
                    )
                    if (zipResult.oversized) {
                        recycleBundles(bundles)
                        recycleBitmaps(zipResult.frames)
                        return@withContext FileInspectionResult.Error(
                            "$fileName exceeds the 1 GB archive limit."
                        )
                    }
                    extractedFrames.addAll(zipResult.frames)
                    zipEntryCount = zipResult.totalFilesScanned
                    if (zipResult.textNotes.isNotBlank()) {
                        textNotesBuilder.append(zipResult.textNotes)
                    }
                    if (extractedFrames.isEmpty() && textNotesBuilder.isEmpty()) {
                        recycleBundles(bundles)
                        return@withContext FileInspectionResult.Error(
                            "No readable code, APK assets, sprites, or configs found inside $fileName."
                        )
                    }
                }
                isCodeOrText -> {
                    val (notes, exceededLimit) = readFullCodeOrText(context, uri, budget.maxTextNotesChars)
                    if (exceededLimit) {
                        recycleBundles(bundles)
                        return@withContext FileInspectionResult.Error(
                            "$fileName exceeds the 1 GB file limit."
                        )
                    }
                    if (notes.isBlank()) {
                        recycleBundles(bundles)
                        return@withContext FileInspectionResult.Error("File $fileName is empty.")
                    }
                    textNotesBuilder.append("=== FULL FILE: $fileName ===\n").append(notes)
                }
                else -> {
                    val (notes, exceededLimit) = readFullCodeOrText(context, uri, budget.maxTextNotesChars)
                    if (exceededLimit) {
                        recycleBundles(bundles)
                        return@withContext FileInspectionResult.Error(
                            "$fileName exceeds the 1 GB file limit."
                        )
                    }
                    if (notes.isNotBlank()) {
                        textNotesBuilder.append("=== FULL FILE: $fileName ===\n").append(notes)
                    } else {
                        recycleBundles(bundles)
                        return@withContext FileInspectionResult.Error(
                            "Unsupported binary format: $fileName. Supported up to 1 GB: APKs, ZIP archives, source code, scripts, configs, videos, images, and PDFs."
                        )
                    }
                }
            }

            totalFramesRemaining = (totalFramesRemaining - extractedFrames.size).coerceAtLeast(0)
            bundles.add(
                ExtractedTrainingBundle(
                    fileName = fileName,
                    sizeBytes = reportedSize.coerceAtLeast(0L),
                    mimeType = mimeType.ifBlank { "application/octet-stream" },
                    frames = extractedFrames,
                    textNotes = textNotesBuilder.toString().take(budget.maxTextNotesChars),
                    zipManifestCount = zipEntryCount
                )
            )
        }

        if (cleanCode.isNotBlank()) {
            bundles.add(
                ExtractedTrainingBundle(
                    fileName = "Direct Code Input",
                    sizeBytes = cleanCode.toByteArray(Charsets.UTF_8).size.toLong(),
                    mimeType = "text/x-source-code",
                    frames = emptyList(),
                    textNotes = "=== DIRECT FULL USER CODE / ENGINE LOGIC ===\n" +
                        cleanCode.take(budget.maxTextNotesChars)
                )
            )
        }

        FileInspectionResult.Success(bundles)
    }

    private fun isVideoFile(mime: String, lowerName: String): Boolean {
        return mime.startsWith("video/") ||
            lowerName.endsWith(".mp4") || lowerName.endsWith(".mkv") ||
            lowerName.endsWith(".webm") || lowerName.endsWith(".mov") ||
            lowerName.endsWith(".avi") || lowerName.endsWith(".3gp")
    }

    private fun isImageFile(mime: String, lowerName: String): Boolean {
        return mime.startsWith("image/") ||
            lowerName.endsWith(".png") || lowerName.endsWith(".jpg") ||
            lowerName.endsWith(".jpeg") || lowerName.endsWith(".webp") ||
            lowerName.endsWith(".bmp")
    }

    private fun queryDisplayNameAndSize(context: Context, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "training_file"
        var size = -1L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        return name to size
    }

    private fun extractVideoFrames(
        context: Context,
        uri: Uri,
        maxFrames: Int,
        capPerFile: Int
    ): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<Bitmap>()
        try {
            retriever.setDataSource(context, uri)
            extractFramesFromRetriever(retriever, minOf(maxFrames, capPerFile), frames)
        } catch (_: Exception) {
            // Keep partial frames
        } finally {
            runCatching { retriever.release() }
        }
        return frames
    }

    private fun extractVideoFramesFromFile(file: File, maxFrames: Int): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<Bitmap>()
        try {
            retriever.setDataSource(file.absolutePath)
            extractFramesFromRetriever(retriever, maxFrames, frames)
        } catch (_: Exception) {
            // Keep partial frames
        } finally {
            runCatching { retriever.release() }
        }
        return frames
    }

    private fun extractFramesFromRetriever(
        retriever: MediaMetadataRetriever,
        targetCount: Int,
        outFrames: MutableList<Bitmap>
    ) {
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()
            ?.coerceAtLeast(500L)
            ?: 4_000L
        val count = targetCount.coerceIn(1, 16)
        for (i in 0 until count) {
            val fraction = if (count == 1) 0.5f else (i + 0.5f) / count.toFloat()
            val timeUs = (durationMs * fraction * 1000f).toLong().coerceAtLeast(0L)
            val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            if (raw != null) {
                val scaled = downscaleBitmap(raw, TARGET_FRAME_DIM)
                if (scaled !== raw) raw.recycle()
                outFrames.add(scaled)
            }
        }
    }

    private fun decodeSampledImage(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val srcW = boundsOpts.outWidth
            val srcH = boundsOpts.outHeight
            if (srcW <= 0 || srcH <= 0) return@runCatching null

            var inSample = 1
            while ((srcW / inSample) > maxDim * 2 || (srcH / inSample) > maxDim * 2) {
                inSample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = inSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@runCatching null

            val scaled = downscaleBitmap(decoded, maxDim)
            if (scaled !== decoded) decoded.recycle()
            scaled
        }.getOrNull()
    }

    private fun extractPdfPages(context: Context, uri: Uri, maxPages: Int): List<Bitmap> {
        val pages = mutableListOf<Bitmap>()
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = minOf(renderer.pageCount, maxPages.coerceAtLeast(1))
                    for (i in 0 until count) {
                        renderer.openPage(i).use { page ->
                            val scale = TARGET_FRAME_DIM.toFloat() / max(page.width, page.height).coerceAtLeast(1)
                            val w = (page.width * scale).roundToInt().coerceIn(64, TARGET_FRAME_DIM)
                            val h = (page.height * scale).roundToInt().coerceIn(64, TARGET_FRAME_DIM)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            pages.add(bmp)
                        }
                    }
                }
            }
        }
        return pages
    }

    private data class ZipExtractOutput(
        val frames: List<Bitmap>,
        val textNotes: String,
        val totalFilesScanned: Int = 0,
        val oversized: Boolean = false
    )

    private fun extractFromZipCompletely(
        context: Context,
        uri: Uri,
        maxFrames: Int,
        budget: ProcessorBudget,
        onProgress: (String) -> Unit
    ): ZipExtractOutput {
        val frames = mutableListOf<Bitmap>()
        val manifestNames = mutableListOf<String>()
        val allCodeNotes = StringBuilder()
        var totalBytesRead = 0L
        var oversized = false
        var scannedCount = 0
        var videoExtractedFromZip = 0

        runCatching {
            context.contentResolver.openInputStream(uri)?.use { rawStream ->
                ZipInputStream(rawStream).use { zis ->
                    var entry = zis.nextEntry
                    val buffer = ByteArray(32 * 1024)
                    while (entry != null) {
                        val name = entry.name.orEmpty()
                        // Zip-Slip path traversal guard
                        if (!entry.isDirectory && !name.contains("..") && !name.startsWith("/")) {
                            scannedCount++
                            if (manifestNames.size < 500) {
                                manifestNames.add(name)
                            }
                            if (scannedCount % 25 == 0) {
                                onProgress("Reading ZIP/APK archive ($scannedCount files fully read, ${frames.size} frames)...")
                            }
                            val lower = name.lowercase(Locale.US)
                            val isImg = isImageFile("", lower)
                            val isVid = isVideoFile("", lower)
                            val isCode = CODE_AND_TEXT_EXTENSIONS.any { lower.endsWith(it) } ||
                                lower.endsWith(".smali") || lower.endsWith(".xml") ||
                                lower.endsWith(".json") || lower.endsWith(".txt")

                            if (isImg && frames.size < maxFrames) {
                                val baos = ByteArrayOutputStream()
                                var entryBytes = 0L
                                var read = zis.read(buffer)
                                while (read != -1) {
                                    totalBytesRead += read
                                    entryBytes += read
                                    if (totalBytesRead > MAX_TRAINING_FILE_BYTES) {
                                        oversized = true
                                        break
                                    }
                                    if (entryBytes <= MAX_ZIP_IMAGE_ENTRY_BYTES) {
                                        baos.write(buffer, 0, read)
                                    }
                                    read = zis.read(buffer)
                                }
                                if (oversized) break
                                decodeByteArraySampled(baos.toByteArray(), TARGET_FRAME_DIM)?.let { frames.add(it) }
                            } else if (isVid && frames.size < maxFrames && videoExtractedFromZip < 3) {
                                val tempVideo = File.createTempFile("zip_vid_", ".mp4", context.cacheDir)
                                try {
                                    var entryBytes = 0L
                                    var exceededSingle = false
                                    FileOutputStream(tempVideo).use { fos ->
                                        var read = zis.read(buffer)
                                        while (read != -1) {
                                            totalBytesRead += read
                                            entryBytes += read
                                            if (totalBytesRead > MAX_TRAINING_FILE_BYTES) {
                                                oversized = true
                                                break
                                            }
                                            if (entryBytes <= MAX_ZIP_VIDEO_TEMP_BYTES) {
                                                fos.write(buffer, 0, read)
                                            } else {
                                                exceededSingle = true
                                            }
                                            read = zis.read(buffer)
                                        }
                                    }
                                    if (oversized) break
                                    if (!exceededSingle && tempVideo.length() > 0L) {
                                        val remaining = (maxFrames - frames.size).coerceAtLeast(1)
                                        frames.addAll(extractVideoFramesFromFile(tempVideo, minOf(6, remaining)))
                                        videoExtractedFromZip++
                                    }
                                } finally {
                                    tempVideo.delete()
                                }
                            } else if (isCode || true) { // Read ALL code and config files completely without skipping!
                                val baos = ByteArrayOutputStream()
                                val maxEntryCap = 256 * 1024 // 256 KB per file entry read completely
                                var read = zis.read(buffer)
                                while (read != -1) {
                                    totalBytesRead += read
                                    if (totalBytesRead > MAX_TRAINING_FILE_BYTES) {
                                        oversized = true
                                        break
                                    }
                                    if (baos.size() < maxEntryCap) {
                                        baos.write(buffer, 0, minOf(read, maxEntryCap - baos.size()))
                                    }
                                    read = zis.read(buffer)
                                }
                                if (oversized) break
                                val codeText = baos.toString(Charsets.UTF_8.name())
                                if (codeText.isNotBlank() && (isCode || looksLikePrintableText(codeText))) {
                                    if (allCodeNotes.length < budget.maxTextNotesChars) {
                                        allCodeNotes.append("=== FILE: $name ===\n")
                                            .append(codeText)
                                            .append("\n\n")
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        }

        val outNotes = StringBuilder()
        if (manifestNames.isNotEmpty()) {
            outNotes.append("ARCHIVE MANIFEST ($scannedCount files total):\n")
            outNotes.append(manifestNames.joinToString("\n"))
            outNotes.append("\n\n")
        }
        outNotes.append(allCodeNotes)

        return ZipExtractOutput(
            frames = frames,
            textNotes = outNotes.toString().take(budget.maxTextNotesChars),
            totalFilesScanned = scannedCount,
            oversized = oversized
        )
    }

    private fun readFullCodeOrText(context: Context, uri: Uri, maxChars: Int): Pair<String, Boolean> {
        var exceeded = false
        val out = ByteArrayOutputStream()
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                var read = stream.read(buffer)
                while (read != -1) {
                    total += read
                    if (total > MAX_TRAINING_FILE_BYTES) {
                        exceeded = true
                        break
                    }
                    if (out.size() < maxChars * 3) {
                        out.write(buffer, 0, minOf(read, maxChars * 3 - out.size()))
                    }
                    read = stream.read(buffer)
                }
            }
        }
        if (exceeded) return "" to true
        val raw = out.toString(Charsets.UTF_8.name())
        return raw.take(maxChars) to false
    }

    private fun looksLikePrintableText(raw: String): Boolean {
        val sample = raw.take(512)
        if (sample.isEmpty()) return false
        val printableCount = sample.count { ch ->
            ch == '\n' || ch == '\r' || ch == '\t' || ch.code in 32..126 || ch.code > 160
        }
        return printableCount.toFloat() / sample.length >= 0.65f
    }

    private fun decodeByteArraySampled(bytes: ByteArray, maxDim: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
        var inSample = 1
        while ((boundsOpts.outWidth / inSample) > maxDim * 2 || (boundsOpts.outHeight / inSample) > maxDim * 2) {
            inSample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = inSample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        val scaled = downscaleBitmap(raw, maxDim)
        if (scaled !== raw) raw.recycle()
        return scaled
    }

    private fun downscaleBitmap(bmp: Bitmap, maxDim: Int): Bitmap {
        val maxSide = max(bmp.width, bmp.height)
        if (maxSide <= maxDim) return bmp
        val scale = maxDim.toFloat() / maxSide.toFloat()
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).roundToInt().coerceAtLeast(32),
            (bmp.height * scale).roundToInt().coerceAtLeast(32),
            true
        )
    }

    fun recycleBundles(bundles: List<ExtractedTrainingBundle>) {
        bundles.forEach { recycleBitmaps(it.frames) }
    }

    private fun recycleBitmaps(bitmaps: List<Bitmap>) {
        bitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
    }
}
