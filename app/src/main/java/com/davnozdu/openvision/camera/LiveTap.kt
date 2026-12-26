package com.davnozdu.openvision.camera

/** Gets the video and the sound on their way into a file, both on the phone's clock. Must not wait: the camera would wait with it. */
interface LiveTap {
    /** [config]: VPS, SPS and PPS that hold for the frame. */
    fun video(data: ByteArray, timeUs: Long, key: Boolean, config: ByteArray)
    /** One AAC packet; [config]: its AudioSpecificConfig. */
    fun sound(data: ByteArray, timeUs: Long, config: ByteArray)
}
