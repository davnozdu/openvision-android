package com.davnozdu.openvision.camera

import android.util.Log
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.session.DeviceSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.reflect.InvocationTargetException

/** Holds the Wi-Fi Direct link to the glasses while something big comes over it: for a photo the SDK itself asks for Bluetooth only
 * (docs/wifi-direct.md). Closed at once after that, to spare the battery. */
internal class WifiLink private constructor(private val lease: Any) : AutoCloseable {
    override fun close() {
        try { Class.forName(SUBSCRIPTION).getMethod("dispose").invoke(lease) } catch (e: ReflectiveOperationException) { Log.w(TAG, "link not released", e) }
    }

    companion object {
        private const val TAG = "WifiLink"
        private const val INNER = "\$fbandroid_java_com_meta_wearable_dat_core_core"
        private const val SUBSCRIPTION = "com.meta.wearable.acdc.sdk.api.Subscription"
        private const val DEVICE = "com.meta.wearable.acdc.sdk.api.LinkedDevice"
        private const val HIGH = 2
        private const val ATTRIBUTION = 1
        private const val WAIT_MS = 10_000L

        /** null when there is no such link: then everything goes on over Bluetooth. */
        suspend fun open(session: DeviceSession): WifiLink? {
            if (!GlassesCamera.wifi) return null
            var link: WifiLink? = null
            try {
                val identifier = session.javaClass.getMethod("getDevice$INNER").invoke(session)!!
                val manager = Wearables.javaClass.getMethod("getDeviceManager$INNER").invoke(Wearables)!!
                val device = manager.javaClass.methods.first { it.name == "getLinkedDevice" && it.parameterCount == 1 }.invoke(manager, identifier) ?: return null
                val api = Class.forName(DEVICE)
                val state = api.getMethod("getState")
                val told: (Any?) -> Unit = { Log.i(TAG, "lease $it") }
                val lease = api.methods.first { it.name == "createLinkLease" && it.parameterCount == 3 }.invoke(device, HIGH, ATTRIBUTION, told)!!
                val opened = WifiLink(lease).also { link = it }
                val up = withTimeoutOrNull(WAIT_MS) { while (state.invoke(device).toString() != "HIGH") delay(50); true } == true
                if (up) return opened
                Log.w(TAG, "no Wi-Fi link, state ${state.invoke(device)}")
            } catch (e: CancellationException) { link?.close(); throw e
            } catch (e: ReflectiveOperationException) { Log.w(TAG, "the SDK has changed", (e as? InvocationTargetException)?.targetException ?: e)
            } catch (e: NoSuchElementException) { Log.w(TAG, "the SDK has changed", e) }
            link?.close()
            return null
        }
    }
}
