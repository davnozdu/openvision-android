package com.davnozdu.openvision

import android.app.Activity
import android.os.Bundle
import android.util.Log

/** A headset asks the phone for its voice assistant («Hey Headphones, assistant», or a held button): it is Raya. Nothing is shown. */
class HeadsetAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("HeadsetAssist", "asked for by the headset")
        Callee.OCHKI.call(this)
        finish()
    }
}
