package com.cailin.assistant.multimodal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.cailin.assistant.ai.MediaAttachmentPayload
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

data class ProcessedAttachment(
    val displayName: String,
    val mimeType: String,
    val extractedText: String,
    val payloads: List<MediaAttachmentPayload>
)

/**
 * Handles Image Recognition/OCR, PDF Intelligence (PdfRenderer + ML Kit OCR),
 * Document reading, Audio attachments, and Video keyframe extraction.
 */
class MultimodalProcessor(context: Context) {

    private val appContext = context.applicationContext
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun processUri(uri: Uri): ProcessedAttachment = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val mime = resolver.getType(uri)?.lowercase() ?: guessMime(uri)
        val name = queryDisplayName(uri) ?: uri.lastPathSegment ?: "attachment"

        when {
            mime.startsWith("image/") -> processImage(uri, name, mime)
            mime == "application/pdf" || name.endsWith(".pdf", true) -> processPdf(uri, name)
            mime.startsWith("video/") -> processVideo(uri, name, mime)
            mime.startsWith("audio/") -> processAudio(uri, name, mime)
            else -> processTextDocument(uri, name, mime)
        }
    }

    suspend fun runOcrOnBitmap(bitmap: Bitmap): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        return suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result.text.trim())
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume("")
                }
        }
    }

    fun bitmapToPayload(bitmap: Bitmap, name: String = "camera.jpg"): MediaAttachmentPayload {
        val scaled = scaleBitmap(bitmap, 1280)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return MediaAttachmentPayload("image/jpeg", out.toByteArray(), name)
    }

    private suspend fun processImage(uri: Uri, name: String, mime: String): ProcessedAttachment {
        val rawBytes = readUriBytes(uri, MAX_BINARY_BYTES)
        val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
            ?: return ProcessedAttachment(name, mime, "", emptyList())
        val ocr = runOcrOnBitmap(bmp)
        val payload = bitmapToPayload(bmp, name)
        return ProcessedAttachment(name, "image/jpeg", ocr, listOf(payload))
    }

    private suspend fun processPdf(uri: Uri, name: String): ProcessedAttachment {
        val pfd = runCatching {
            appContext.contentResolver.openFileDescriptor(uri, "r")
        }.getOrNull() ?: return ProcessedAttachment(name, "application/pdf", "", emptyList())

        val textParts = mutableListOf<String>()
        val payloads = mutableListOf<MediaAttachmentPayload>()

        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                val maxPages = minOf(renderer.pageCount, 5)
                for (i in 0 until maxPages) {
                    renderer.openPage(i).use { page ->
                        val bmp = Bitmap.createBitmap(
                            (page.width * 1.5f).toInt().coerceIn(400, 1400),
                            (page.height * 1.5f).toInt().coerceIn(400, 1800),
                            Bitmap.Config.ARGB_8888
                        )
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val ocr = runOcrOnBitmap(bmp)
                        if (ocr.isNotBlank()) {
                            textParts.add("--- Page ${i + 1} ---\n$ocr")
                        }
                        if (i < 3) {
                            payloads.add(bitmapToPayload(bmp, "${name}_p${i + 1}.jpg"))
                        }
                        bmp.recycle()
                    }
                }
            }
        }
        return ProcessedAttachment(
            displayName = name,
            mimeType = "application/pdf",
            extractedText = textParts.joinToString("\n\n").take(8000),
            payloads = payloads
        )
    }

    private fun processVideo(uri: Uri, name: String, mime: String): ProcessedAttachment {
        val raw = readUriBytes(uri, MAX_DIRECT_MEDIA_BYTES)
        if (raw.isNotEmpty() && raw.size < MAX_DIRECT_MEDIA_BYTES) {
            return ProcessedAttachment(
                displayName = name,
                mimeType = mime,
                extractedText = "Video attached (${raw.size / 1024} KB).",
                payloads = listOf(MediaAttachmentPayload(mime, raw, name))
            )
        }

        // Large video fallback: extract up to 4 keyframes for summarization.
        val payloads = mutableListOf<MediaAttachmentPayload>()
        val retriever = MediaMetadataRetriever()
        runCatching {
            retriever.setDataSource(appContext, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 4_000L
            val step = (durationMs / 4L).coerceAtLeast(500L)
            for (i in 0 until 4) {
                val frame = retriever.getFrameAtTime(i * step * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null) {
                    payloads.add(bitmapToPayload(frame, "${name}_frame$i.jpg"))
                    frame.recycle()
                }
            }
        }
        runCatching { retriever.release() }
        return ProcessedAttachment(
            displayName = name,
            mimeType = mime,
            extractedText = "Extracted ${payloads.size} video keyframes.",
            payloads = payloads
        )
    }

    private fun processAudio(uri: Uri, name: String, mime: String): ProcessedAttachment {
        val raw = readUriBytes(uri, MAX_DIRECT_MEDIA_BYTES)
        if (raw.isEmpty()) {
            return ProcessedAttachment(name, mime, "Audio file exceeds 10 MB inline limit.", emptyList())
        }
        return ProcessedAttachment(
            displayName = name,
            mimeType = mime,
            extractedText = "Audio attached (${raw.size / 1024} KB).",
            payloads = listOf(MediaAttachmentPayload(mime, raw, name))
        )
    }

    private fun processTextDocument(uri: Uri, name: String, mime: String): ProcessedAttachment {
        val text = runCatching {
            appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                it.readText().take(12_000)
            }.orEmpty()
        }.getOrDefault("")
        return ProcessedAttachment(name, mime, text, emptyList())
    }

    private fun readUriBytes(uri: Uri, maxBytes: Int): ByteArray = runCatching {
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                total += r
                if (total > maxBytes) return@use ByteArray(0)
                out.write(buf, 0, r)
            }
            out.toByteArray()
        } ?: ByteArray(0)
    }.getOrDefault(ByteArray(0))

    private fun scaleBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        return Bitmap.createScaledBitmap(src, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun guessMime(uri: Uri): String {
        val path = uri.toString().lowercase()
        return when {
            path.endsWith(".pdf") -> "application/pdf"
            path.endsWith(".png") -> "image/png"
            path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
            path.endsWith(".mp4") -> "video/mp4"
            path.endsWith(".mp3") || path.endsWith(".wav") || path.endsWith(".m4a") -> "audio/mpeg"
            else -> "text/plain"
        }
    }

    private companion object {
        const val MAX_BINARY_BYTES = 16 * 1024 * 1024
        const val MAX_DIRECT_MEDIA_BYTES = 10 * 1024 * 1024
    }
}
