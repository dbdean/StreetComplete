package de.westnordost.streetcomplete.util.ocr

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.os.Process
import androidx.core.content.getSystemService
import de.westnordost.streetcomplete.ui.util.photo.PhotoCropRect
import de.westnordost.streetcomplete.util.ocr.TextRecognitionException.Reason
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path

private const val DETECTION_MODEL = "ocr/detection.onnx"
private const val RECOGNITION_MODEL = "ocr/recognition_latin.onnx"
private const val CHARACTERS = "ocr/characters_latin.txt"

/** More detail doesn't improve the results but costs time and memory */
private const val MAX_PHOTO_EDGE = 2560
private const val THREADS = 4
/** How much is needed for a short time. Measured: usually 100 to 350 MB, up to 385 MB for a photo with a
 *  lot of text */
private const val MIN_AVAILABLE_MEMORY = 400L * 1024 * 1024

/** Text recognition with the PP-OCRv5 mobile models on the ONNX Runtime.
 *
 *  Nothing is loaded before the first use and everything is released after each photo because the
 *  models need a lot of memory for a feature that is only used now and then. */
class PaddleTextRecognizer(private val context: Context) : TextRecognizer {
    private val mutex = Mutex()

    /** Not tested on 32-bit devices, the native library is not included for them */
    override val isAvailable: Boolean get() = Process.is64Bit()

    override suspend fun recognize(
        photo: Path,
        rotationQuarterTurns: Int,
        crop: PhotoCropRect?
    ): List<RecognizedText> = mutex.withLock {
        withContext(Dispatchers.Default) {
            try {
                ensureEnoughMemory()
                val runner = CancellableRunner(OnnxRuntimePrivacy.getEnvironment(context))
                coroutineScope {
                    // undispatched, so that it is also notified if cancelled immediately
                    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            runner.cancel()
                        }
                    }
                    try {
                        recognize(photo.toString(), rotationQuarterTurns, crop, runner)
                    } finally {
                        watcher.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TextRecognitionException) {
                throw e
            } catch (e: IOException) {
                throw TextRecognitionException(Reason.UnreadablePhoto, e)
            } catch (e: OutOfMemoryError) {
                throw TextRecognitionException(Reason.NotEnoughMemory, e)
            } catch (e: Exception) {
                throw TextRecognitionException(Reason.Failed, e)
            } catch (e: LinkageError) {
                throw TextRecognitionException(Reason.Failed, e)
            }
        }
    }

    private fun ensureEnoughMemory() {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService<ActivityManager>()?.getMemoryInfo(memory) ?: return
        if (memory.lowMemory || memory.availMem < MIN_AVAILABLE_MEMORY) {
            throw TextRecognitionException(Reason.NotEnoughMemory)
        }
    }

    private fun recognize(
        path: String, rotationQuarterTurns: Int, crop: PhotoCropRect?, runner: CancellableRunner
    ): List<RecognizedText> {
        val image = decodePhoto(path, rotationQuarterTurns, crop, MAX_PHOTO_EDGE)
        try {
            runner.ensureNotCancelled()
            // the model for the detection is only run once, so no need to keep its memory in a pool
            val quads = openModel(DETECTION_MODEL, usePool = false).use { session ->
                TextDetector(session, runner).detect(image)
            }
            if (quads.isEmpty()) return emptyList()
            return openModel(RECOGNITION_MODEL, usePool = true).use { session ->
                val reader = TextLineReader(session, readCharacters(), runner)
                quads.mapNotNull { quad ->
                    val (text, confidence) = reader.read(image, quad)
                    if (text.isBlank()) null else RecognizedText(text, confidence, quad)
                }
            }
        } finally {
            image.recycle()
        }
    }

    private fun openModel(name: String, usePool: Boolean): OrtSession {
        val environment = OrtEnvironment.getEnvironment()
        val model = try {
            context.assets.open(name).use { it.readBytes() }
        } catch (e: IOException) {
            // has nothing to do with the photo
            throw TextRecognitionException(Reason.Failed, e)
        }
        return OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(THREADS)
            options.setCPUArenaAllocator(usePool)
            options.setMemoryPatternOptimization(usePool)
            // it would otherwise log dozens of warnings about unused parts of the models for each photo
            options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
            environment.createSession(model, options)
        }
    }

    /** The first one is the blank, the last one the space, which are not in the file */
    private fun readCharacters(): List<String> =
        listOf("") + context.assets.open(CHARACTERS).use { it.readBytes() }.decodeToString().split("\n") + " "
}
