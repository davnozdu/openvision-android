package com.davnozdu.openvision.camera

import android.util.Log
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.motion.addMotion
import com.meta.wearable.dat.motion.types.MotionConfiguration
import com.meta.wearable.dat.motion.types.MotionSamplingRate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Finds out what the glasses report about their movement, and on which clock: writes to the log only. */
object MotionProbe {
    private const val TAG = "MotionProbe"

    fun start(scope: CoroutineScope, session: DeviceSession): Job = scope.launch(Dispatchers.IO) {
        Wearables.checkPermissionStatus(Permission.MICROPHONE)
            .fold(onSuccess = { Log.i(TAG, "microphone: $it") }, onFailure = { e, _ -> Log.w(TAG, "microphone: ${e.description}") })
        session.addMotion(MotionConfiguration(MotionSamplingRate.HZ_60)).fold(onSuccess = { motion ->
            launch { motion.state.collect { Log.i(TAG, "state $it") } }
            launch { motion.errors.collect { Log.i(TAG, "error $it") } }
            launch {
                var n = 0
                var second = 0L
                motion.samples.collect { s ->
                    n++
                    val now = System.nanoTime()
                    if (now - second > 1_000_000_000) {
                        val g = s.gyroscope; val q = s.orientation
                        Log.i(TAG, "$n samples, at ${s.timestampNs / 1000} us, travel ${(now - s.timestampNs) / 1000} us, ${s.source}, " +
                            "gyro ${g?.x} ${g?.y} ${g?.z}, turn ${q?.x} ${q?.y} ${q?.z} ${q?.w}")
                        n = 0; second = now
                    }
                }
            }
            motion.start()
        }, onFailure = { e, _ -> Log.w(TAG, "no motion: ${e.description}") })
    }
}
