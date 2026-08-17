/*
 * SPDX-FileCopyrightText: 2026 zhsama
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.util.toast
import timber.log.Timber

/**
 * In-process Qwen dictation.
 *
 * Press starts. Short release keeps listening (tap-to-toggle).
 * Long release (>= 400ms) stops (hold-to-talk). Press again while listening stops.
 */
object QwenVoiceController : DashScopeRealtimeClient.Listener {
    private const val HOLD_MS = 400L
    private const val MIN_AUDIO_BYTES = 16_000 // 0.5s of 16 kHz s16le mono

    private var service: TrimeInputMethodService? = null
    private var recorder: PcmRecorder? = null
    private var client: DashScopeRealtimeClient? = null
    private var listening = false
    private var pressAt = 0L
    private var ignoreSelection = 0
    private var retries = 0
    private var pendingStop = false

    fun attach(svc: TrimeInputMethodService) {
        service = svc
    }

    fun detach() {
        cancel()
        service = null
    }

    val isListening: Boolean get() = listening

    fun onVoicePress() {
        val svc = service ?: return
        if (isPasswordField(svc.currentInputEditorInfo)) {
            svc.toast("密码框不能语音输入")
            return
        }
        if (listening) {
            stopUtterance()
            return
        }
        pressAt = System.currentTimeMillis()
        startUtterance(svc)
    }

    fun onVoiceRelease() {
        if (!listening) return
        val held = System.currentTimeMillis() - pressAt
        if (held >= HOLD_MS) {
            stopUtterance()
        }
    }

    fun onFinishInputView() {
        cancel()
    }

    fun consumeSelfSelection(): Boolean {
        if (ignoreSelection > 0) {
            ignoreSelection--
            return true
        }
        return false
    }

    private fun startUtterance(svc: TrimeInputMethodService) {
        if (ContextCompat.checkSelfPermission(svc, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            svc.startActivity(
                Intent(svc, MicPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val prefs = AppPrefs.defaultInstance().general
        val key = prefs.dashscopeApiKey.getValue().trim()
        val workspace = prefs.dashscopeWorkspaceId.getValue().trim()
        if (key.isEmpty()) {
            svc.toast("请先在同文设置里填写百炼 API Key")
            return
        }
        retries = 0
        pendingStop = false
        listening = true
        svc.toast("正在听…")
        val rec = PcmRecorder { frame -> client?.appendPcm(frame) }
        recorder = rec
        val c = DashScopeRealtimeClient(
            apiKey = key,
            workspaceId = workspace,
            listener = this,
        )
        client = c
        c.connect()
    }

    private fun stopUtterance() {
        if (!listening) return
        pendingStop = true
        recorder?.stop()
        val rec = recorder
        if (rec == null || rec.pcmCopy.size < MIN_AUDIO_BYTES) {
            Timber.i("qwen skip commit, audio too short")
            service?.toast("没听到声音")
            cancel()
            return
        }
        val c = client ?: return
        if (!c.isReady()) return
        c.commit()
        c.finish()
    }

    private fun cancel() {
        listening = false
        pendingStop = false
        recorder?.stop()
        recorder?.clear()
        recorder = null
        client?.closeNow()
        client = null
        val svc = service ?: return
        withIcWrite(svc) {
            svc.updateComposingText("")
        }
    }

    override fun onReady() {
        if (pendingStop) {
            val rec = recorder
            if (rec == null || rec.pcmCopy.size < MIN_AUDIO_BYTES) {
                Timber.i("qwen skip commit after ready, audio too short")
                service?.toast("没听到声音")
                cancel()
                return
            }
            client?.commit()
            client?.finish()
            return
        }
        val rec = recorder ?: return
        if (!rec.start()) {
            service?.toast("无法打开麦克风")
            cancel()
        }
    }

    override fun onPartial(itemId: String, preview: String) {
        val svc = service ?: return
        if (!listening) return
        withIcWrite(svc) {
            svc.updateComposingText(preview)
        }
    }

    override fun onFinal(itemId: String, transcript: String) {
        val svc = service ?: return
        withIcWrite(svc) {
            if (transcript.isNotEmpty()) {
                svc.commitText(transcript)
            } else {
                svc.updateComposingText("")
            }
        }
        listening = false
        recorder?.clear()
        recorder = null
    }

    override fun onFailed(message: String) {
        Timber.w("qwen asr failed: $message")
        val svc = service ?: return
        if (isEmptyAudioError(message)) {
            svc.toast("没听到声音")
            withIcWrite(svc) { svc.updateComposingText("") }
            listening = false
            recorder?.stop()
            recorder?.clear()
            recorder = null
            client?.closeNow()
            client = null
            return
        }
        val rec = recorder
        if (retries < 1 && rec != null && rec.pcmCopy.size >= MIN_AUDIO_BYTES) {
            retries++
            replay(svc, rec.pcmCopy)
            return
        }
        svc.toast("识别失败")
        val preview = svc.peekComposingText()
        withIcWrite(svc) {
            if (preview.isNotEmpty()) {
                svc.commitText(preview)
            } else {
                svc.updateComposingText("")
            }
        }
        listening = false
        recorder?.stop()
        recorder?.clear()
        recorder = null
        client?.closeNow()
        client = null
    }

    override fun onFinished() {
        if (listening && pendingStop) {
            listening = false
        }
        client = null
    }

    private fun replay(svc: TrimeInputMethodService, pcm: ByteArray) {
        client?.closeNow()
        val prefs = AppPrefs.defaultInstance().general
        lateinit var replayClient: DashScopeRealtimeClient
        replayClient = DashScopeRealtimeClient(
            apiKey = prefs.dashscopeApiKey.getValue().trim(),
            workspaceId = prefs.dashscopeWorkspaceId.getValue().trim(),
            listener = object : DashScopeRealtimeClient.Listener {
                override fun onReady() {
                    val frame = 640
                    var i = 0
                    while (i < pcm.size) {
                        val end = minOf(i + frame, pcm.size)
                        replayClient.appendPcm(pcm.copyOfRange(i, end))
                        i = end
                    }
                    replayClient.commit()
                    replayClient.finish()
                }

                override fun onPartial(itemId: String, preview: String) {
                    this@QwenVoiceController.onPartial(itemId, preview)
                }

                override fun onFinal(itemId: String, transcript: String) {
                    this@QwenVoiceController.onFinal(itemId, transcript)
                }

                override fun onFailed(message: String) {
                    this@QwenVoiceController.onFailed(message)
                }

                override fun onFinished() {
                    this@QwenVoiceController.onFinished()
                }
            },
        )
        client = replayClient
        replayClient.connect()
    }

    private fun withIcWrite(svc: TrimeInputMethodService, block: () -> Unit) {
        ignoreSelection = 2
        svc.window?.window?.decorView?.post {
            ignoreSelection = 0
        }
        block()
    }

    private fun isEmptyAudioError(message: String): Boolean {
        val lower = message.lowercase()
        return lower.contains("no invalid audio") ||
            lower.contains("no valid audio") ||
            lower.contains("committing input audio buffer") ||
            lower.contains("empty audio")
    }

    private fun isPasswordField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val klass = info.inputType and InputType.TYPE_MASK_CLASS
        if (klass != InputType.TYPE_CLASS_TEXT) return false
        return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
    }
}
