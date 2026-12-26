package com.davnozdu.openvision.camera

import android.util.Log
import kotlinx.coroutines.delay

/** The SDK always asks the glasses to steady live video themselves and does not say at what rate to film. Visor (macedonga/visor)
 * asks for no steadying and names the rate, and gets 1080×1920 at 30 frames. The SDK has no setting for either, so its own request goes
 * out first, and the answer to it is held back until the glasses have answered ours: the video starts only after that. */
internal object VideoTuning {
    private const val TAG = "VideoTuning"
    private const val PROTOS = "com.meta.media.stream.proto"

    /** [steady]: 1 none, 2 and 3 the glasses' own ways; the SDK takes 2. [key]: seconds between whole pictures, 0 as the SDK has it.
     * [photos]: whether a photo may be asked for while the video runs, null as the SDK has it. [before]: messages sent ahead of the request,
     * their kind and bytes; for measuring. */
    class Wish(val steady: Int, val filmed: Int, val key: Int = 0, val photos: Boolean? = null, val before: List<Pair<Int, ByteArray>> = emptyList()) {
        override fun toString() = "steady $steady, filmed $filmed, key $key, photos $photos, before ${before.map { it.first }}"
    }

    /** Waits for the link of [stream] and puts itself in between. Whatever is not as expected, the SDK's own request stays. */
    suspend fun apply(stream: Any, wish: Wish) {
        try {
            while (true) {
                val transport = stream.field("coordinator")?.field("warpTransport")
                @Suppress("UNCHECKED_CAST")
                val usual = transport?.field("onCoordinationMessage") as? (Int, ByteArray) -> Unit
                if (transport != null && usual != null) {
                    // The SDK tells the glasses of it with its first message, which is still to come.
                    wish.photos?.let {
                        val data = stream.field("coordinator")!!.field("streamingStateData")!!
                        Log.i(TAG, "photos during the video: ${data.call("getPhotoCaptureEnabled")}, now $it")
                        data.javaClass.getMethod("setPhotoCaptureEnabled", Boolean::class.javaPrimitiveType).invoke(data, it)
                    }
                    transport.put("onCoordinationMessage", Between(stream, transport, usual, wish))
                    return
                }
                delay(3)
            }
        } catch (e: ReflectiveOperationException) { Log.w(TAG, "the SDK has changed", e)
        } catch (e: RuntimeException) { if (e is kotlinx.coroutines.CancellationException) throw e; Log.w(TAG, "the SDK has changed", e) }
    }

    private class Between(private val stream: Any, private val transport: Any, private val usual: (Int, ByteArray) -> Unit, private val wish: Wish) : (Int, ByteArray) -> Unit {
        private val answer = type("MESSAGE_TYPE_CONFIGURE_VIDEO_STREAM_RESPONSE")
        /** 0: the SDK's request is out, 1: ours, 2: done. */
        private var step = 0

        override fun invoke(kind: Int, payload: ByteArray) {
            if (kind == answer && step < 2) try {
                val refused = refusal(payload)
                if (step == 0) {
                    step = 2
                    if (refused == null) { ask(wish); step = 1; return }
                } else {
                    step = 2
                    Log.i(TAG, "$wish: ${refused ?: "taken"}")
                    // The SDK would stop the whole video for a refusal: its own request once more, and its answer is passed on.
                    if (refused != null) { ask(Wish(2, 0)); return }
                }
            } catch (e: ReflectiveOperationException) { Log.w(TAG, "the SDK has changed", e)
            } catch (e: RuntimeException) { Log.w(TAG, "the SDK has changed", e) }
            usual(kind, payload)
        }

        private fun send(kind: Int, bytes: ByteArray) {
            transport.javaClass.getMethod("sendCoordinationMessage", Int::class.javaPrimitiveType, ByteArray::class.java).invoke(transport, kind, bytes)
        }

        private fun ask(wish: Wish) {
            wish.before.forEach { (kind, bytes) -> send(kind, bytes) }
            val format = stream.field("videoFormat")!!
            fun number(name: String) = format.field(name) as Int
            val config = builder("VideoConfig")
            config.set("setMime", "video/hevc")
            config.set("setWidth", number("width")); config.set("setHeight", number("height"))
            config.set("setBitrate", number("bitRate")); config.set("setFrameRate", number("frameRate"))
            config.set("setIFrameInterval", if (wish.key > 0) wish.key else number("iFrameInterval"))
            config.set("setEisModeValue", wish.steady)
            if (wish.filmed > 0) config.set("setCaptureFrameRate", wish.filmed)
            val request = builder("ConfigureVideoStreamRequest")
            request.set("setEnabled", true)
            request.set("setConfig", config.done())
            send(type("MESSAGE_TYPE_CONFIGURE_VIDEO_STREAM_REQUEST"), request.done().let { it.javaClass.getMethod("toByteArray").invoke(it) as ByteArray })
        }
    }

    /** null: the glasses agreed. */
    private fun refusal(payload: ByteArray): String? {
        val said = Class.forName("$PROTOS.ConfigureVideoStreamResponse").getMethod("parseFrom", ByteArray::class.java).invoke(null, payload)!!
        if (said.call("hasError") != true) return null
        val error = said.call("getError")!!
        return if ((error.call("getCode") as Enum<*>).name == "ERROR_CODE_SUCCESS") null else "refused, ${error.call("getCode")} ${error.call("getReason")}"
    }

    /** The SDK numbers its messages by their place in the list. */
    private fun type(name: String) = Class.forName("$PROTOS.MessageType").enumConstants!!.first { (it as Enum<*>).name == name }.let { (it as Enum<*>).ordinal }

    private fun builder(name: String) = Class.forName("$PROTOS.$name").getMethod("newBuilder").invoke(null)!!
    private fun Any.set(name: String, value: Any) {
        javaClass.methods.first { it.name == name && it.parameterCount == 1 && it.parameterTypes[0].kotlin.javaObjectType.isInstance(value) }.invoke(this, value)
    }
    private fun Any.done() = call("build")!!
    private fun Any.call(name: String): Any? = javaClass.getMethod(name).invoke(this)
    private fun Any.field(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
    private fun Any.put(name: String, value: Any) = javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
}
