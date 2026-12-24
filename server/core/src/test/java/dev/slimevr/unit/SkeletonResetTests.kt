package dev.slimevr.unit

import com.jme3.math.FastMath
import dev.slimevr.tracking.processor.HumanPoseManager
import dev.slimevr.tracking.trackers.TrackerPosition
import dev.slimevr.unit.TrackerTestUtils.assertAnglesApproxEqual
import dev.slimevr.unit.TrackerTestUtils.quatApproxEqual
import io.github.axisangles.ktmath.EulerAngles
import io.github.axisangles.ktmath.EulerOrder
import io.github.axisangles.ktmath.Quaternion
import io.github.axisangles.ktmath.Vector3
import org.junit.jupiter.api.Test
import kotlin.math.atan2

class SkeletonResetTests {

	val resetSource = "Unit Test"

	@Test
	fun testSkeletonFullReset() {
		val trackers = TestTrackerSet()

		// Initialize skeleton and everything
		val hpm = HumanPoseManager(trackers.allL)

		val headRot1 = EulerAngles(EulerOrder.YZX, 0f, FastMath.HALF_PI, FastMath.QUARTER_PI).toQuaternion()
		val expectRot1 = EulerAngles(EulerOrder.YZX, 0f, FastMath.HALF_PI, 0f).toQuaternion()

		// Randomize tracker orientations, these should be zeroed and matched to the
		// headset yaw by full reset
		for ((i, tracker) in trackers.set.withIndex()) {
			tracker.setRotation(TrackerTestUtils.testRotFromIndex(i))
		}
		trackers.head.setRotation(headRot1)
		hpm.resetTrackersFull(resetSource)

		for (tracker in trackers.set) {
			val actual = tracker.getRotation()
			assert(quatApproxEqual(expectRot1, actual)) {
				"\"${tracker.name}\" did not reset to the reference rotation. Expected <$expectRot1>, actual <$actual>."
			}
		}
	}

	@Test
	fun testSkeletonYawReset() {
		val trackers = TestTrackerSet()

		// Initialize skeleton and everything
		val hpm = HumanPoseManager(trackers.allL)

		// Randomize full tracker orientations, these should match the headset yaw but
		// retain orientation otherwise
		for ((i, tracker) in trackers.set.withIndex()) {
			// Offset index so it's different from last reset
			tracker.setRotation(TrackerTestUtils.testRotFromIndex(i))
		}
		trackers.head.setRotation(Quaternion.IDENTITY)
		hpm.resetTrackersYaw(resetSource)

		for (tracker in trackers.set) {
			val yaw = TrackerTestUtils.yaw(tracker.getRotation())
			assertAnglesApproxEqual(0f, yaw, "\"${tracker.name}\" did not reset to the reference rotation.")
		}
	}

	@Test
	fun testSittingYawResetKeepsRecordedSpread() {
		val trackers = TestTrackerSet()
		val hpm = HumanPoseManager(trackers.allL)
		hpm.resetTrackersFull(resetSource)
		hpm.skeleton.stayAlignedConfig.sittingRelaxedPose.apply {
			enabled = true
			upperLegAngleInDeg = 9f
			lowerLegAngleInDeg = -4f
		}

		// On a chair, every tracker turned by a different amount, torso included
		for ((i, tracker) in trackers.set.withIndex()) {
			val thigh = tracker == trackers.leftThigh || tracker == trackers.rightThigh
			// Negative: the default mounting is on the back of the leg
			val pitch = if (thigh) -FastMath.HALF_PI else 0f
			tracker.setRotation(EulerAngles(EulerOrder.YZX, pitch, 1f + 0.4f * i, 0f).toQuaternion())
		}
		val headYaw = 0.5f
		trackers.head.setRotation(EulerAngles(EulerOrder.YZX, 0f, headYaw, 0f).toQuaternion())
		hpm.resetTrackersYaw(resetSource)

		val expected = mapOf(
			trackers.chest to 0f,
			trackers.hip to 0f,
			trackers.leftThigh to 9f,
			trackers.rightThigh to -9f,
			// Never turned in
			trackers.leftCalf to 0f,
			trackers.rightCalf to 0f,
		)
		for ((tracker, deg) in expected) {
			val yaw = tracker.getRotation().toEulerAngles(EulerOrder.YZX).y
			assertAnglesApproxEqual(headYaw + deg * FastMath.DEG_TO_RAD, yaw, "\"${tracker.name}\" has the wrong yaw.")
		}
	}

