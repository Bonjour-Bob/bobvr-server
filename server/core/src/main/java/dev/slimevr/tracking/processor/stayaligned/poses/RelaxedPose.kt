package dev.slimevr.tracking.processor.stayaligned.poses

import dev.slimevr.config.StayAlignedConfig
import dev.slimevr.math.Angle
import dev.slimevr.tracking.processor.skeleton.HumanSkeleton
import dev.slimevr.tracking.processor.stayaligned.StayAlignedDefaults
import dev.slimevr.tracking.processor.stayaligned.adjust.TrackerYaw.trackerYaw
import dev.slimevr.tracking.trackers.Tracker
import kotlin.math.max

class RelaxedPose(
	val upperLeg: Angle,
	val lowerLeg: Angle,
	val foot: Angle,
) {
	override fun toString(): String = "upperLeg=$upperLeg lowerLeg=$lowerLeg foot=$foot"

	companion object {

		val ZERO = RelaxedPose(Angle.ZERO, Angle.ZERO, Angle.ZERO)

		/**
		 * Gets the relaxed angles for a particular pose. May provide defaults if the
		 * angles aren't configured for the pose.
		 */
		fun forPose(
			playerPose: PlayerPose,
			config: StayAlignedConfig,
			modCorrections: Boolean,
		) = when (playerPose) {
			PlayerPose.STANDING -> {
				val poseConfig = config.standingRelaxedPose
				if (poseConfig.enabled) {
					RelaxedPose(
						Angle.ofDeg(poseConfig.upperLegAngleInDeg),
						Angle.ofDeg(poseConfig.lowerLegAngleInDeg),
						naturalFoot(poseConfig.footAngleInDeg, modCorrections),
					)
				} else {
					null
				}
			}

			PlayerPose.SITTING_IN_CHAIR -> {
				val poseConfig = config.sittingRelaxedPose
				if (poseConfig.enabled) {
					RelaxedPose(
						Angle.ofDeg(poseConfig.upperLegAngleInDeg),
						Angle.ofDeg(poseConfig.lowerLegAngleInDeg),
						naturalFoot(poseConfig.footAngleInDeg, modCorrections),
					)
				} else {
					null
				}
			}

			PlayerPose.SITTING_ON_GROUND,
			PlayerPose.LYING_ON_BACK,
			-> {
				// SlimeVR Mod: lying in bed has its own pose once recorded
				val poseConfig = if (modCorrections && playerPose == PlayerPose.LYING_ON_BACK && config.lyingRelaxedPose.enabled) {
					config.lyingRelaxedPose
				} else {
					config.flatRelaxedPose
				}
				if (poseConfig.enabled) {
					RelaxedPose(
						Angle.ofDeg(poseConfig.upperLegAngleInDeg),
						Angle.ofDeg(poseConfig.lowerLegAngleInDeg),
						Angle.ofDeg(poseConfig.footAngleInDeg),
					)
				} else {
					null
				}
			}

			PlayerPose.KNEELING ->
				StayAlignedDefaults.RELAXED_POSE_KNEELING

			else ->
				null
		}

		/**
		 * SlimeVR Mod: the pose is recorded right after a full reset, so the feet
		 * are always about straight in it. Pulled there, feet really turned out
		 * end up turned in and going through each other.
		 */
		private fun naturalFoot(recordedDeg: Float, modCorrections: Boolean): Angle = Angle.ofDeg(if (modCorrections) max(recordedDeg, 10f) else recordedDeg)

		/**
		 * Gets the relaxed angles from the trackers.
		 */
		fun fromTrackers(humanSkeleton: HumanSkeleton): RelaxedPose {
			val halfAngleBetween = { left: Tracker, right: Tracker ->
				(trackerYaw(left) - trackerYaw(right)) * 0.5f
			}

			var upperLegAngle = Angle.ZERO
			humanSkeleton.leftUpperLegTracker?.let { left ->
				humanSkeleton.rightUpperLegTracker?.let { right ->
					upperLegAngle = halfAngleBetween(left, right)
				}
			}

			var lowerLegAngle = Angle.ZERO
			humanSkeleton.leftLowerLegTracker?.let { left ->
				humanSkeleton.rightLowerLegTracker?.let { right ->
					lowerLegAngle = halfAngleBetween(left, right)
				}
			}

			var footAngle = Angle.ZERO
			humanSkeleton.leftFootTracker?.let { left ->
				humanSkeleton.rightFootTracker?.let { right ->
					footAngle = halfAngleBetween(left, right)
				}
			}

			return RelaxedPose(upperLegAngle, lowerLegAngle, footAngle)
		}
	}
}
