package dev.slimevr.unit

import com.jme3.math.FastMath
import dev.slimevr.tracking.processor.HumanPoseManager
import dev.slimevr.tracking.processor.config.SkeletonConfigToggles
import dev.slimevr.tracking.processor.skeleton.TapDetection
import io.github.axisangles.ktmath.Quaternion
import io.github.axisangles.ktmath.Vector3
import org.junit.jupiter.api.Test

/** A double tap on the chest while the head turns */
class TapDetectionTests {

	/** When the tap completes (s), the head turning at 90 deg/s until [turnUntil] */
	private fun completedAt(turnUntil: Float, modCorrections: Boolean = true): List<Float> {
		val trackers = TestTrackerSet()
		val hpm = HumanPoseManager(trackers.allL)
		if (!modCorrections) hpm.setToggle(SkeletonConfigToggles.CORRECT_CONSTRAINTS, false)
		val completed = mutableListOf<Float>()
		val start = System.nanoTime()
		var time = 0f
		val taps = TapDetection(hpm.skeleton, trackers.chest, 1, 2, waitUntilCalm = true) { completed.add(time) }
		while (time < 2f) {
			time = (System.nanoTime() - start) / 1e9f
			trackers.head.setRotation(Quaternion.rotationAroundYAxis(90f * FastMath.DEG_TO_RAD * minOf(time, turnUntil)))
			val tapping = time in 0.3f..0.33f || time in 0.5f..0.53f
			trackers.chest.setAcceleration(Vector3(0f, 0f, if (tapping) 15f else 0f))
			taps.update()
			Thread.sleep(2)
		}
		return completed
	}

	@Test
	fun waitsForTheHeadToStop() {
		val still = completedAt(0f)
		assert(still.size == 1 && still[0] in 0.6f..0.8f) { "Head still: $still" }
		val turning = completedAt(0.9f)
		assert(turning.size == 1 && turning[0] in 1f..1.2f) { "Head turning until 0.9 s: $turning" }
		// Never lost: 0.8 s at most
		val always = completedAt(2f)
		assert(always.size == 1 && always[0] in 1.25f..1.45f) { "Head always turning: $always" }
	}

	@Test
	fun officialBehaviorWithoutTheModCorrections() {
		val completed = completedAt(2f, modCorrections = false)
		assert(completed.size == 1 && completed[0] in 0.5f..0.6f) { "OG mode: $completed" }
	}
}
