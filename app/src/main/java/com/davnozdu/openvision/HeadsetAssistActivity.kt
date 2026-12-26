package com.davnozdu.openvision

import android.app.Activity
import android.os.Bundle
import android.util.Log

/** A headset asks the phone for its voice assistant («Hey Headphones, assistant», or a held button): it is Raya. The same when she is
 * chosen as the assistant of the phone. Nothing is shown. */
class HeadsetAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("HeadsetAssist", "asked for: ${intent?.action}")
        Callee.OCHKI.call(this)
        finish()
    }
}
