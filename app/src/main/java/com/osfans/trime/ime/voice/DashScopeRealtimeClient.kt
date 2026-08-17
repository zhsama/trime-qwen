/*
 * SPDX-FileCopyrightText: 2026 zhsama
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class DashScopeRealtimeClient(
    private val apiKey: String,
    private val workspaceId: String,
    private val region: String = "cn-beijing",
    private val language: String = "zh",
    private val listener: Listener,
) {
    interface Listener {
        fun onReady()
        fun onPartial(itemId: String, preview: String)
        fun onFinal(itemId: String, transcript: String)
        fun onFailed(message: String)
        fun onFinished()
    }

    private val main = Handler(Looper.getMainLooper())
    private var ws: WebSocket? = null
    private val ready = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    fun isReady(): Boolean = ready.get()

    fun connect() {
        val encodedModel = URLEncoder.encode(MODEL, StandardCharsets.UTF_8)
        val host = if (workspaceId.isBlank()) {
            "wss://dashscope.aliyuncs.com/api-ws/v1/realtime"
        } else {
            "wss://$workspaceId.$region.maas.aliyuncs.com/api-ws/v1/realtime"
        }
        val url = "$host?model=$encodedModel"
        Timber.i("qwen ws connecting model=$MODEL")
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("OpenAI-Beta", "realtime=v1")
            .build()
        ws = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    Timber.i("qwen ws open")
                    sendSessionUpdate(webSocket)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleMessage(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Timber.e(t, "qwen ws failure")
                    if (closed.compareAndSet(false, true)) {
                        main.post { listener.onFailed(t.message ?: "websocket failed") }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    Timber.i("qwen ws closing $code $reason")
                    if (isAbnormalClose(code, reason) && closed.compareAndSet(false, true)) {
                        main.post { listener.onFailed(reason.ifEmpty { "closed $code" }) }
                    }
                    webSocket.close(1000, "peer")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    Timber.i("qwen ws closed $code $reason")
                    if (!closed.compareAndSet(false, true)) return
                    if (isAbnormalClose(code, reason)) {
                        main.post { listener.onFailed(reason.ifEmpty { "closed $code" }) }
                    } else {
                        main.post { listener.onFinished() }
                    }
                }
            },
        )
    }

    fun appendPcm(frame: ByteArray) {
        if (!ready.get()) return
        val audio = Base64.encodeToString(frame, Base64.NO_WRAP)
        send(
            JSONObject()
                .put("event_id", eventId())
                .put("type", "input_audio_buffer.append")
                .put("audio", audio),
        )
    }

    fun commit() {
        send(
            JSONObject()
                .put("event_id", eventId())
                .put("type", "input_audio_buffer.commit"),
        )
    }

    fun finish() {
        send(JSONObject().put("event_id", eventId()).put("type", "session.finish"))
        main.postDelayed({
            if (closed.compareAndSet(false, true)) {
                ws?.close(1000, "timeout")
                listener.onFinished()
            }
        }, 2500)
    }

    fun closeNow() {
        closed.set(true)
        ready.set(false)
        ws?.cancel()
        ws = null
    }

    private fun sendSessionUpdate(socket: WebSocket) {
        val session = JSONObject()
            .put("modalities", JSONArray().put("text"))
            .put("input_audio_format", "pcm")
            .put("sample_rate", 16000)
            .put("turn_detection", JSONObject.NULL)
            .put(
                "input_audio_transcription",
                JSONObject().put("language", language),
            )
        val body = JSONObject()
            .put("event_id", eventId())
            .put("type", "session.update")
            .put("session", session)
        socket.send(body.toString())
    }

    private fun send(obj: JSONObject) {
        ws?.send(obj.toString())
    }

    private fun handleMessage(text: String) {
        val obj = try {
            JSONObject(text)
        } catch (e: Exception) {
            Timber.w(e, "bad ws json")
            return
        }
        val type = obj.optString("type")
        if (type.isNotEmpty() && type != "conversation.item.input_audio_transcription.text") {
            Timber.i("qwen ws event $type")
        }
        when (type) {
            "session.updated", "session.created" -> {
                val bound = obj.optJSONObject("session")?.optString("model").orEmpty()
                if (bound.isNotEmpty()) Timber.i("qwen ws $type model=$bound")
                if (type == "session.updated" && ready.compareAndSet(false, true)) {
                    main.post { listener.onReady() }
                }
            }
            "conversation.item.input_audio_transcription.text" -> {
                val itemId = obj.optString("item_id", "default")
                val preview = obj.optString("text") + obj.optString("stash")
                main.post { listener.onPartial(itemId, preview) }
            }
            "conversation.item.input_audio_transcription.completed" -> {
                val itemId = obj.optString("item_id", "default")
                val transcript = obj.optString("transcript")
                main.post { listener.onFinal(itemId, transcript) }
            }
            "conversation.item.input_audio_transcription.failed", "error" -> {
                val msg = obj.optString("message").ifEmpty { obj.optString("error") }.ifEmpty { text }
                if (closed.compareAndSet(false, true)) {
                    main.post { listener.onFailed(msg) }
                }
            }
            "session.finished" -> {
                if (closed.compareAndSet(false, true)) {
                    ws?.close(1000, "finished")
                    main.post { listener.onFinished() }
                }
            }
        }
    }

    companion object {
        const val MODEL = "qwen3-asr-flash-realtime"

        private val client = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .connectTimeout(15, TimeUnit.SECONDS)
            .build()

        private fun eventId(): String = "evt_" + UUID.randomUUID().toString().replace("-", "").take(16)

        private fun isAbnormalClose(code: Int, reason: String): Boolean {
            if (reason.contains("Model not found", ignoreCase = true)) return true
            return code != 1000 && code != 1005
        }
    }
}
