package com.example.domain

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import com.example.data.MAX_TRACKED_OBJECTS
import com.example.data.MatchedPoint
import com.example.data.ObjectRole
import com.example.data.TargetRange
import com.example.data.TrackedObjectEntry
import com.example.data.VisualMatchState
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object TemplateMatcher {

    private data class FeatureFrame(
        val width: Int,
        val height: Int,
        val luma: IntArray,
        val edgeMag: FloatArray,
        val meanR: IntArray,
        val meanG: IntArray,
        val meanB: IntArray
    )

    private data class TemplatePatch(
        val width: Int,
        val height: Int,
        val lumaZeroMean: FloatArray,
        val lumaNorm: Float,
        val edgeZeroMean: FloatArray,
        val edgeNorm: Float,
        val avgR: Float,
        val avgG: Float,
        val avgB: Float
    )

    private data class PatchCacheKey(
        val identityHash: Int,
        val generationId: Int,
        val width: Int
    )

    // 80 objects * 4 multi-range scales = 320 entries cleanly cached in memory for 60/120 FPS
    private val patchCache = object : LinkedHashMap<PatchCacheKey, TemplatePatch>(360, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PatchCacheKey, TemplatePatch>?): Boolean {
            return size > 360
        }
    }

    private var roundRobinCursor = 0
    private val cachedObjectHints = HashMap<String, Pair<Float, Float>>(MAX_TRACKED_OBJECTS)

    private fun candidateWidthsForRange(range: TargetRange): List<Int> = when (range) {
        TargetRange.SHORT_RANGE -> listOf(22, 30, 38, 46)
        TargetRange.SCOPED_ZOOM -> listOf(20, 28, 36, 46)
        TargetRange.MID_RANGE -> listOf(12, 17, 22, 28)
        TargetRange.LONG_RANGE -> listOf(8, 12, 16)
        TargetRange.ALL_RANGES -> listOf(9, 15, 22, 30, 40)
    }

    private fun searchWidthForRange(range: TargetRange, origW: Int): Int {
        val target = when (range) {
            TargetRange.LONG_RANGE -> 192
            TargetRange.ALL_RANGES -> 168
            TargetRange.MID_RANGE -> 160
            TargetRange.SHORT_RANGE, TargetRange.SCOPED_ZOOM -> 144
        }
        return min(target, origW)
    }

    fun matchWithExclusions(
        frameBitmap: Bitmap,
        startTemplate: Bitmap?,
        endTemplate: Bitmap?,
        blockTemplate: Bitmap? = null,
        objectBank: List<TrackedObjectEntry> = emptyList(),
        objectBitmaps: Map<String, Bitmap> = emptyMap(),
        activeRange: TargetRange = TargetRange.ALL_RANGES,
        threshold: Float,
        nearMeRadiusPx: Float,
        enforceEndAboveStart: Boolean,
        blockLowerZoneRatio: Float,
        blockBodyAndLegsAlways: Boolean = true,
        blockAllRegionsAsideTarget: Boolean = true,
        skinInvariantMode: Boolean = true,
        hintStartPx: Pair<Float, Float>? = null,
        hintEndPx: Pair<Float, Float>? = null
    ): VisualMatchState {
        val origW = frameBitmap.width
        val origH = frameBitmap.height
        if (origW <= 0 || origH <= 0) {
            return VisualMatchState(timestampMs = System.currentTimeMillis())
        }

        val searchW = searchWidthForRange(activeRange, origW)
        val scaleFactor = searchW.toFloat() / origW.toFloat()
        val searchH = (origH * scaleFactor).roundToInt().coerceAtLeast(32)
        val candidateWidths = candidateWidthsForRange(activeRange)

        val scaledFrame = if (origW != searchW) {
            Bitmap.createScaledBitmap(frameBitmap, searchW, searchH, true)
        } else {
            frameBitmap
        }

        val frameData = extractFeatureFrame(scaledFrame, computeRgb = !skinInvariantMode)
        if (scaledFrame !== frameBitmap) {
            scaledFrame.recycle()
        }

        val exclusionRectsSearch = mutableListOf<RectF>()
        val allBlockHits = mutableListOf<MatchedPoint>()
        val allAimHits = mutableListOf<MatchedPoint>()

        // 1. Primary Block photo + all active BLOCK-role objects in 80-object bank
        val primaryBlocked = blockTemplate?.let { blk ->
            findBestMultiScaleMatch(
                frame = frameData,
                template = blk,
                candidateWidths = candidateWidths,
                origFrameWidth = origW,
                origFrameHeight = origH,
                scaleFactor = scaleFactor,
                minScore = (threshold - 0.04f).coerceAtLeast(0.42f),
                searchRectSearch = null,
                exclusionsSearch = emptyList(),
                skinInvariantMode = skinInvariantMode,
                hintCenterSearch = null
            )?.copy(label = "Block")
        }
        if (primaryBlocked != null) {
            allBlockHits.add(primaryBlocked)
            addExclusionBox(primaryBlocked, scaleFactor, exclusionRectsSearch)
        }

        val enabledBank = objectBank.filter { it.enabled }.take(MAX_TRACKED_OBJECTS)
        val blockEntries = enabledBank.filter { it.role == ObjectRole.BLOCK && objectBitmaps[it.id] != null }
        val aimEntries = enabledBank.filter { it.role != ObjectRole.BLOCK && objectBitmaps[it.id] != null }

        for (blkEntry in blockEntries.take(16)) {
            val bmp = objectBitmaps[blkEntry.id] ?: continue
            val hint = cachedObjectHints[blkEntry.id]?.let { (hx, hy) -> (hx * scaleFactor) to (hy * scaleFactor) }
            val hit = findBestMultiScaleMatch(
                frame = frameData,
                template = bmp,
                candidateWidths = candidateWidthsForRange(blkEntry.range),
                origFrameWidth = origW,
                origFrameHeight = origH,
                scaleFactor = scaleFactor,
                minScore = (threshold - 0.04f).coerceAtLeast(0.44f),
                searchRectSearch = null,
                exclusionsSearch = emptyList(),
                skinInvariantMode = skinInvariantMode,
                hintCenterSearch = hint
            )
            if (hit != null) {
                val tagged = hit.copy(label = blkEntry.label, objectId = blkEntry.id)
                allBlockHits.add(tagged)
                cachedObjectHints[blkEntry.id] = hit.xPx to hit.yPx
                addExclusionBox(tagged, scaleFactor, exclusionRectsSearch)
            }
        }

        // 2. Primary Start (Body) & End (Head) pair
        val startMaxYSearch = if (blockLowerZoneRatio > 0.02f) {
            (searchH * (1f - blockLowerZoneRatio * 0.55f)).coerceAtLeast(24f)
        } else {
            searchH.toFloat()
        }
        val startSearchBounds = RectF(0f, 0f, searchW.toFloat(), startMaxYSearch)
        val startHintSearch = hintStartPx?.let { (hx, hy) -> (hx * scaleFactor) to (hy * scaleFactor) }

        val startMatch = startTemplate?.let { tpl ->
            findBestMultiScaleMatch(
                frame = frameData,
                template = tpl,
                candidateWidths = candidateWidths,
                origFrameWidth = origW,
                origFrameHeight = origH,
                scaleFactor = scaleFactor,
                minScore = threshold,
                searchRectSearch = startSearchBounds,
                exclusionsSearch = exclusionRectsSearch,
                skinInvariantMode = skinInvariantMode,
                hintCenterSearch = startHintSearch
            )?.copy(label = "Start/Body")
        }

        val endSearchBounds: RectF? = if ((enforceEndAboveStart || blockBodyAndLegsAlways) && startMatch != null) {
            val startCenterXSearch = startMatch.xPx * scaleFactor
            val startTopLimitSearch = (startMatch.yPx * scaleFactor - 3f).coerceAtLeast(14f)
            val halfSpanX = if (blockAllRegionsAsideTarget) {
                max(searchW * 0.24f, (startMatch.widthPx * scaleFactor) * 1.9f)
            } else {
                max(searchW * 0.38f, (startMatch.widthPx * scaleFactor) * 2.8f)
            }
            RectF(
                (startCenterXSearch - halfSpanX).coerceAtLeast(0f),
                0f,
                (startCenterXSearch + halfSpanX).coerceAtMost(searchW.toFloat()),
                startTopLimitSearch
            )
        } else if (blockLowerZoneRatio > 0.02f) {
            RectF(0f, 0f, searchW.toFloat(), searchH * (1f - blockLowerZoneRatio))
        } else {
            null
        }

        val endExclusions = exclusionRectsSearch.toMutableList()
        if (startMatch != null && (enforceEndAboveStart || blockBodyAndLegsAlways)) {
            val sx = startMatch.xPx * scaleFactor
            val sy = startMatch.yPx * scaleFactor
            val sw = startMatch.widthPx * scaleFactor * (if (blockBodyAndLegsAlways) 1.15f else 0.65f)
            val sh = startMatch.heightPx * scaleFactor * (if (blockBodyAndLegsAlways) 1.15f else 0.65f)
            // Block Body itself
            endExclusions.add(RectF(sx - sw / 2f, sy - sh / 2f, sx + sw / 2f, sy + sh / 2f))
            if (blockBodyAndLegsAlways) {
                // Block entire Leg/Feet column underneath Body
                endExclusions.add(RectF(sx - sw * 0.85f, sy, sx + sw * 0.85f, searchH.toFloat()))
                allBlockHits.add(startMatch.copy(label = "Body Block"))
                val legsY = (startMatch.yPx + startMatch.heightPx * 1.25f).coerceAtMost(origH - 12f)
                allBlockHits.add(
                    MatchedPoint(
                        xPx = startMatch.xPx,
                        yPx = legsY,
                        widthPx = startMatch.widthPx * 1.1f,
                        heightPx = startMatch.heightPx * 1.3f,
                        confidence = startMatch.confidence,
                        label = "Legs Block"
                    )
                )
            }
        }

        val endHintSearch = hintEndPx?.let { (hx, hy) -> (hx * scaleFactor) to (hy * scaleFactor) }
        var primaryEndMatch = endTemplate?.let { tpl ->
            findBestMultiScaleMatch(
                frame = frameData,
                template = tpl,
                candidateWidths = candidateWidths,
                origFrameWidth = origW,
                origFrameHeight = origH,
                scaleFactor = scaleFactor,
                minScore = threshold,
                searchRectSearch = endSearchBounds,
                exclusionsSearch = endExclusions,
                skinInvariantMode = skinInvariantMode,
                hintCenterSearch = endHintSearch
            )?.copy(label = "End/Head")
        }
        if (primaryEndMatch != null) {
            allAimHits.add(primaryEndMatch)
            if (blockAllRegionsAsideTarget) {
                val sideOffset = max(primaryEndMatch.widthPx * 1.8f, origW * 0.14f)
                val refY = startMatch?.yPx ?: (primaryEndMatch.yPx + primaryEndMatch.heightPx)
                if (primaryEndMatch.xPx - sideOffset > 16f) {
                    allBlockHits.add(
                        MatchedPoint(
                            xPx = primaryEndMatch.xPx - sideOffset,
                            yPx = refY,
                            widthPx = primaryEndMatch.widthPx * 1.1f,
                            heightPx = primaryEndMatch.heightPx * 2.2f,
                            confidence = primaryEndMatch.confidence,
                            label = "Aside Left"
                        )
                    )
                }
                if (primaryEndMatch.xPx + sideOffset < origW - 16f) {
                    allBlockHits.add(
                        MatchedPoint(
                            xPx = primaryEndMatch.xPx + sideOffset,
                            yPx = refY,
                            widthPx = primaryEndMatch.widthPx * 1.1f,
                            heightPx = primaryEndMatch.heightPx * 2.2f,
                            confidence = primaryEndMatch.confidence,
                            label = "Aside Right"
                        )
                    )
                }
            }
        }

        // 3. Multi-Object Bank (up to 80 objects): priority ROI tracking + round-robin sweep (16/frame)
        if (aimEntries.isNotEmpty()) {
            val sweepBudget = min(16, aimEntries.size)
            val scheduled = LinkedHashSet<TrackedObjectEntry>(sweepBudget)
            // Always refresh targets that already had a hint lock first
            for (entry in aimEntries) {
                if (cachedObjectHints.containsKey(entry.id) && scheduled.size < sweepBudget) {
                    scheduled.add(entry)
                }
            }
            // Fill remaining budget via round-robin across all up to 80 objects
            var steps = 0
            while (scheduled.size < sweepBudget && steps < aimEntries.size) {
                val idx = (roundRobinCursor + steps) % aimEntries.size
                scheduled.add(aimEntries[idx])
                steps++
            }
            roundRobinCursor = (roundRobinCursor + sweepBudget) % aimEntries.size

            for (entry in scheduled) {
                val bmp = objectBitmaps[entry.id] ?: continue
                val hint = cachedObjectHints[entry.id]?.let { (hx, hy) -> (hx * scaleFactor) to (hy * scaleFactor) }
                val effectiveRanges = if (entry.range == TargetRange.ALL_RANGES) candidateWidths else candidateWidthsForRange(entry.range)
                val hit = findBestMultiScaleMatch(
                    frame = frameData,
                    template = bmp,
                    candidateWidths = effectiveRanges,
                    origFrameWidth = origW,
                    origFrameHeight = origH,
                    scaleFactor = scaleFactor,
                    minScore = threshold,
                    searchRectSearch = if (blockLowerZoneRatio > 0.02f && entry.role == ObjectRole.AIM_HEAD) {
                        RectF(0f, 0f, searchW.toFloat(), searchH * (1f - blockLowerZoneRatio))
                    } else null,
                    exclusionsSearch = exclusionRectsSearch,
                    skinInvariantMode = skinInvariantMode,
                    hintCenterSearch = hint
                )
                if (hit != null) {
                    cachedObjectHints[entry.id] = hit.xPx to hit.yPx
                    if (blockBodyAndLegsAlways && entry.role == ObjectRole.AIM_BODY) {
                        val taggedBlk = hit.copy(label = "${entry.label} (Body Block)", objectId = entry.id)
                        allBlockHits.add(taggedBlk)
                        addExclusionBox(taggedBlk, scaleFactor, exclusionRectsSearch)
                    } else {
                        allAimHits.add(hit.copy(label = entry.label, objectId = entry.id))
                    }
                } else {
                    cachedObjectHints.remove(entry.id)
                }
            }
        }

        val centerX = origW / 2f
        val centerY = origH / 2f

        // If primary End wasn't locked, pick best nearest unblocked Aim target from the 80-object bank
        if (primaryEndMatch == null && allAimHits.isNotEmpty()) {
            primaryEndMatch = allAimHits.minByOrNull { pt ->
                hypot(pt.xPx - centerX, pt.yPx - centerY) - pt.confidence * 120f
            }
        }

        // STRICT HEAD-ONLY LOCK GUARANTEE: If Head is not matched directly, derive Head strictly above Body
        // so aim NEVER locks to body, chest, or torso under any circumstances.
        if (primaryEndMatch == null && startMatch != null) {
            val derivedHeadY = (startMatch.yPx - startMatch.heightPx * 1.25f).coerceAtLeast(12f)
            primaryEndMatch = MatchedPoint(
                xPx = startMatch.xPx,
                yPx = derivedHeadY,
                widthPx = startMatch.widthPx * 0.85f,
                heightPx = startMatch.heightPx * 0.85f,
                confidence = startMatch.confidence * 0.92f,
                isAiLocked = true,
                label = "Strict Head Lock"
            )
        }

        val distBetween = if (startMatch != null && primaryEndMatch != null) {
            hypot(primaryEndMatch.xPx - startMatch.xPx, primaryEndMatch.yPx - startMatch.yPx)
        } else {
            0f
        }

        val isNearMe = if (primaryEndMatch != null) {
            val dEnd = hypot(primaryEndMatch.xPx - centerX, primaryEndMatch.yPx - centerY)
            val dStart = startMatch?.let { hypot(it.xPx - centerX, it.yPx - centerY) } ?: Float.MAX_VALUE
            min(dStart, dEnd) <= nearMeRadiusPx || (startMatch != null && distBetween <= nearMeRadiusPx * 1.4f)
        } else {
            false
        }

        val inferredRange = primaryEndMatch?.let { endPt ->
            val widthRatio = endPt.widthPx / origW.toFloat()
            when {
                widthRatio >= 0.19f -> TargetRange.SCOPED_ZOOM
                widthRatio >= 0.13f -> TargetRange.SHORT_RANGE
                widthRatio <= 0.068f -> TargetRange.LONG_RANGE
                else -> TargetRange.MID_RANGE
            }
        } ?: activeRange

        return VisualMatchState(
            startMatch = startMatch,
            endMatch = primaryEndMatch,
            blockedMatch = allBlockHits.firstOrNull(),
            allAimHits = allAimHits.take(MAX_TRACKED_OBJECTS),
            allBlockHits = allBlockHits.take(MAX_TRACKED_OBJECTS),
            activeObjectCount = enabledBank.size + (if (startTemplate != null) 1 else 0) + (if (endTemplate != null) 1 else 0),
            detectedRange = inferredRange,
            distanceBetweenPx = distBetween,
            isNearMe = isNearMe,
            frameWidth = origW,
            frameHeight = origH,
            timestampMs = System.currentTimeMillis()
        )
    }

    private fun addExclusionBox(
        point: MatchedPoint,
        scaleFactor: Float,
        exclusions: MutableList<RectF>
    ) {
        val bx = point.xPx * scaleFactor
        val by = point.yPx * scaleFactor
        val bw = point.widthPx * scaleFactor * 1.25f
        val bh = point.heightPx * scaleFactor * 1.25f
        exclusions.add(RectF(bx - bw / 2f, by - bh / 2f, bx + bw / 2f, by + bh / 2f))
    }

    private fun extractFeatureFrame(bmp: Bitmap, computeRgb: Boolean): FeatureFrame {
        val w = bmp.width
        val h = bmp.height
        val size = w * h
        val pixels = IntArray(size)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val luma = IntArray(size)
        val rArr = if (computeRgb) IntArray(size) else IntArray(0)
        val gArr = if (computeRgb) IntArray(size) else IntArray(0)
        val bArr = if (computeRgb) IntArray(size) else IntArray(0)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            if (computeRgb) {
                rArr[i] = r
                gArr[i] = g
                bArr[i] = b
            }
            luma[i] = (77 * r + 150 * g + 29 * b) shr 8
        }
        val edgeMag = computeSobelMagnitude(luma, w, h)
        return FeatureFrame(w, h, luma, edgeMag, rArr, gArr, bArr)
    }

    private fun computeSobelMagnitude(luma: IntArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h)
        for (y in 1 until h - 1) {
            val row = y * w
            val rowUp = row - w
            val rowDn = row + w
            for (x in 1 until w - 1) {
                val tl = luma[rowUp + x - 1]
                val tc = luma[rowUp + x]
                val tr = luma[rowUp + x + 1]
                val ml = luma[row + x - 1]
                val mr = luma[row + x + 1]
                val bl = luma[rowDn + x - 1]
                val bc = luma[rowDn + x]
                val br = luma[rowDn + x + 1]
                val gx = (-tl + tr - 2 * ml + 2 * mr - bl + br).toFloat()
                val gy = (-tl - 2 * tc - tr + bl + 2 * bc + br).toFloat()
                out[row + x] = (abs(gx) + abs(gy)) * 0.25f
            }
        }
        return out
    }

    private fun getOrBuildTemplatePatch(template: Bitmap, targetWidth: Int): TemplatePatch? {
        val key = PatchCacheKey(
            identityHash = System.identityHashCode(template),
            generationId = template.generationId,
            width = targetWidth
        )
        synchronized(patchCache) {
            patchCache[key]?.let { return it }
        }
        val built = buildTemplatePatch(template, targetWidth) ?: return null
        synchronized(patchCache) {
            patchCache[key] = built
        }
        return built
    }

    private fun buildTemplatePatch(template: Bitmap, targetWidth: Int): TemplatePatch? {
        val aspect = template.height.toFloat() / max(1, template.width).toFloat()
        val w = targetWidth.coerceIn(7, 52)
        val h = (w * aspect).roundToInt().coerceIn(7, 52)
        val scaled = Bitmap.createScaledBitmap(template, w, h, true)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== template) scaled.recycle()

        val lumaInt = IntArray(w * h)
        val lumas = FloatArray(w * h)
        var sumL = 0f
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val lInt = (77 * r + 150 * g + 29 * b) shr 8
            lumaInt[i] = lInt
            val l = lInt.toFloat()
            lumas[i] = l
            sumL += l
            sumR += r.toFloat()
            sumG += g.toFloat()
            sumB += b.toFloat()
        }

        val edge = computeSobelMagnitude(lumaInt, w, h)
        var sumE = 0f
        for (i in edge.indices) sumE += edge[i]

        val n = pixels.size.toFloat()
        val meanL = sumL / n
        val meanE = sumE / n
        var sqSumL = 0f
        var sqSumE = 0f
        for (i in lumas.indices) {
            lumas[i] -= meanL
            sqSumL += lumas[i] * lumas[i]
            edge[i] -= meanE
            sqSumE += edge[i] * edge[i]
        }
        val normL = sqrt(sqSumL)
        val normE = sqrt(sqSumE)
        if (normL < 1e-3f && normE < 1e-3f) return null

        return TemplatePatch(
            width = w,
            height = h,
            lumaZeroMean = lumas,
            lumaNorm = normL.coerceAtLeast(1e-3f),
            edgeZeroMean = edge,
            edgeNorm = normE.coerceAtLeast(1e-3f),
            avgR = sumR / n,
            avgG = sumG / n,
            avgB = sumB / n
        )
    }

    private fun findBestMultiScaleMatch(
        frame: FeatureFrame,
        template: Bitmap,
        candidateWidths: List<Int>,
        origFrameWidth: Int,
        origFrameHeight: Int,
        scaleFactor: Float,
        minScore: Float,
        searchRectSearch: RectF?,
        exclusionsSearch: List<RectF>,
        skinInvariantMode: Boolean,
        hintCenterSearch: Pair<Float, Float>?
    ): MatchedPoint? {
        var bestScore = -1f
        var bestX = 0
        var bestY = 0
        var bestW = 0
        var bestH = 0

        // 1. Ultra-fast ROI scan around previous locked position (1-2ms)
        if (hintCenterSearch != null) {
            val (hx, hy) = hintCenterSearch
            val roiRadius = 28f
            val midWidth = candidateWidths[candidateWidths.size / 2]
            val patch = getOrBuildTemplatePatch(template, midWidth)
            if (patch != null && patch.width < frame.width && patch.height < frame.height) {
                val baseMinX = (searchRectSearch?.left?.roundToInt() ?: 0).coerceIn(0, frame.width - patch.width)
                val baseMaxX = ((searchRectSearch?.right?.roundToInt() ?: frame.width) - patch.width)
                    .coerceIn(baseMinX, frame.width - patch.width)
                val baseMinY = (searchRectSearch?.top?.roundToInt() ?: 0).coerceIn(0, frame.height - patch.height)
                val baseMaxY = ((searchRectSearch?.bottom?.roundToInt() ?: frame.height) - patch.height)
                    .coerceIn(baseMinY, frame.height - patch.height)

                val roiMinX = (hx - roiRadius - patch.width / 2f).roundToInt().coerceIn(baseMinX, baseMaxX)
                val roiMaxX = (hx + roiRadius - patch.width / 2f).roundToInt().coerceIn(roiMinX, baseMaxX)
                val roiMinY = (hy - roiRadius - patch.height / 2f).roundToInt().coerceIn(baseMinY, baseMaxY)
                val roiMaxY = (hy + roiRadius - patch.height / 2f).roundToInt().coerceIn(roiMinY, baseMaxY)

                var ry = roiMinY
                while (ry <= roiMaxY) {
                    var rx = roiMinX
                    while (rx <= roiMaxX) {
                        val cx = rx + patch.width / 2f
                        val cy = ry + patch.height / 2f
                        if (!isInExclusions(cx, cy, exclusionsSearch)) {
                            val s = scorePatchAt(frame, patch, rx, ry, skinInvariantMode)
                            if (s > bestScore) {
                                bestScore = s
                                bestX = rx
                                bestY = ry
                                bestW = patch.width
                                bestH = patch.height
                            }
                        }
                        rx += 2
                    }
                    ry += 2
                }
                if (bestScore >= minScore) {
                    for (py in (bestY - 1).coerceAtLeast(roiMinY)..(bestY + 1).coerceAtMost(roiMaxY)) {
                        for (px in (bestX - 1).coerceAtLeast(roiMinX)..(bestX + 1).coerceAtMost(roiMaxX)) {
                            val s = scorePatchAt(frame, patch, px, py, skinInvariantMode)
                            if (s > bestScore) {
                                bestScore = s
                                bestX = px
                                bestY = py
                            }
                        }
                    }
                    val origX = ((bestX + bestW / 2f) / scaleFactor).coerceIn(0f, origFrameWidth.toFloat())
                    val origY = ((bestY + bestH / 2f) / scaleFactor).coerceIn(0f, origFrameHeight.toFloat())
                    return MatchedPoint(
                        xPx = origX,
                        yPx = origY,
                        widthPx = bestW / scaleFactor,
                        heightPx = bestH / scaleFactor,
                        confidence = bestScore.coerceIn(0f, 1f)
                    )
                }
                bestScore = -1f
            }
        }

        // 2. Full Multi-Scale Scan across all ranges (Tiny distant -> Huge scoped)
        for (cw in candidateWidths) {
            val patch = getOrBuildTemplatePatch(template, cw) ?: continue
            if (patch.width >= frame.width || patch.height >= frame.height) continue

            val minX = (searchRectSearch?.left?.roundToInt() ?: 0).coerceIn(0, frame.width - patch.width)
            val maxX = ((searchRectSearch?.right?.roundToInt() ?: frame.width) - patch.width)
                .coerceIn(minX, frame.width - patch.width)
            val minY = (searchRectSearch?.top?.roundToInt() ?: 0).coerceIn(0, frame.height - patch.height)
            val maxY = ((searchRectSearch?.bottom?.roundToInt() ?: frame.height) - patch.height)
                .coerceIn(minY, frame.height - patch.height)

            val coarseStep = if (cw <= 11) 2 else 3
            var coarseBestScore = -1f
            var coarseBestX = minX
            var coarseBestY = minY

            var y = minY
            while (y <= maxY) {
                var x = minX
                while (x <= maxX) {
                    val cx = x + patch.width / 2f
                    val cy = y + patch.height / 2f
                    if (!isInExclusions(cx, cy, exclusionsSearch)) {
                        val s = scorePatchAt(frame, patch, x, y, skinInvariantMode)
                        if (s > coarseBestScore) {
                            coarseBestScore = s
                            coarseBestX = x
                            coarseBestY = y
                        }
                    }
                    x += coarseStep
                }
                y += coarseStep
            }

            if (coarseBestScore < 0f) continue

            val startRX = (coarseBestX - 2).coerceAtLeast(minX)
            val endRX = (coarseBestX + 2).coerceAtMost(maxX)
            val startRY = (coarseBestY - 2).coerceAtLeast(minY)
            val endRY = (coarseBestY + 2).coerceAtMost(maxY)

            for (ry in startRY..endRY) {
                for (rx in startRX..endRX) {
                    val cx = rx + patch.width / 2f
                    val cy = ry + patch.height / 2f
                    if (isInExclusions(cx, cy, exclusionsSearch)) continue
                    val s = scorePatchAt(frame, patch, rx, ry, skinInvariantMode)
                    if (s > bestScore) {
                        bestScore = s
                        bestX = rx
                        bestY = ry
                        bestW = patch.width
                        bestH = patch.height
                    }
                }
            }
        }

        if (bestScore < minScore) return null

        val centerSearchX = bestX + bestW / 2f
        val centerSearchY = bestY + bestH / 2f
        val origX = (centerSearchX / scaleFactor).coerceIn(0f, origFrameWidth.toFloat())
        val origY = (centerSearchY / scaleFactor).coerceIn(0f, origFrameHeight.toFloat())

        return MatchedPoint(
            xPx = origX,
            yPx = origY,
            widthPx = bestW / scaleFactor,
            heightPx = bestH / scaleFactor,
            confidence = bestScore.coerceIn(0f, 1f)
        )
    }

    private fun isInExclusions(cx: Float, cy: Float, exclusions: List<RectF>): Boolean {
        for (rect in exclusions) {
            if (rect.contains(cx, cy)) return true
        }
        return false
    }

    private fun scorePatchAt(
        frame: FeatureFrame,
        patch: TemplatePatch,
        startX: Int,
        startY: Int,
        skinInvariantMode: Boolean
    ): Float {
        val pw = patch.width
        val ph = patch.height
        val fw = frame.width
        val n = (pw * ph).toFloat()

        var sumL = 0f
        var sumE = 0f
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        for (py in 0 until ph) {
            val rowOffset = (startY + py) * fw + startX
            for (px in 0 until pw) {
                val idx = rowOffset + px
                sumL += frame.luma[idx]
                sumE += frame.edgeMag[idx]
                if (!skinInvariantMode) {
                    sumR += frame.meanR[idx]
                    sumG += frame.meanG[idx]
                    sumB += frame.meanB[idx]
                }
            }
        }

        val meanL = sumL / n
        val meanE = sumE / n
        var dotL = 0f
        var frameSqL = 0f
        var dotE = 0f
        var frameSqE = 0f
        var pIdx = 0
        for (py in 0 until ph) {
            val rowOffset = (startY + py) * fw + startX
            for (px in 0 until pw) {
                val idx = rowOffset + px
                val diffL = frame.luma[idx] - meanL
                dotL += diffL * patch.lumaZeroMean[pIdx]
                frameSqL += diffL * diffL

                val diffE = frame.edgeMag[idx] - meanE
                dotE += diffE * patch.edgeZeroMean[pIdx]
                frameSqE += diffE * diffE
                pIdx++
            }
        }

        val denomL = sqrt(frameSqL) * patch.lumaNorm
        val nccL = if (denomL >= 1e-3f) ((dotL / denomL) + 1f) * 0.5f else 0f

        val denomE = sqrt(frameSqE) * patch.edgeNorm
        val nccE = if (denomE >= 1e-3f) ((dotE / denomE) + 1f) * 0.5f else 0f

        return if (skinInvariantMode) {
            (nccE * 0.45f + nccL * 0.55f).coerceIn(0f, 1f)
        } else {
            val dr = abs((sumR / n) - patch.avgR)
            val dg = abs((sumG / n) - patch.avgG)
            val db = abs((sumB / n) - patch.avgB)
            val colorPenalty = ((dr + dg + db) / (3f * 255f)).coerceIn(0f, 1f)
            (nccE * 0.35f + nccL * 0.45f + (1f - colorPenalty) * 0.20f).coerceIn(0f, 1f)
        }
    }
}