	@Test
	fun testStandingYawResetKeepsNaturalToeOut() {
		val trackers = TestTrackerSet()
		val hpm = HumanPoseManager(trackers.allL)
		hpm.resetTrackersFull(resetSource)

		// Left thigh turned out 20 deg, left shin out way too far, right thigh out
		// 5 deg, right shin turned in
		val yaws = mapOf(trackers.leftThigh to 20f, trackers.leftCalf to 70f, trackers.rightThigh to -5f, trackers.rightCalf to 12f)
		for ((tracker, deg) in yaws) {
			tracker.setRotation(EulerAngles(EulerOrder.YZX, 0f, deg * FastMath.DEG_TO_RAD, 0f).toQuaternion())
		}
		hpm.resetTrackersYaw(resetSource)

		val expected = mapOf(trackers.leftThigh to 20f, trackers.leftCalf to 0f, trackers.rightThigh to -5f, trackers.rightCalf to 0f)
		for ((tracker, deg) in expected) {
			val yaw = tracker.getRotation().toEulerAngles(EulerOrder.YZX).y
			assertAnglesApproxEqual(deg * FastMath.DEG_TO_RAD, yaw, "\"${tracker.name}\" has the wrong yaw.")
		}
	}

	@Test
	fun testLyingYawResetIgnoresTurnedHead() {
		// Lying back (pitch), rolled around the line of the body, then yaw
		fun lying(yaw: Float, pitch: Float, roll: Float) = Quaternion.rotationAroundYAxis(yaw * FastMath.DEG_TO_RAD) *
			Quaternion.rotationAroundXAxis(pitch * FastMath.DEG_TO_RAD) *
			Quaternion.rotationAroundYAxis(roll * FastMath.DEG_TO_RAD)

		// On the back, partly raised and rolled, then on the side
		for (roll in listOf(0f, 25f, 90f)) {
			val trackers = TestTrackerSet()
			val hpm = HumanPoseManager(trackers.allL)
			hpm.resetTrackersFull(resetSource)

			// The default mounting is on the back: pitch and roll seen from there
			val mount = Quaternion.rotationAroundYAxis(FastMath.PI)
			val body = { yaw: Float, pitch: Float -> mount * lying(yaw, pitch, roll) * mount.inv() }
			trackers.head.setRotation(lying(20f, 70f, 40f))
			trackers.chest.setRotation(body(50f, 65f))
			trackers.hip.setRotation(body(-15f, 80f))
			for (leg in listOf(trackers.leftThigh, trackers.leftCalf, trackers.rightThigh, trackers.rightCalf)) leg.setRotation(body(35f, 88f))
			hpm.resetTrackersYaw(resetSource)

			for (tracker in listOf(trackers.chest, trackers.hip)) {
				val top = tracker.getRotation().sandwich(Vector3.POS_Y)
				assertAnglesApproxEqual(20f * FastMath.DEG_TO_RAD, atan2(top.x, top.z), "\"${tracker.name}\" askew, rolled $roll deg.")
			}
			if (roll == 0f) {
				val yaw = trackers.leftThigh.getRotation().toEulerAngles(EulerOrder.YZX).y
				assertAnglesApproxEqual(20f * FastMath.DEG_TO_RAD, yaw, "Leg askew.")
			}
		}
	}

