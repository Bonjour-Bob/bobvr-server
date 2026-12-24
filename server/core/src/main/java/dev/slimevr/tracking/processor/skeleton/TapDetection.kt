package dev.slimevr.tracking.processor.skeleton

import dev.slimevr.tracking.trackers.Tracker
import io.github.axisangles.ktmath.Quaternion
import java.util.*

// class that monitors the acceleration of the waist, hip, chest or upper chest trackers to detect taps
// and use this to trigger a variety of resets (if your wondering why no single tap class exists, it's because
// to many false positives)
class TapDetection(
	val skeleton: HumanSkeleton,
	val trackerToWatch: Tracker,
	// The maximum number of trackers that can accelerate faster than ALLOWED_BODY_ACCEL
	// before tap detection will deactivate
	val maxAllowedMovingTrackers: Int,
	val tapToComplete: Int,
	// SlimeVR Mod: complete once the head and the tapped tracker stopped turning
	val waitUntilCalm: Boolean = false,
	val onTapCompleted: () -> Unit,
) {

	private val accelList = LinkedList<FloatArray>()
	private val tapTimestamps = LinkedList<Float>()
	private var timeWindowNS = 0.3f * tapToComplete * NS_CONVERTER
	private var waitForLowAccel = false

	// SlimeVR Mod: taps done, waiting for calm since this time
	private var tappedAt: Float? = null
	private var calmSince = 0f
	private var calmPose = emptyList<Quaternion>()

	// reset the lists for detecting taps
	fun reset() {
		tapTimestamps.clear()
		accelList.clear()
		waitForLowAccel = false
	}

	// main function for tap detection
	fun update() {
		// SlimeVR Mod: counted from the start of the program. A float only has 7
		// digits: with the raw clock, on a PC left on for a week, the times were
		// 67 ms apart and the taps were merged or missed.
		val time = (System.nanoTime() - START_NS).toFloat()

		tappedAt?.let {
			if (isCalm(time) || time - it > MAX_CALM_WAIT_NS) {
				tappedAt = null
				onTapCompleted()
			}
			return
		}

		// get the acceleration of the tracker and add it to the list
		accelList.add(floatArrayOf(trackerToWatch.getAcceleration().len(), time))

		// remove old values from the list (if they are too old)
		while (time - accelList.first()[1] > CLUMP_TIME_NS) {
			accelList.removeFirst()
		}

		// check for a tap
		val accelDelta = accelDelta
		if (accelDelta > NEEDED_ACCEL_DELTA && !waitForLowAccel) {
			// after a tap is added to the list, a lower acceleration
			// is needed before another tap can be added
			tapTimestamps.add(time)
			waitForLowAccel = true
		}

		// if waiting for low accel
		if (maxAccel < ALLOWED_BODY_ACCEL) {
			waitForLowAccel = false
		}

		// remove old taps from the list (if they are too old)
		if (!tapTimestamps.isEmpty()) {
			while (time - tapTimestamps.first() > timeWindowNS) {
				tapTimestamps.removeFirst()
				if (tapTimestamps.isEmpty()) return
			}
		}

		// if we have no taps within the timeframe or
		// if the user is moving their body too much, reset the tap detector
		if (!isUserStatic(trackerToWatch)) {
			reset()
			return
		}

		if (tapTimestamps.size >= tapToComplete) {
			reset()
			if (waitUntilCalm && skeleton.modCorrections) {
				tappedAt = time
				calmPose = emptyList()
			} else {
				onTapCompleted()
			}
		}
	}

	/**
	 * SlimeVR Mod: a reset right after the tap read the body while the head or the
	 * chest was still turning. In real logs 1 repeated double tap in 4 was
	 * correcting the torso by 3 to 47 deg.
	 */
	private fun isCalm(time: Float): Boolean {
		val pose = listOfNotNull(skeleton.headTracker, trackerToWatch).map { it.getRotation() }
		if (pose.size != calmPose.size || pose.zip(calmPose).any { (now, then) -> now.angleToR(then) > CALM_ANGLE }) {
			calmPose = pose
			calmSince = time
		}
		return time - calmSince > CALM_TIME_NS
	}

	private val accelDelta: Float
		get() {
			var max = -999.9f
			var min = 999.9f
			for (`val` in accelList) {
				if (`val`[0] > max) max = `val`[0]
				if (`val`[0] < min) min = `val`[0]
			}
			return max - min
		}

	private val maxAccel: Float
		get() {
			var max = 0.0f
			for (`val` in accelList) {
				if (`val`[0] > max) {
					max = `val`[0]
				}
			}
			return max
		}

	// returns true if the user is not imparting more than allowedBodyAccel of
	// force on any of the torso or upper leg trackers (this sadly implies that
	// you need two or more trackers for this feature to be reliable)
	private fun isUserStatic(trackerToExclude: Tracker): Boolean {
		val trackersToCheck = arrayOf(
			skeleton.upperChestTracker,
			skeleton.chestTracker,
			skeleton.hipTracker,
			skeleton.waistTracker,
			skeleton.leftUpperLegTracker,
			skeleton.rightUpperLegTracker,
			skeleton.leftFootTracker,
			skeleton.rightFootTracker,
		)
		val numMovingTrackers = trackersToCheck.count {
			it != null && it != trackerToExclude && it.getAcceleration().lenSq() > ALLOWED_BODY_ACCEL_SQUARED
		}
		return numMovingTrackers < maxAllowedMovingTrackers
	}

	companion object {
		// hyperparameters
		private const val NS_CONVERTER = 1.0e9f
		private const val NEEDED_ACCEL_DELTA = 6.0f
		private const val ALLOWED_BODY_ACCEL = 2.5f
		private const val ALLOWED_BODY_ACCEL_SQUARED = ALLOWED_BODY_ACCEL * ALLOWED_BODY_ACCEL
		private const val CLUMP_TIME_NS = 0.06f * NS_CONVERTER

		// SlimeVR Mod: see isCalm (the yaw reset delay comes after)
		private const val CALM_ANGLE = 0.05f // rad (~3 deg)
		private const val CALM_TIME_NS = 0.15f * NS_CONVERTER
		private const val MAX_CALM_WAIT_NS = 0.8f * NS_CONVERTER
		private val START_NS = System.nanoTime()
	}
}
