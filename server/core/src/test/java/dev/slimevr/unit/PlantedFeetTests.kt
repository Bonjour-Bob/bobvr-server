package dev.slimevr.unit

import com.jme3.math.FastMath
import dev.slimevr.tracking.processor.HumanPoseManager
import dev.slimevr.tracking.trackers.TrackerPosition
import dev.slimevr.tracking.trackers.TrackerRole
import io.github.axisangles.ktmath.Quaternion
import io.github.axisangles.ktmath.Vector3
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * A body squatting then getting up fast, feet flat on the floor, with the left
 * thigh read 7 deg too bent when folded and the headset 50 ms ahead of the
 * trackers.
 */
class PlantedFeetTests {

	@Test
	fun feetStayOnTheFloorAndKneesLevel() {
		val trackers = TestTrackerSet()
		val feet = listOf(trackers.mkTrack(7, TrackerPosition.LEFT_FOOT), trackers.mkTrack(8, TrackerPosition.RIGHT_FOOT))
		val hpm = HumanPoseManager(trackers.allL + feet)
		val thighLength = hpm.skeleton.leftUpperLegBone.length
		val shinLength = hpm.skeleton.leftLowerLegBone.length
		val standing = Vector3(0f, 1.6f, 0f)
		trackers.head.position = standing
		hpm.resetTrackersFull("Unit Test")
		hpm.update()

		// Thigh bend (deg) over time, the feet stay under the hips
		fun bend(time: Float) = when {
			time < 0.3f -> 0f
			time < 1.3f -> 50f * (time - 0.3f)
			time < 6f -> 50f
			else -> 50f * (1f - (time - 6f) / 0.35f).coerceAtLeast(0f)
		} *
			FastMath.DEG_TO_RAD
		fun shin(thigh: Float) = asin(sin(thigh) * thighLength / shinLength)

		val computed = listOf(TrackerRole.LEFT_FOOT, TrackerRole.RIGHT_FOOT, TrackerRole.LEFT_KNEE, TrackerRole.RIGHT_KNEE).map { hpm.getComputedTracker(it) }
		var floor = 0f
		var highest = 0f
		var kneeGap = 1f
		val start = System.nanoTime()
		var time = 0f
		while (time < 7.3f) {
			time = (System.nanoTime() - start) / 1e9f
			val ahead = bend(time + 0.05f)
			val drop = thighLength * (1f - cos(ahead)) + shinLength * (1f - cos(shin(ahead)))
			trackers.head.position = standing - Vector3(0f, drop, 0f)

			// The default mounting is on the back of the leg: pitch inverted
			val thigh = bend(time)
			val wrong = 7f * FastMath.DEG_TO_RAD * sin(thigh)
			trackers.leftThigh.setRotation(Quaternion.rotationAroundXAxis(-(thigh + wrong)))
			trackers.rightThigh.setRotation(Quaternion.rotationAroundXAxis(-thigh))
			trackers.leftCalf.setRotation(Quaternion.rotationAroundXAxis(shin(thigh)))
			trackers.rightCalf.setRotation(Quaternion.rotationAroundXAxis(shin(thigh)))
			hpm.update()

			val (left, right, leftKnee, rightKnee) = computed.map { it.position.y }
			if (time < 0.2f) floor = right
			if (time > 5f && time < 5.9f) kneeGap = abs(leftKnee - rightKnee)
			if (time > 5.9f) highest = maxOf(highest, abs(left - floor), abs(right - floor))
			Thread.sleep(8)
		}
		assert(kneeGap < 0.01f) { "Knees not level in the squat: $kneeGap m" }
		assert(highest < 0.02f) { "A foot left the floor when getting up: $highest m" }
	}

	/** Turning around on the spot with steps too soft to be felt */
	@Test
	fun feetFollowAHalfTurn() {
		val trackers = TestTrackerSet()
		val feet = listOf(trackers.mkTrack(7, TrackerPosition.LEFT_FOOT), trackers.mkTrack(8, TrackerPosition.RIGHT_FOOT))
		val hpm = HumanPoseManager(trackers.allL + feet)
		trackers.head.position = Vector3(0f, 1.6f, 0f)
		hpm.resetTrackersFull("Unit Test")

		val (left, right) = listOf(TrackerRole.LEFT_FOOT, TrackerRole.RIGHT_FOOT).map { hpm.getComputedTracker(it) }
		val start = System.nanoTime()
		var time = 0f
		while (time < 4.5f) {
			time = (System.nanoTime() - start) / 1e9f
			val turn = Quaternion.rotationAroundYAxis(FastMath.PI * ((time - 0.5f) / 3f).coerceIn(0f, 1f))
			(trackers.allL + feet).forEach { it.setRotation(turn) }
			hpm.update()
			Thread.sleep(8)
		}
		// Facing back, the left foot is on the +X side
		val gap = left.position.x - right.position.x
		assert(gap > 0.18f) { "Feet stuck or crossed after a half turn: $gap m" }
	}
}
