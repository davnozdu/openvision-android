package com.davnozdu.openvision.camera

import android.util.Log
import com.meta.wearable.dat.camera.photo.types.PhotoQuality
import com.meta.wearable.dat.camera.photo.types.PhotoResolution
import java.lang.reflect.InvocationTargetException
import java.util.UUID

/** The glasses know two more settings of a photo than the SDK offers: noise removal, which the SDK leaves off, and straightening
 * of the lens' distortion, which it always asks for. Does the same as the SDK's own capturePhoto, with these two added. */
internal object PhotoTuning {
    private const val TAG = "PhotoTuning"
    private const val PROTOS = "com.meta.wearable.dat.dwa.capability.capture.internal.protos"

    /** false: nothing was sent, the SDK's own way is left. */
    fun capture(photo: Any, resolution: PhotoResolution, quality: PhotoQuality, denoise: Boolean, straighten: Boolean): Boolean = try {
        val properties = builder("$PROTOS.ImageProperties")
        properties.set("setSnapshotSizeValue", resolution(resolution))
        properties.set("setSnapshotQualityValue", quality(quality))
        properties.set("setDewarpEnabled", straighten)
        properties.set("setAiDenoiseEnabled", denoise)
        val coordinator = photo.field("coordinator")!!
        properties.set("setNameSpace", coordinator.field("namespace")!!)
        val request = builder("$PROTOS.GetImageRequest").apply { set("setProperties", properties.done()) }.done()
        val payload = builder("$PROTOS.CaptureRequestPayload").apply { set("setGetImage", request) }.done()

        val id = UUID.randomUUID().toString()
        val correlator = photo.field("mediaCorrelator")!!
        photo.put("currentPhotoRequestId", id)
        correlator.method("setCurrentPhotoRequestId").invoke(correlator, id)
        photo.put("captureBytesReceived", false)
        correlator.method("setTelemetryContext").invoke(correlator, photo.method("getTelemetryContext", 0).invoke(photo))

        val sent = send(coordinator, payload)
        Log.i(TAG, "asked: noise removal $denoise, straightening $straighten, sent $sent")
        sent
    } catch (e: InvocationTargetException) { Log.w(TAG, "not sent", e.targetException); false
    } catch (e: ReflectiveOperationException) { Log.w(TAG, "the SDK has changed", e); false
    } catch (e: RuntimeException) { Log.w(TAG, "the SDK has changed", e); false }

    /** An experiment: the glasses know the order «take a photo» besides «give me a picture». The SDK never gives it. */
    fun order(photo: Any): Boolean = try {
        val request = builder("$PROTOS.CapturePhotoRequest").done()
        val payload = builder("$PROTOS.CaptureRequestPayload").apply { set("setCapturePhoto", request) }.done()
        send(photo.field("coordinator")!!, payload).also { Log.i(TAG, "ordered a photo, sent $it") }
    } catch (e: InvocationTargetException) { Log.w(TAG, "not ordered", e.targetException); false
    } catch (e: ReflectiveOperationException) { Log.w(TAG, "not ordered", e); false
    } catch (e: RuntimeException) { Log.w(TAG, "not ordered", e); false }

    private fun send(coordinator: Any, payload: Any): Boolean {
        val body = builder("com.meta.wearable.dat.dwa.protos.DwaRequestBody").apply { set("setCapabilityPayload", payload.javaClass.getMethod("toByteString").invoke(payload)!!) }.done()
        val register = coordinator.method("registerRequestLocked")
        val kind = register.parameterTypes[0].enumConstants!!.first { (it as Enum<*>).name == "GET_IMAGE" }
        val message = synchronized(coordinator.field("lock")!!) { register.invoke(coordinator, kind) }
        val channel = coordinator.field("sharedChannel")!!
        val send = channel.method("sendCapabilityRequest", 3)
        val capture = send.parameterTypes[0].enumConstants!!.first { (it as Enum<*>).name == "CAPABILITY_CAPTURE" }
        return send.invoke(channel, capture, body, message) == true
    }

    private fun resolution(r: PhotoResolution) = Class.forName("$PROTOS.SnapshotSizeProto").number("SNAPSHOT_SIZE_${r.name}")
    private fun quality(q: PhotoQuality) = Class.forName("$PROTOS.SnapshotQualityProto").number("SNAPSHOT_QUALITY_${q.name}")
    private fun Class<*>.number(name: String) = getMethod("getNumber").invoke(enumConstants!!.first { (it as Enum<*>).name == name }) as Int

    private fun builder(name: String) = Class.forName(name).getMethod("newBuilder").invoke(null)!!
    private fun Any.set(name: String, value: Any) {
        javaClass.methods.first { it.name == name && it.parameterCount == 1 && it.parameterTypes[0].kotlin.javaObjectType.isInstance(value) }.invoke(this, value)
    }
    private fun Any.done() = javaClass.getMethod("build").invoke(this)!!

    private fun Any.field(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
    private fun Any.put(name: String, value: Any) = javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
    /** Internal methods of the SDK carry its module's name after a dollar sign. */
    private fun Any.method(name: String, parameters: Int = 1) =
        javaClass.declaredMethods.first { it.name.substringBefore('$') == name && it.parameterCount == parameters }.apply { isAccessible = true }
}
