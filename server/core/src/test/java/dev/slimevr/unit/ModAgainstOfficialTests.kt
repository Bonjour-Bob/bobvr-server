package dev.slimevr.unit

import com.jme3.math.FastMath
import dev.slimevr.tracking.processor.HumanPoseManager
import dev.slimevr.tracking.processor.config.SkeletonConfigToggles
import dev.slimevr.tracking.trackers.TrackerPosition
import dev.slimevr.tracking.trackers.TrackerRole
import io.github.axisangles.ktmath.Quaternion
import io.github.axisangles.ktmath.Vector3
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.atan2

/**
 * The same body, the same double tap, with the corrections of the mod and
 * without (official behavior): the mod must not turn or move the legs.
 */
class ModAgainstOfficialTests {

	/** Yaw, pitch (bottom of the limb forward) and lean to the left, in deg */
	private fun limb(yaw: Float, pitch: Float, left: Float = 0f) = Quaternion.rotationAroundYAxis(yaw * FastMath.DEG_TO_RAD) *
		Quaternion.rotationAroundZAxis(-left * FastMath.DEG_TO_RAD) *
		Quaternion.rotationAroundXAxis(pitch * FastMath.DEG_TO_RAD)

	/** Chest, hip, left thigh, shin and foot, right thigh, shin and foot */
	private fun pose(chest: Quaternion, hip: Quaternion, left: List<Quaternion>, right: List<Quaternion> = left) = listOf(chest, hip) + left + right

	private val up = Quaternion.IDENTITY
	private val lying = limb(0f, 90f)
	private val onSide = Quaternion.rotationAroundZAxis(FastMath.HALF_PI)
	private val straight = listOf(up, up, up)
	private val chair = listOf(limb(0f, 85f), limb(0f, -3f), up)

	private val poses = mapOf(
		"standing" to pose(up, up, straight),
		"feet apart" to pose(up, up, listOf(limb(0f, 0f, 14f), limb(0f, 0f, 14f), up), listOf(limb(0f, 0f, -14f), limb(0f, 0f, -14f), up)),
		"leaning forward" to pose(limb(0f, -60f), limb(0f, -35f), straight),
		"squatting" to pose(limb(0f, -25f), limb(0f, -25f), listOf(limb(0f, 95f), limb(0f, -45f), up)),
		"one knee up" to pose(up, up, listOf(limb(0f, 80f), limb(0f, -10f), up), straight),
		"heel up behind" to pose(up, up, straight, listOf(up, limb(0f, -100f), limb(0f, -80f))),
		"on a chair" to pose(up, up, chair),
		"slouched on a chair" to pose(limb(0f, -15f), limb(0f, 25f), chair),
		"leaning back on a chair" to pose(limb(0f, 30f), limb(0f, 45f), listOf(limb(0f, 75f), limb(0f, 15f), up)),
		"one foot forward on a chair" to pose(up, up, chair, listOf(limb(0f, 82f), limb(0f, 35f), limb(0f, 10f))),
		"kneeling" to pose(up, up, listOf(up, limb(0f, -88f), limb(0f, -165f))),
		"on the heels" to pose(up, up, listOf(limb(0f, 80f), limb(0f, -94f), limb(0f, -175f))),
		"legs out on the floor" to pose(up, limb(0f, 10f), listOf(limb(0f, 88f), limb(0f, 88f), limb(0f, 70f))),
		"on the back" to pose(lying, lying, listOf(lying, lying, limb(0f, 75f))),
		"on the back, knees up" to pose(lying, lying, listOf(limb(0f, 140f), limb(0f, 35f), up)),
		"half lying" to pose(limb(0f, 55f), limb(0f, 70f), listOf(lying, limb(0f, 85f), limb(0f, 70f))),
		"on the side" to pose(onSide, onSide, listOf(onSide, onSide, onSide)),
		"on the side, knees bent" to pose(onSide, onSide, listOf(onSide * limb(0f, 50f), onSide * limb(0f, -40f), onSide)),
	)

	/** How far each tracker is turned from the head: anyhow, or the legs a bit open */
	private val headings = mapOf(
		"anyhow" to List(8) { 34f * (it - 3.5f) },
		"legs open" to listOf(2f, -3f, 20f, 15f, 18f, -20f, -15f, -18f),
		"legs closed" to listOf(-2f, 3f, -12f, -8f, -10f, 12f, 8f, 10f),
	)

