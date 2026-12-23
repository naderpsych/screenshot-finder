package com.nader.screenfinder.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

object Ocr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val labeler by lazy { ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS) }

    // small pool so several images can go through the slow engine at once
    private const val TESS_INSTANCES = 3
    private val tessPool = ConcurrentLinkedQueue<TessBaseAPI>()
    private val tessGate = Semaphore(TESS_INSTANCES)
    private var tessReady = false
    private var tessFailed = false

    @Synchronized
    private fun initTess(c: Context): Boolean {
        if (tessFailed) return false
        if (tessReady) return true
        return try {
            val dir = File(c.filesDir, "tess")
            val data = File(dir, "tessdata")
            data.mkdirs()
            for (lang in listOf("heb", "ara")) {
                val f = File(data, "$lang.traineddata")
                if (!f.exists()) c.assets.open("tessdata/$lang.traineddata").use { i ->
                    f.outputStream().use { i.copyTo(it) }
                }
            }
            repeat(TESS_INSTANCES) {
                val t = TessBaseAPI()
                if (t.init(dir.absolutePath, "heb+ara")) tessPool.add(t)
            }
            tessReady = tessPool.isNotEmpty()
            if (!tessReady) tessFailed = true
            tessReady
        } catch (e: Throwable) {
            tessFailed = true
            false
        }
    }

    data class Block(val text: String, val top: Int, val bottom: Int)

    /** fast pass: latin script only, ~0.1s */
    suspend fun latin(bmp: Bitmap): String = try {
        recognizer.process(InputImage.fromBitmap(bmp, 0)).await().text.trim()
    } catch (e: Exception) {
        ""
    }

    /** same pass, but keeping where each piece of text sits on the screen */
    suspend fun latinBlocks(bmp: Bitmap): Pair<String, List<Block>> {
        val res = recognizer.process(InputImage.fromBitmap(bmp, 0)).await()
        val blocks = res.textBlocks.mapNotNull { b ->
            val r = b.boundingBox ?: return@mapNotNull null
            Block(b.text.trim(), r.top, r.bottom)
        }
        return res.text.trim() to blocks
    }

    suspend fun heavy(c: Context, bmp: Bitmap): String {
        check(initTess(c)) { "RTL engine unavailable" }
        return tessGate.withPermit {
            val t = checkNotNull(tessPool.poll())
            try {
                t.setImage(bmp)
                t.utF8Text.orEmpty().trim()
            } finally {
                tessPool.add(t)
            }
        }
    }

    // OCR uses the original image. Only the visual classifier uses the small preview.
    @Suppress("DEPRECATION")
    suspend fun read(c: Context, id: Long, previewHeight: Int, includeRtl:Boolean=true): Pair<String, List<Block>> {
        val latin = mutableListOf<String>()
        val rtl = mutableListOf<String>()
        val blocks = mutableListOf<Block>()
        checkNotNull(c.contentResolver.openInputStream(Scanner.uri(id))).use { input ->
            val decoder = checkNotNull(BitmapRegionDecoder.newInstance(input, false))
            try {
                var sample = 1
                while (decoder.width / sample > 1800) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val scale = previewHeight.toFloat() / decoder.height
                for (rows in Tiles.ranges(decoder.height, 2400 * sample, 180 * sample)) {
                    val region = Rect(0, rows.first, decoder.width, rows.last + 1)
                    val tile = checkNotNull(decoder.decodeRegion(region, options))
                    try {
                        val (text, found) = latinBlocks(tile)
                        latin.add(text)
                        if (includeRtl) rtl.add(heavy(c, tile))
                        for (block in found) {
                            blocks.add(Block(block.text,
                                ((rows.first + block.top * sample) * scale).toInt(),
                                ((rows.first + block.bottom * sample) * scale).toInt()))
                        }
                    } finally {
                        tile.recycle()
                    }
                }
            } finally {
                decoder.recycle()
            }
        }
        val text = listOf(Tiles.merge(latin), Tiles.merge(rtl))
            .filter { it.isNotBlank() }.distinct().joinToString("\n")
        return text to blocks
    }

    // Decode only the selected posts at native OCR resolution, once per region.
    @Suppress("DEPRECATION")
    suspend fun readRegion(c:Context,id:Long,previewHeight:Int,start:Int,end:Int):String {
        val parts = mutableListOf<String>()
        checkNotNull(c.contentResolver.openInputStream(Scanner.uri(id))).use { input ->
            val decoder = checkNotNull(BitmapRegionDecoder.newInstance(input,false))
            try {
                val top = (start.toLong()*decoder.height/previewHeight).toInt()
                val bottom = (end.toLong()*decoder.height/previewHeight).toInt()
                var sample = 1
                while (decoder.width/sample > 1800) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize=sample }
                for (rows in Tiles.ranges(bottom-top,2400*sample,180*sample)) {
                    val tile = checkNotNull(decoder.decodeRegion(Rect(0,top+rows.first,decoder.width,top+rows.last+1),opts))
                    try { parts.add(heavy(c,tile)) } finally { tile.recycle() }
                }
            } finally { decoder.recycle() }
        }
        return Tiles.merge(parts)
    }

    suspend fun labels(bmp: Bitmap): List<String> = try {
        labeler.process(InputImage.fromBitmap(bmp, 0)).await()
            .filter { it.confidence > 0.6f }
            .map { it.text }
    } catch (e: Exception) {
        emptyList()
    }

    fun norm(s: String): String = s.lowercase()
        .replace(Regex("[\\u0591-\\u05C7\\u064B-\\u065F\\u0670\"'׳״]"), "")
}
