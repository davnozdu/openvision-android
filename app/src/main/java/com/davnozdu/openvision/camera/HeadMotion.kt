package com.davnozdu.openvision.camera

import android.util.Log
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.motion.addMotion
import com.meta.wearable.dat.motion.types.MotionConfiguration
import com.meta.wearable.dat.motion.types.MotionSamplingRate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.launch

/** Passes the gyroscope of the glasses to the recorder, for steadying the video later. Without it the video is just not steadied. */
fun CoroutineScope.recordMotion(session: DeviceSession, recorder: VideoRecorder) {
    session.addMotion(MotionConfiguration(MotionSamplingRate.HZ_60)).fold(onSuccess = { motion ->
        launch { motion.errors.collect { Log.w("HeadMotion", "$it") } }
        launch(Dispatchers.IO) {
            motion.samples.buffer(Channel.UNLIMITED).collect { s -> s.gyroscope?.let { recorder.motion(s.timestampNs / 1000, it.x, it.y, it.z) } }
        }
        motion.start()
    }, onFailure = { error, _ -> Log.w("HeadMotion", "no motion: ${error.description}") })
}