	@Test
	fun testStandingYawResetOpensLegs() {
		val trackers = TestTrackerSet()
		val hpm = HumanPoseManager(trackers.allL)
		trackers.head.position = Vector3(0f, 1.6f, 0f)
		hpm.resetTrackersFull(resetSource)
		hpm.update()
		val feetGap = {
			hpm.update()
			hpm.skeleton.rightFootBone.getPosition().x - hpm.skeleton.leftFootBone.getPosition().x
		}
		val wide = feetGap()

		// Both legs leaning in by 8 deg
		val lean = Quaternion.rotationAroundZAxis(8f * FastMath.DEG_TO_RAD)
		val toRight = if (lean.sandwich(-Vector3.POS_Y).x > 0f) lean else lean.inv()
		// The default mounting is on the back of the leg: roll inverted
		for (tracker in listOf(trackers.leftThigh, trackers.leftCalf)) tracker.setRotation(toRight.inv())
		for (tracker in listOf(trackers.rightThigh, trackers.rightCalf)) tracker.setRotation(toRight)
		val closed = feetGap()
		assert(closed < wide - 0.1f) { "Legs should lean in: $closed m instead of $wide m" }
		hpm.resetTrackersYaw(resetSource)
		val opened = feetGap()
		assert(opened > 0.24f && opened < 0.28f) { "Feet $opened m apart after the reset, $closed m before" }
	}

	@Test
	fun testSkeletonMountReset() {
		val trackers = TestTrackerSet()

		// Initialize skeleton and everything
		val hpm = HumanPoseManager(trackers.allL)

		// Just a bunch of random mounting orientations
		val expected = arrayOf(
			Pair(trackers.chest, Quaternion.SLIMEVR.FRONT),
			Pair(trackers.hip, Quaternion.SLIMEVR.RIGHT),
			Pair(trackers.leftThigh, Quaternion.SLIMEVR.BACK),
			Pair(trackers.leftCalf, Quaternion.SLIMEVR.LEFT),
			Pair(trackers.rightThigh, Quaternion.SLIMEVR.FRONT),
			Pair(trackers.rightCalf, Quaternion.SLIMEVR.RIGHT),
		)
		// Rotate the tracker to fit the expected mounting orientation
		for ((tracker, mountRot) in expected) {
			tracker.setRotation(mkTrackMount(mountRot))
		}
		// Then perform a mounting reset
		hpm.resetTrackersMounting(resetSource)

		for ((tracker, mountRot) in expected) {
			// Some mounting needs to be inverted (when in a specific pose)
			// TODO: Make this less hardcoded, accept alternative poses
			val expectedMounting = when (tracker.trackerPosition) {
				TrackerPosition.CHEST,
				TrackerPosition.HIP,
				TrackerPosition.LEFT_LOWER_LEG,
				TrackerPosition.RIGHT_LOWER_LEG,
				-> mountRot * Quaternion.SLIMEVR.FRONT

				TrackerPosition.LEFT_UPPER_LEG,
				TrackerPosition.RIGHT_UPPER_LEG,
				-> mountRot

				else -> mountRot
			}
			val actualMounting = tracker.resetsHandler.mountRotFix

			// Make sure yaw matches
			val expectedY = TrackerTestUtils.yaw(expectedMounting)
			val actualY = TrackerTestUtils.yaw(actualMounting)
			assertAnglesApproxEqual(expectedY, actualY, "\"${tracker.name}\" did not reset to the reference rotation.")

			// X and Z components should be zero for mounting
			assert(FastMath.isApproxZero(actualMounting.x)) {
				"\"${tracker.name}\" did not reset to the reference rotation. Expected <0.0>, actual <${actualMounting.x}>."
			}
			assert(FastMath.isApproxZero(actualMounting.z)) {
				"\"${tracker.name}\" did not reset to the reference rotation. Expected <0.0>, actual <${actualMounting.z}>."
			}
		}
	}

	fun mkTrackMount(rot: Quaternion): Quaternion = rot * TrackerTestUtils.frontRot / rot
}
