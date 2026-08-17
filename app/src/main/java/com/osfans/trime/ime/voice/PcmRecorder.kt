/*
 * SPDX-FileCopyrightText: 2026 zhsama
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 16 kHz / 16-bit / mono PCM from [AudioRecord].
 * Frames go to [onFrame]; a growing copy is kept for retry.
 */
class PcmRecorder(
    private val onFrame: (ByteArray) -> Unit,
) {
    private val running = AtomicBoolean(false)
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private val buffer = ArrayList<ByteArray>()

    val pcmCopy: ByteArray
        get() = synchronized(buffer) {
            val total = buffer.sumOf { it.size }
            val out = ByteArray(total)
            var offset = 0
            for (chunk in buffer) {
                chunk.copyInto(out, offset)
                offset += chunk.size
            }
            out
        }

    val hasAudio: Boolean
        get() = synchronized(buffer) { buffer.isNotEmpty() }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        synchronized(buffer) { buffer.clear() }
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (min <= 0) {
            running.set(false)
            return false
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                CHANNEL,
                ENCODING,
                maxOf(min, FRAME_BYTES * 4),
            )
        } catch (e: Exception) {
            Timber.e(e, "AudioRecord create failed")
            running.set(false)
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            running.set(false)
            return false
        }
        record = rec
        try {
            rec.startRecording()
        } catch (e: Exception) {
            Timber.e(e, "startRecording failed")
            rec.release()
            record = null
            running.set(false)
            return false
        }
        worker = thread(name = "qwen-pcm", isDaemon = true) {
            val frame = ByteArray(FRAME_BYTES)
            while (running.get()) {
                val n = rec.read(frame, 0, frame.size)
                if (n <= 0) {
                    if (n < 0) Timber.w("AudioRecord.read=$n")
                    break
                }
                val copy = frame.copyOf(n)
                synchronized(buffer) { buffer.add(copy) }
                onFrame(copy)
            }
        }
        return true
    }

    fun stop() {
        running.set(false)
        try {
            record?.stop()
        } catch (_: Exception) {
        }
        try {
            record?.release()
        } catch (_: Exception) {
        }
        record = null
        worker?.join(500)
        worker = null
    }

    fun clear() {
        synchronized(buffer) { buffer.clear() }
    }

    companion object {
        const val SAMPLE_RATE = 16000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val FRAME_BYTES = 640 // 20 ms
    }
}
