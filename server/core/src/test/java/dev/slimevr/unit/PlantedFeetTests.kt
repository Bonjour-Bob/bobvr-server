package dev.slimevr.unit

import com.jme3.math.FastMath
import dev.slimevr.config.LegTweaksConfig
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

	/** The left thigh read 7 deg too bent, before and after a new calibration */
	@Test
	fun kneesStayLevelAfterAFullReset() {
		val trackers = TestTrackerSet()
		val feet = listOf(trackers.mkTrack(7, TrackerPosition.LEFT_FOOT), trackers.mkTrack(8, TrackerPosition.RIGHT_FOOT))
		val hpm = HumanPoseManager(trackers.allL + feet)
		val thighLength = hpm.skeleton.leftUpperLegBone.length
		val shinLength = hpm.skeleton.leftLowerLegBone.length
		val (left, right) = listOf(TrackerRole.LEFT_KNEE, TrackerRole.RIGHT_KNEE).map { hpm.getComputedTracker(it) }

		// Knee height gap after squatting for some time, right after a full reset
		fun kneeGapAfter(seconds: Float): Float {
			(trackers.allL + feet).forEach { it.setRotation(Quaternion.IDENTITY) }
			trackers.head.position = Vector3(0f, 1.6f, 0f)
			hpm.resetTrackersFull("Unit Test")
			hpm.update()
			val thigh = 50f * FastMath.DEG_TO_RAD
			val shin = asin(sin(thigh) * thighLength / shinLength)
			trackers.head.position = Vector3(0f, 1.6f - thighLength * (1f - cos(thigh)) - shinLength * (1f - cos(shin)), 0f)
			trackers.leftThigh.setRotation(Quaternion.rotationAroundXAxis(-(thigh + 7f * FastMath.DEG_TO_RAD)))
			trackers.rightThigh.setRotation(Quaternion.rotationAroundXAxis(-thigh))
			trackers.leftCalf.setRotation(Quaternion.rotationAroundXAxis(shin))
			trackers.rightCalf.setRotation(Quaternion.rotationAroundXAxis(shin))
			val start = System.nanoTime()
			while (System.nanoTime() - start < seconds * 1e9f) {
				hpm.update()
				Thread.sleep(8)
			}
			return abs(left.position.y - right.position.y)
		}
		val first = kneeGapAfter(0.05f)
		kneeGapAfter(6f)
		val again = kneeGapAfter(0.05f)
		assert(first > 0.03f) { "The test must start with uneven knees: $first m" }
		assert(again < 0.01f) { "Knees uneven again after a full reset: $again m" }
	}

	/** The body gliding slowly to the side, the foot trackers don't feel it */
	@Test
	fun correctionStrengthSetsHowFarAFootIsHeld() {
		fun held(strength: Float): Float {
			val trackers = TestTrackerSet()
			val feet = listOf(trackers.mkTrack(7, TrackerPosition.LEFT_FOOT), trackers.mkTrack(8, TrackerPosition.RIGHT_FOOT))
			val hpm = HumanPoseManager(trackers.allL + feet)
			hpm.skeleton.legTweaks.setConfig(LegTweaksConfig().apply { correctionStrength = strength })
			trackers.head.position = Vector3(0f, 1.6f, 0f)
			hpm.resetTrackersFull("Unit Test")
			hpm.update()
			val foot = hpm.getComputedTracker(TrackerRole.LEFT_FOOT)
			val from = foot.position.x
			var furthest = 0f
			val start = System.nanoTime()
			var time = 0f
			while (time < 4f) {
				time = (System.nanoTime() - start) / 1e9f
				val glide = 0.1f * (time - 0.5f).coerceAtLeast(0f)
				trackers.head.position = Vector3(glide, 1.6f, 0f)
				hpm.update()
				furthest = maxOf(furthest, from + glide - foot.position.x)
				Thread.sleep(8)
			}
			return furthest
		}
		val (low, normal, high) = listOf(0.1f, 0.2f, 1f).map { held(it) }
		assert(low in 0.06f..0.09f) { "10 %: held for $low m" }
		assert(normal in 0.13f..0.17f) { "20 %: held for $normal m" }
		assert(high in 0.27f..0.33f) { "100 %: held for $high m" }
	}

	/** Legs closed in 0.3 s, over 9.8 m/s2: it was taken for gravity, so for a still foot */
	@Test
	fun aFastFootIsNotHeldBack() {
		val trackers = TestTrackerSet()
		val feet = listOf(trackers.mkTrack(7, TrackerPosition.LEFT_FOOT), trackers.mkTrack(8, TrackerPosition.RIGHT_FOOT))
		val hpm = HumanPoseManager(trackers.allL + feet)
		val legLength = hpm.skeleton.leftUpperLegBone.length + hpm.skeleton.leftLowerLegBone.length
		trackers.head.position = Vector3(0f, 1.6f, 0f)
		hpm.resetTrackersFull("Unit Test")

		fun lean(time: Float): Float {
			val done = ((time - 1f) / 0.3f).coerceIn(0f, 1f)
			return 16f * FastMath.DEG_TO_RAD * (1f - done * done * (3f - 2f * done))
		}
		var heldBack = 0f
		val start = System.nanoTime()
		var time = 0f
		while (time < 2f) {
			time = (System.nanoTime() - start) / 1e9f
			val lean = lean(time)
			trackers.head.position = Vector3(0f, 1.6f - legLength * (1f - cos(lean)), 0f)
			// The default mounting is on the back of the leg: roll inverted
			for (tracker in listOf(trackers.leftThigh, trackers.leftCalf)) tracker.setRotation(Quaternion.rotationAroundZAxis(lean))
			for (tracker in listOf(trackers.rightThigh, trackers.rightCalf)) tracker.setRotation(Quaternion.rotationAroundZAxis(-lean))
			val step = 0.01f
			val accel = legLength * (sin(lean(time + step)) - 2f * sin(lean) + sin(lean(time - step))) / (step * step)
			feet[0].setAcceleration(Vector3(-accel, 0f, 0f))
			feet[1].setAcceleration(Vector3(accel, 0f, 0f))
			hpm.update()
			val real = hpm.skeleton.leftFootTrackerBone.getTailPosition().x
			if (time > 1f) heldBack = maxOf(heldBack, abs(hpm.getComputedTracker(TrackerRole.LEFT_FOOT).position.x - real))
			Thread.sleep(8)
		}
		assert(heldBack < 0.05f) { "The foot was held $heldBack m behind" }
	}
}
