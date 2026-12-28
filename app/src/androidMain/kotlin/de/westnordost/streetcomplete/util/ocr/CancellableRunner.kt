package de.westnordost.streetcomplete.util.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlinx.coroutines.CancellationException

/** Runs models one after the other until it is cancelled from another thread, which also interrupts a
 *  model that is currently running. */
internal class CancellableRunner(private val environment: OrtEnvironment) {
    private var current: OrtSession.RunOptions? = null
    private var isCancelled = false

    fun cancel() = synchronized(this) {
        isCancelled = true
        current?.setTerminate(true)
    }

    fun ensureNotCancelled() = synchronized(this) {
        if (isCancelled) throw CancellationException()
    }

    /** Run a model that has one input of the given shape and one output.
     *
     *  @param shrinkMemory whether to return memory to the system after the run
     *  @return the output and its shape */
    fun run(session: OrtSession, input: FloatBuffer, shape: LongArray, shrinkMemory: Boolean): Pair<FloatArray, LongArray> =
        OrtSession.RunOptions().use { options ->
            if (shrinkMemory) options.addRunConfigEntry("memory.enable_memory_arena_shrinkage", "cpu:0")
            // from here on, cancelling has an effect on this run even if it hasn't started yet
            synchronized(this) {
                ensureNotCancelled()
                current = options
            }
            try {
                OnnxTensor.createTensor(environment, input, shape).use { tensor ->
                    session.run(mapOf(session.inputNames.first() to tensor), options).use { result ->
                        val output = result[0] as OnnxTensor
                        val buffer = output.floatBuffer
                        FloatArray(buffer.remaining()).also { buffer.get(it) } to output.info.shape
                    }
                }
            } catch (e: OrtException) {
                ensureNotCancelled()
                throw e
            } finally {
                synchronized(this) { current = null }
            }
        }
}

internal fun allocateFloats(count: Int): FloatBuffer =
    ByteBuffer.allocateDirect(4 * count).order(ByteOrder.nativeOrder()).asFloatBuffer()