	private class Body(mod: Boolean) {
		private val set = TestTrackerSet()
		val trackers = listOf(set.chest, set.hip, set.leftThigh, set.leftCalf, set.mkTrack(7, TrackerPosition.LEFT_FOOT)) +
			listOf(set.rightThigh, set.rightCalf, set.mkTrack(8, TrackerPosition.RIGHT_FOOT))
		val hpm = HumanPoseManager(trackers + set.head)

		init {
			hpm.setToggle(SkeletonConfigToggles.CORRECT_CONSTRAINTS, mod)
			set.head.position = Vector3(0f, 1.6f, 0f)
			hpm.resetTrackersFull("Unit Test")
			hpm.update()
			// Recorded for Stay Aligned, a double tap must not care
			val config = hpm.skeleton.stayAlignedConfig
			for (recorded in listOf(config.standingRelaxedPose, config.sittingRelaxedPose, config.flatRelaxedPose)) {
				recorded.enabled = true
				recorded.upperLegAngleInDeg = 14f
				recorded.lowerLegAngleInDeg = 7f
				recorded.footAngleInDeg = 10f
			}
		}

		// The default mounting is on the back
		private val mount = Quaternion.rotationAroundYAxis(FastMath.PI)

		/** Each tracker turned by its own wrong heading, then a double tap */
		fun tapIn(pose: List<Quaternion>, headings: List<Float>) {
			set.head.setRotation(Quaternion.rotationAroundYAxis(HEAD_YAW))
			for ((i, tracker) in trackers.withIndex()) {
				val wrongHeading = Quaternion.rotationAroundYAxis(HEAD_YAW + headings[i] * FastMath.DEG_TO_RAD)
				tracker.setRotation(mount * wrongHeading * pose[i] * mount.inv())
			}
			hpm.update()
			hpm.resetTrackersYaw("Unit Test")
			repeat(40) {
				hpm.update()
				Thread.sleep(5)
			}
		}

		val legs
			get() = with(hpm.skeleton) { listOf(leftUpperLegBone, leftLowerLegBone, leftFootBone, rightUpperLegBone, rightLowerLegBone, rightFootBone) }
	}

	@Test
	fun theModKeepsTheLegsWhereTheOfficialVersionPutsThem() {
		val roles = listOf(TrackerRole.WAIST, TrackerRole.LEFT_KNEE, TrackerRole.RIGHT_KNEE, TrackerRole.LEFT_FOOT, TrackerRole.RIGHT_FOOT)
		for ((poseName, pose) in poses) {
			for ((heading, turns) in headings) {
				val name = "$poseName, $heading"
				val (official, mod) = listOf(false, true).map { Body(it).apply { tapIn(pose, turns) } }
				for ((a, b) in official.trackers zip mod.trackers) {
					val turned = a.getRotation().angleToR(b.getRotation()) * FastMath.RAD_TO_DEG
					assert(turned < 0.5f) { "$name: the double tap turned ${a.name} $turned deg away from the official one" }
				}
				for ((a, b) in official.legs zip mod.legs) {
					val turned = a.getGlobalRotation().angleToR(b.getGlobalRotation()) * FastMath.RAD_TO_DEG
					assert(turned < 5f) { "$name: ${a.boneType} turned by $turned deg" }
				}
				for (role in roles) {
					val moved = (official.hpm.getComputedTracker(role).position - mod.hpm.getComputedTracker(role).position).len()
					assert(moved < 0.08f) { "$name: $role moved by $moved m" }
				}
			}
		}
	}

	/** Not opened, not turned: both legs go where the head looks */
	@Test
	fun aDoubleTapPointsTheLegsStraightAhead() {
		for (name in listOf("on a chair", "slouched on a chair", "legs out on the floor", "on the back")) {
			for ((heading, turns) in headings) {
				val body = Body(true).apply { tapIn(poses.getValue(name), turns) }
				for (thigh in listOf(body.hpm.skeleton.leftUpperLegBone, body.hpm.skeleton.rightUpperLegBone)) {
					val along = thigh.getTailPosition() - thigh.getPosition()
					val yaw = atan2(-along.x, -along.z)
					assert(abs(yaw - HEAD_YAW) < 0.03f) { "$name, $heading: ${thigh.boneType} points at $yaw rad, the head at $HEAD_YAW" }
				}
			}
		}
	}

	companion object {
		private const val HEAD_YAW = 0.5f
	}
}
