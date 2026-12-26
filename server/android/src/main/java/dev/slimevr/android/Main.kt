@file:JvmName("Main")

package dev.slimevr.android

import android.content.Context
import android.net.wifi.WifiManager
import androidx.appcompat.app.AppCompatActivity
import dev.slimevr.Keybinding
import dev.slimevr.VRServer
import dev.slimevr.android.serial.AndroidSerialHandler
import dev.slimevr.android.tracking.trackers.hid.AndroidHIDManager
import dev.slimevr.config.ConfigManager
import dev.slimevr.tracking.trackers.Tracker
import io.eiren.util.logging.LogManager
import java.io.File
import kotlin.concurrent.thread
import kotlin.system.exitProcess

lateinit var vrServer: VRServer
	private set

// BOBvr: true as soon as the start is asked. vrServer itself is only set a moment
// later, and Android can recreate the window meanwhile: a second server then
// fought over the same ports and closed the app
var vrServerStarted = false
	private set

fun startVRServer(activity: AppCompatActivity) {
	vrServerStarted = true
	thread(start = true, name = "Main VRServer Thread") {
		try {
			LogManager.initialize(activity.filesDir)
		} catch (e1: java.lang.Exception) {
			e1.printStackTrace()
		}

		try {
			val configFile = File(activity.filesDir, "vrconfig.yml")
			val firstLaunch = !configFile.exists()
			val configManager = ConfigManager(configFile.absolutePath)
			configManager.loadConfig()
			// BOBvr: without a PC, OSC is the only way to VRChat, so it starts on
			if (firstLaunch) configManager.vrConfig.vrcOSC.enabled = true

			vrServer = VRServer(
				configManager = configManager,
				serialHandlerProvider = { _ -> AndroidSerialHandler(activity) },
				acquireMulticastLock = {
					val wifi = activity.getSystemService(Context.WIFI_SERVICE) as WifiManager
					val lock = wifi.createMulticastLock("slimevr-jmdns-multicast-lock")
					lock.setReferenceCounted(true)
					lock.acquire()
				},
			)
			vrServer.start()

			// Start service for USB HID trackers
			val androidHidManager = AndroidHIDManager(
				"Sensors HID service",
				{ tracker: Tracker -> vrServer.registerTracker(tracker) },
				activity,
			)
			androidHidManager.start()

			Keybinding(vrServer)
			vrServer.join()
			LogManager.closeLogger()
			exitProcess(0)
		} catch (e: Throwable) {
			e.printStackTrace()
			exitProcess(1)
		}
	}
}
