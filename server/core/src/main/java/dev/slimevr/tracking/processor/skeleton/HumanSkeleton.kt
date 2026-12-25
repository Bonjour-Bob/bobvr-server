package dev.slimevr.tracking.processor.skeleton

import dev.slimevr.VRServer
import dev.slimevr.config.LegTweaksConfig
import dev.slimevr.config.MountingMethods
import dev.slimevr.config.StayAlignedConfig
import dev.slimevr.filtering.QuaternionMovingAverage
import dev.slimevr.math.Angle
import dev.slimevr.tracking.processor.Bone
import dev.slimevr.tracking.processor.BoneType
import dev.slimevr.tracking.processor.Constraint
import dev.slimevr.tracking.processor.Constraint.Companion.ConstraintType
import dev.slimevr.tracking.processor.HumanPoseManager
import dev.slimevr.tracking.processor.config.SkeletonConfigToggles
import dev.slimevr.tracking.processor.config.SkeletonConfigValues
import dev.slimevr.tracking.processor.stayaligned.StayAligned
import dev.slimevr.tracking.processor.stayaligned.adjust.TrackerYaw.trackerYaw
import dev.slimevr.tracking.processor.stayaligned.poses.PlayerPose
import dev.slimevr.tracking.processor.stayaligned.poses.RelaxedPose
import dev.slimevr.tracking.processor.stayaligned.trackers.TrackerSkeleton
import dev.slimevr.tracking.trackers.Tracker
import dev.slimevr.tracking.trackers.TrackerPosition
import dev.slimevr.tracking.trackers.TrackerRole
import dev.slimevr.tracking.trackers.TrackerUtils
import dev.slimevr.tracking.trackers.TrackerUtils.getFirstAvailableTracker
import dev.slimevr.tracking.trackers.TrackerUtils.getTrackerForSkeleton
import dev.slimevr.tracking.trackers.udp.TrackerDataType
import dev.slimevr.util.ann.VRServerThread
import io.eiren.util.ann.ThreadSafe
import io.eiren.util.collections.FastList
import io.eiren.util.logging.LogManager
import io.github.axisangles.ktmath.Quaternion
import io.github.axisangles.ktmath.Quaternion.Companion.I
import io.github.axisangles.ktmath.Quaternion.Companion.IDENTITY
import io.github.axisangles.ktmath.Quaternion.Companion.fromTo
import io.github.axisangles.ktmath.Vector3
import io.github.axisangles.ktmath.Vector3.Companion.NEG_Y
import io.github.axisangles.ktmath.Vector3.Companion.NULL
import io.github.axisangles.ktmath.Vector3.Companion.POS_Y
import solarxr_protocol.datatypes.BodyPart
import java.lang.IllegalArgumentException
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.properties.Delegates

// SlimeVR Mod: see levelKnees and levelLyingLegs
private const val KNEE_LEVEL_MAX = 0.14f // rad (~8 deg) on each thigh
private const val KNEE_LEVEL_TIME = 1.5f // s
private const val KNEE_LEVEL_MAX_FEET_GAP = 0.1f // m
private const val KNEE_LEVEL_MAX_HIP_ROLL = 0.26f // hips rolled ~15 deg: half on the side, feet not on a floor
private const val LYING_LEG_RAISED_START = 0.2f // leg raised more than ~12 deg: on purpose
private const val LYING_LEG_RAISED_FULL = 0.35f // ~20 deg

// SlimeVR Mod: legs kept turned out and apart by a yaw reset, see naturalLegYaw
// and measureStance
private const val LEG_TURNED_OUT_MAX = 35f // deg
private const val TORSO_ALIGNED_MAX = 45f // deg
private const val LYING_MAX_UP = 0.7f // top of the head and torso under ~45 deg up
private const val LYING_ON_SIDE_MAX = 0.5f // facing under ~30 deg up or down
private const val STANCE_MIN_GAP = 0.26f // m between the ankles
private const val STANCE_SPREAD_MAX = 0.17f // rad (~10 deg)

// SlimeVR Mod: how much the hip joints (and so the knees) follow the pelvis
private const val PELVIS_TILT_ON_LEGS = 0.3f // part of the pelvis tilt / sway
private const val PELVIS_TWIST_FROM_LEGS = 0.7f // heading taken from the thighs
private const val PELVIS_UPRIGHT_MIN = 0.5f // cos 60 deg: lying or legs raised, not used
private const val PELVIS_UPRIGHT_FULL = 0.87f // cos 30 deg: upright, fully used

// SlimeVR Mod: the pelvis corrections (hip joints taking only part of the
// pelvis tilt, sitting on the heels fix) fade out sooner, so half lying
// or reclined the body stays straight instead of bending at the hips
private const val PELVIS_LEANING_MAX = 0.77f // cos 40 deg: tilted more, not used
private const val PELVIS_LEANING_FULL = 0.91f // cos 25 deg: tilted less, fully used

// SlimeVR Mod: when sitting, part of the back's tilt is removed so a slightly
// slouched back doesn't look folded in two
private const val SITTING_BACK_STRAIGHTEN = 0.6f
private const val SITTING_SLOUCH_MAX = 0.35f // rad (~20 deg): more than twice this is a real lean

// SlimeVR Mod: where a bent elbow points (chest frame), arms from the controllers
private const val ELBOW_OUTWARD = 0.5f
private const val ELBOW_BACKWARD = 0.5f

// SlimeVR Mod: shin estimate without shin trackers
private const val SHIN_LIFT_MARGIN = 0.2f // knee higher than shin + 20%: foot lifted
private const val SHIN_FLAT_MIN = 0.7f // foot tilted more than ~45 deg: follow the foot
private const val SITTING_THIGH_START = 0.7f // thighs more upright: standing
private const val SITTING_THIGH_FULL = 0.3f // thighs close to flat: sitting
private const val SITTING_PELVIS_LYING = 0.77f // pelvis tilted 40 deg or more: reclined or lying
private const val SITTING_PELVIS_UPRIGHT = 0.91f // pelvis tilted under 25 deg

// SlimeVR Mod: sitting on the heels (thigh and shin trackers)
private const val HEELS_SHIN_FLAT_START = 0.6f // shin flatter than this (height part) starts counting
private const val HEELS_SHIN_FLAT_FULL = 0.35f
private const val HEELS_SHIN_BACK_START = 0.3f // shin pointing backward
private const val HEELS_SHIN_BACK_FULL = 0.6f
private const val HEELS_THIGH_FORWARD_START = 0.3f // thigh pointing forward
private const val HEELS_THIGH_FORWARD_FULL = 0.6f
private const val HEELS_MAX_SPREAD = 0.5f // rad (~30 deg) away from straight ahead / straight back
private const val HEELS_THIGH_MAX_UP = 0f // the knee is never higher than the hip
private const val HEELS_THIGH_UP_START = 0.25f // knee clearly above the hip (~15 deg): not on the heels
private const val HEELS_THIGH_UP_FULL = 0.5f // (~30 deg): knees raised in bed, never corrected
private const val HEELS_SHIN_MAX_TILT = 0.12f // shin about flat on the floor (~7 deg)

class HumanSkeleton(
	val humanPoseManager: HumanPoseManager,
) {
	// Upper body bones
	val headBone = Bone(BoneType.HEAD, Constraint(ConstraintType.COMPLETE))
	val neckBone = Bone(BoneType.NECK, Constraint(ConstraintType.COMPLETE))
	val upperChestBone = Bone(BoneType.UPPER_CHEST, Constraint(ConstraintType.TWIST_SWING, 90f, 120f))
	val chestBone = Bone(BoneType.CHEST, Constraint(ConstraintType.TWIST_SWING, 60f, 120f))
	val waistBone = Bone(BoneType.WAIST, Constraint(ConstraintType.TWIST_SWING, 60f, 120f))
	val hipBone = Bone(BoneType.HIP, Constraint(ConstraintType.TWIST_SWING, 60f, 120f))

	// Lower body bones
	// SlimeVR Mod: looser than upstream (0, 15) so the hip joints can follow the
	// pelvis only partly (see legsHipRotation)
	val leftHipBone = Bone(BoneType.LEFT_HIP, Constraint(ConstraintType.TWIST_SWING, 45f, 45f))
	val rightHipBone = Bone(BoneType.RIGHT_HIP, Constraint(ConstraintType.TWIST_SWING, 45f, 45f))
	val leftUpperLegBone = Bone(BoneType.LEFT_UPPER_LEG, Constraint(ConstraintType.TWIST_SWING, 120f, 180f))
	val rightUpperLegBone = Bone(BoneType.RIGHT_UPPER_LEG, Constraint(ConstraintType.TWIST_SWING, 120f, 180f))
	val leftLowerLegBone = Bone(BoneType.LEFT_LOWER_LEG, Constraint(ConstraintType.LOOSE_HINGE, 180f, 0f, 50f))
	val rightLowerLegBone = Bone(BoneType.RIGHT_LOWER_LEG, Constraint(ConstraintType.LOOSE_HINGE, 180f, 0f, 50f))
	val leftFootBone = Bone(BoneType.LEFT_FOOT, Constraint(ConstraintType.TWIST_SWING, 60f, 60f))
	val rightFootBone = Bone(BoneType.RIGHT_FOOT, Constraint(ConstraintType.TWIST_SWING, 60f, 60f))

	// Arm bones
	val leftUpperShoulderBone = Bone(BoneType.LEFT_UPPER_SHOULDER, Constraint(ConstraintType.COMPLETE))
	val rightUpperShoulderBone = Bone(BoneType.RIGHT_UPPER_SHOULDER, Constraint(ConstraintType.COMPLETE))
	val leftShoulderBone = Bone(BoneType.LEFT_SHOULDER, Constraint(ConstraintType.TWIST_SWING, 0f, 30f))
	val rightShoulderBone = Bone(BoneType.RIGHT_SHOULDER, Constraint(ConstraintType.TWIST_SWING, 0f, 30f))
	val leftUpperArmBone = Bone(BoneType.LEFT_UPPER_ARM, Constraint(ConstraintType.TWIST_SWING, 120f, 180f))
	val rightUpperArmBone = Bone(BoneType.RIGHT_UPPER_ARM, Constraint(ConstraintType.TWIST_SWING, 120f, 180f))
	val leftLowerArmBone = Bone(BoneType.LEFT_LOWER_ARM, Constraint(ConstraintType.LOOSE_HINGE, 0f, -180f, 40f))
	val rightLowerArmBone = Bone(BoneType.RIGHT_LOWER_ARM, Constraint(ConstraintType.LOOSE_HINGE, 0f, -180f, 40f))
	val leftHandBone = Bone(BoneType.LEFT_HAND, Constraint(ConstraintType.TWIST_SWING, 120f, 120f))
	val rightHandBone = Bone(BoneType.RIGHT_HAND, Constraint(ConstraintType.TWIST_SWING, 120f, 120f))

	// Finger bones
	val leftThumbMetacarpalBone = Bone(BoneType.LEFT_THUMB_METACARPAL, Constraint(ConstraintType.COMPLETE))
	val leftThumbProximalBone = Bone(BoneType.LEFT_THUMB_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val leftThumbDistalBone = Bone(BoneType.LEFT_THUMB_DISTAL, Constraint(ConstraintType.COMPLETE))
	val leftIndexProximalBone = Bone(BoneType.LEFT_INDEX_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val leftIndexIntermediateBone = Bone(BoneType.LEFT_INDEX_INTERMEDIATE, Constraint(ConstraintType.COMPLETE))
	val leftIndexDistalBone = Bone(BoneType.LEFT_INDEX_DISTAL, Constraint(ConstraintType.COMPLETE))
	val leftMiddleProximalBone = Bone(BoneType.LEFT_MIDDLE_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val leftMiddleIntermediateBone = Bone(BoneType.LEFT_MIDDLE_INTERMEDIATE, Constraint(ConstraintType.COMPLETE))
	val leftMiddleDistalBone = Bone(BoneType.LEFT_MIDDLE_DISTAL, Constraint(ConstraintType.COMPLETE))
	val leftRingProximalBone = Bone(BoneType.LEFT_RING_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val leftRingIntermediateBone = Bone(BoneType.LEFT_RING_INTERMEDIATE, Constraint(ConstraintType.COMPLETE))
	val leftRingDistalBone = Bone(BoneType.LEFT_RING_DISTAL, Constraint(ConstraintType.COMPLETE))
	val leftLittleProximalBone = Bone(BoneType.LEFT_LITTLE_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val leftLittleIntermediateBone = Bone(BoneType.LEFT_LITTLE_INTERMEDIATE, Constraint(ConstraintType.COMPLETE))
	val leftLittleDistalBone = Bone(BoneType.LEFT_LITTLE_DISTAL, Constraint(ConstraintType.COMPLETE))
	val rightThumbMetacarpalBone = Bone(BoneType.RIGHT_THUMB_METACARPAL, Constraint(ConstraintType.COMPLETE))
	val rightThumbProximalBone = Bone(BoneType.RIGHT_THUMB_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val rightThumbDistalBone = Bone(BoneType.RIGHT_THUMB_DISTAL, Constraint(ConstraintType.COMPLETE))
	val rightIndexProximalBone = Bone(BoneType.RIGHT_INDEX_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val rightIndexIntermediateBone = Bone(BoneType.RIGHT_INDEX_INTERMEDIATE, Constraint(ConstraintType.COMPLETE))
	val rightIndexDistalBone = Bone(BoneType.RIGHT_INDEX_DISTAL, Constraint(ConstraintType.COMPLETE))
	val rightMiddleProximalBone = Bone(BoneType.RIGHT_MIDDLE_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val rightMiddleIntermediateBone = Bone(BoneType.RIGHT_MIDDLE_INTERMEDIATE, Constraint(ConstraintType.COMPLETE))
	val rightMiddleDistalBone = Bone(BoneType.RIGHT_MIDDLE_DISTAL, Constraint(ConstraintType.COMPLETE))
	val rightRingProximalBone = Bone(BoneType.RIGHT_RING_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val rightRingIntermediateBone = Bone(BoneType.RIGHT_RING_INTERMEDIATE, Constraint(ConstraintType.COMPLETE))
	val rightRingDistalBone = Bone(BoneType.RIGHT_RING_DISTAL, Constraint(ConstraintType.COMPLETE))
	val rightLittleProximalBone = Bone(BoneType.RIGHT_LITTLE_PROXIMAL, Constraint(ConstraintType.COMPLETE))
	val rightLittleIntermediateBone = Bone(BoneType.RIGHT_LITTLE_INTERMEDIATE, Constraint(ConstraintType.COMPLETE))
	val rightLittleDistalBone = Bone(BoneType.RIGHT_LITTLE_DISTAL, Constraint(ConstraintType.COMPLETE))

	// Tracker bones
	val headTrackerBone = Bone(BoneType.HEAD_TRACKER, Constraint(ConstraintType.COMPLETE))
	val chestTrackerBone = Bone(BoneType.CHEST_TRACKER, Constraint(ConstraintType.COMPLETE))
	val hipTrackerBone = Bone(BoneType.HIP_TRACKER, Constraint(ConstraintType.COMPLETE))
	val leftKneeTrackerBone = Bone(BoneType.LEFT_KNEE_TRACKER, Constraint(ConstraintType.COMPLETE))
	val rightKneeTrackerBone = Bone(BoneType.RIGHT_KNEE_TRACKER, Constraint(ConstraintType.COMPLETE))
	val leftFootTrackerBone = Bone(BoneType.LEFT_FOOT_TRACKER, Constraint(ConstraintType.COMPLETE))
	val rightFootTrackerBone = Bone(BoneType.RIGHT_FOOT_TRACKER, Constraint(ConstraintType.COMPLETE))
	val leftElbowTrackerBone = Bone(BoneType.LEFT_ELBOW_TRACKER, Constraint(ConstraintType.COMPLETE))
	val rightElbowTrackerBone = Bone(BoneType.RIGHT_ELBOW_TRACKER, Constraint(ConstraintType.COMPLETE))
	val leftHandTrackerBone = Bone(BoneType.LEFT_HAND_TRACKER, Constraint(ConstraintType.COMPLETE))
	val rightHandTrackerBone = Bone(BoneType.RIGHT_HAND_TRACKER, Constraint(ConstraintType.COMPLETE))

	// Buffers
	var hasSpineTracker = false
	var hasKneeTrackers = false
	var hasLeftArmTracker = false
	var hasRightArmTracker = false
	var hasLeftFingerTracker = false
	var hasRightFingerTracker = false

	// Input trackers
	var headTracker: Tracker? by Delegates.observable(null) { _, old, new ->
		if (old == new) return@observable

		humanPoseManager.checkTrackersRequiringReset()
	}
	var neckTracker: Tracker? = null
	var upperChestTracker: Tracker? = null
	var chestTracker: Tracker? = null
	var waistTracker: Tracker? = null
	var hipTracker: Tracker? = null
	var leftUpperLegTracker: Tracker? = null
	var leftLowerLegTracker: Tracker? = null
	var leftFootTracker: Tracker? = null
	var rightUpperLegTracker: Tracker? = null
	var rightLowerLegTracker: Tracker? = null
	var rightFootTracker: Tracker? = null
	var leftLowerArmTracker: Tracker? = null
	var rightLowerArmTracker: Tracker? = null
	var leftUpperArmTracker: Tracker? = null
	var rightUpperArmTracker: Tracker? = null
	var leftHandTracker: Tracker? = null
	var rightHandTracker: Tracker? = null
	var leftShoulderTracker: Tracker? = null
	var rightShoulderTracker: Tracker? = null
	var leftThumbMetacarpalTracker: Tracker? = null
	var leftThumbProximalTracker: Tracker? = null
	var leftThumbDistalTracker: Tracker? = null
	var leftIndexProximalTracker: Tracker? = null
	var leftIndexIntermediateTracker: Tracker? = null
	var leftIndexDistalTracker: Tracker? = null
	var leftMiddleProximalTracker: Tracker? = null
	var leftMiddleIntermediateTracker: Tracker? = null
	var leftMiddleDistalTracker: Tracker? = null
	var leftRingProximalTracker: Tracker? = null
	var leftRingIntermediateTracker: Tracker? = null
	var leftRingDistalTracker: Tracker? = null
	var leftLittleProximalTracker: Tracker? = null
	var leftLittleIntermediateTracker: Tracker? = null
	var leftLittleDistalTracker: Tracker? = null
	var rightThumbMetacarpalTracker: Tracker? = null
	var rightThumbProximalTracker: Tracker? = null
	var rightThumbDistalTracker: Tracker? = null
	var rightIndexProximalTracker: Tracker? = null
	var rightIndexIntermediateTracker: Tracker? = null
	var rightIndexDistalTracker: Tracker? = null
	var rightMiddleProximalTracker: Tracker? = null
	var rightMiddleIntermediateTracker: Tracker? = null
	var rightMiddleDistalTracker: Tracker? = null
	var rightRingProximalTracker: Tracker? = null
	var rightRingIntermediateTracker: Tracker? = null
	var rightRingDistalTracker: Tracker? = null
	var rightLittleProximalTracker: Tracker? = null
	var rightLittleIntermediateTracker: Tracker? = null
	var rightLittleDistalTracker: Tracker? = null

	// Output trackers
	var computedHeadTracker: Tracker? = null
	var computedChestTracker: Tracker? = null
	var computedHipTracker: Tracker? = null
	var computedLeftKneeTracker: Tracker? = null
	var computedLeftFootTracker: Tracker? = null
	var computedRightKneeTracker: Tracker? = null
	var computedRightFootTracker: Tracker? = null
	var computedLeftElbowTracker: Tracker? = null
	var computedRightElbowTracker: Tracker? = null
	var computedLeftHandTracker: Tracker? = null
	var computedRightHandTracker: Tracker? = null

	// Toggles
	private var extendedSpineModel = false
	private var extendedPelvisModel = false
	private var extendedKneeModel = false
	private var forceArmsFromHMD = true
	private var enforceConstraints = true
	private var correctConstraints = true

	/**
	 * SlimeVR Mod: the mod's body corrections are on. Turned off by the
	 * "Origine" profile to get exactly the official SlimeVR behavior. It uses
	 * the "correct constraints" toggle, which the official server doesn't use
	 * at the moment (see updatePose) and which has no switch in the GUI.
	 */
	val modCorrections: Boolean
		get() = correctConstraints

	// Ratios
	private var waistFromChestHipAveraging = 0f
	private var waistFromChestLegsAveraging = 0f
	private var hipFromChestLegsAveraging = 0f
	private var hipFromWaistLegsAveraging = 0f
	private var hipLegsAveraging = 0f

	// SlimeVR Mod: floor height for the shin estimate (no shin trackers)
	private var shinFloorY: Float? = null
	private var shinFloorCalibrateFrames = 0

	private var kneeTrackerAnkleAveraging = 0f
	private var kneeAnkleAveraging = 0f

	// Others
	private var pauseTracking = false // Pauses skeleton tracking if true, resumes skeleton tracking if false

	// Modules
	var legTweaks = LegTweaks(this)
	var tapDetectionManager: TapDetectionManager? = null
	var localizer = Localizer(this)
	var ikSolver = IKSolver(headBone)
	var userHeightCalibration: UserHeightCalibration? = null

	// Stay Aligned
	var trackerSkeleton = TrackerSkeleton(this)
	var stayAlignedConfig = StayAlignedConfig()

	// Constructors
	init {
		assembleSkeleton()
		setComputedTrackers(humanPoseManager.computedTrackers)
	}

	constructor(
		humanPoseManager: HumanPoseManager,
		server: VRServer,
	) : this(humanPoseManager) {
		setTrackersFromList(server.allTrackers)
		tapDetectionManager = TapDetectionManager(
			server,
			this,
			humanPoseManager,
		)
		userHeightCalibration = UserHeightCalibration(server, humanPoseManager)
		legTweaksConfig = server.configManager.vrConfig.legTweaks
		legTweaks.setConfig(legTweaksConfig)
		localizer.setEnabled(humanPoseManager.getToggle(SkeletonConfigToggles.SELF_LOCALIZATION))
		stayAlignedConfig = server.configManager.vrConfig.stayAlignedConfig
	}

	constructor(
		humanPoseManager: HumanPoseManager,
		trackers: List<Tracker>?,
	) : this(humanPoseManager) {
		var trackersList = trackers
		if (trackersList == null) {
			trackersList = FastList(0)
		}
		setTrackersFromList(trackersList)
	}

	/**
	 * Assembles the whole skeleton
	 */
	@ThreadSafe
	fun assembleSkeleton() {
		// Assemble upper skeleton (head to hip)
		headBone.attachChild(neckBone)
		neckBone.attachChild(upperChestBone)
		upperChestBone.attachChild(chestBone)
		chestBone.attachChild(waistBone)
		waistBone.attachChild(hipBone)

		// Assemble lower skeleton (hip to feet)
		hipBone.attachChild(leftHipBone)
		hipBone.attachChild(rightHipBone)
		leftHipBone.attachChild(leftUpperLegBone)
		rightHipBone.attachChild(rightUpperLegBone)
		leftUpperLegBone.attachChild(leftLowerLegBone)
		rightUpperLegBone.attachChild(rightLowerLegBone)
		leftLowerLegBone.attachChild(leftFootBone)
		rightLowerLegBone.attachChild(rightFootBone)

		// Attach tracker bones for tracker offsets
		neckBone.attachChild(headTrackerBone)
		upperChestBone.attachChild(chestTrackerBone)
		hipBone.attachChild(hipTrackerBone)
		leftUpperLegBone.attachChild(leftKneeTrackerBone)
		rightUpperLegBone.attachChild(rightKneeTrackerBone)
		leftFootBone.attachChild(leftFootTrackerBone)
		rightFootBone.attachChild(rightFootTrackerBone)

		// Attach arms
		assembleSkeletonArms(false)
	}

	/**
	 * Dynamically assembles the arms of the skeleton
	 *
	 * @param reset disassemble before reassembling
	 */
	@ThreadSafe
	fun assembleSkeletonArms(reset: Boolean) {
		if (reset) {
			for (bone in allArmBones) {
				bone.detachWithChildren()
			}
		}

		// Shoulders
		neckBone.attachChild(leftUpperShoulderBone)
		neckBone.attachChild(rightUpperShoulderBone)
		leftUpperShoulderBone.attachChild(leftShoulderBone)
		rightUpperShoulderBone.attachChild(rightShoulderBone)

		// Upper arm
		leftShoulderBone.attachChild(leftUpperArmBone)
		rightShoulderBone.attachChild(rightUpperArmBone)

		// Lower arm and hand
		if (isTrackingLeftArmFromController) {
			leftHandTrackerBone.attachChild(leftHandBone)
			leftHandBone.attachChild(leftLowerArmBone)
			leftLowerArmBone.attachChild(leftElbowTrackerBone)
		} else {
			leftUpperArmBone.attachChild(leftLowerArmBone)
			leftUpperArmBone.attachChild(leftElbowTrackerBone)
			leftLowerArmBone.attachChild(leftHandBone)
			leftHandBone.attachChild(leftHandTrackerBone)
		}
		if (isTrackingRightArmFromController) {
			rightHandTrackerBone.attachChild(rightHandBone)
			rightHandBone.attachChild(rightLowerArmBone)
			rightLowerArmBone.attachChild(rightElbowTrackerBone)
		} else {
			rightUpperArmBone.attachChild(rightLowerArmBone)
			rightUpperArmBone.attachChild(rightElbowTrackerBone)
			rightLowerArmBone.attachChild(rightHandBone)
			rightHandBone.attachChild(rightHandTrackerBone)
		}

		// Fingers
		leftHandBone.attachChild(leftThumbMetacarpalBone)
		leftThumbMetacarpalBone.attachChild(leftThumbProximalBone)
		leftThumbProximalBone.attachChild(leftThumbDistalBone)
		leftHandBone.attachChild(leftIndexProximalBone)
		leftIndexProximalBone.attachChild(leftIndexIntermediateBone)
		leftIndexIntermediateBone.attachChild(leftIndexDistalBone)
		leftHandBone.attachChild(leftMiddleProximalBone)
		leftMiddleProximalBone.attachChild(leftMiddleIntermediateBone)
		leftMiddleIntermediateBone.attachChild(leftMiddleDistalBone)
		leftHandBone.attachChild(leftRingProximalBone)
		leftRingProximalBone.attachChild(leftRingIntermediateBone)
		leftRingIntermediateBone.attachChild(leftRingDistalBone)
		leftHandBone.attachChild(leftLittleProximalBone)
		leftLittleProximalBone.attachChild(leftLittleIntermediateBone)
		leftLittleIntermediateBone.attachChild(leftLittleDistalBone)
		rightHandBone.attachChild(rightThumbMetacarpalBone)
		rightThumbMetacarpalBone.attachChild(rightThumbProximalBone)
		rightThumbProximalBone.attachChild(rightThumbDistalBone)
		rightHandBone.attachChild(rightIndexProximalBone)
		rightIndexProximalBone.attachChild(rightIndexIntermediateBone)
		rightIndexIntermediateBone.attachChild(rightIndexDistalBone)
		rightHandBone.attachChild(rightMiddleProximalBone)
		rightMiddleProximalBone.attachChild(rightMiddleIntermediateBone)
		rightMiddleIntermediateBone.attachChild(rightMiddleDistalBone)
		rightHandBone.attachChild(rightRingProximalBone)
		rightRingProximalBone.attachChild(rightRingIntermediateBone)
		rightRingIntermediateBone.attachChild(rightRingDistalBone)
		rightHandBone.attachChild(rightLittleProximalBone)
		rightLittleProximalBone.attachChild(rightLittleIntermediateBone)
		rightLittleIntermediateBone.attachChild(rightLittleDistalBone)
	}

	/**
	 * Set input trackers from a list
	 */
	fun setTrackersFromList(trackers: List<Tracker>) {
		// Head
		headTracker = getTrackerForSkeleton(trackers, TrackerPosition.HEAD)
		neckTracker = getTrackerForSkeleton(trackers, TrackerPosition.NECK)

		// Spine
		upperChestTracker = getTrackerForSkeleton(trackers, TrackerPosition.UPPER_CHEST)
		chestTracker = getTrackerForSkeleton(trackers, TrackerPosition.CHEST)
		waistTracker = getTrackerForSkeleton(trackers, TrackerPosition.WAIST)
		hipTracker = getTrackerForSkeleton(trackers, TrackerPosition.HIP)

		// Legs
		leftUpperLegTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_UPPER_LEG)
		leftLowerLegTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_LOWER_LEG)
		leftFootTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_FOOT)
		rightUpperLegTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_UPPER_LEG)
		rightLowerLegTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_LOWER_LEG)
		rightFootTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_FOOT)

		// Arms
		leftLowerArmTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_LOWER_ARM)
		rightLowerArmTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_LOWER_ARM)
		leftUpperArmTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_UPPER_ARM)
		rightUpperArmTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_UPPER_ARM)
		leftHandTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_HAND)
		rightHandTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_HAND)
		leftShoulderTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_SHOULDER)
		rightShoulderTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_SHOULDER)

		// Fingers
		leftThumbMetacarpalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_THUMB_METACARPAL)
		leftThumbProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_THUMB_PROXIMAL)
		leftThumbDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_THUMB_DISTAL)
		leftIndexProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_INDEX_PROXIMAL)
		leftIndexIntermediateTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_INDEX_INTERMEDIATE)
		leftIndexDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_INDEX_DISTAL)
		leftMiddleProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_MIDDLE_PROXIMAL)
		leftMiddleIntermediateTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_MIDDLE_INTERMEDIATE)
		leftMiddleDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_MIDDLE_DISTAL)
		leftRingProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_RING_PROXIMAL)
		leftRingIntermediateTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_RING_INTERMEDIATE)
		leftRingDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_RING_DISTAL)
		leftLittleProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_LITTLE_PROXIMAL)
		leftLittleIntermediateTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_LITTLE_INTERMEDIATE)
		leftLittleDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.LEFT_LITTLE_DISTAL)
		rightThumbMetacarpalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_THUMB_METACARPAL)
		rightThumbProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_THUMB_PROXIMAL)
		rightThumbDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_THUMB_DISTAL)
		rightIndexProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_INDEX_PROXIMAL)
		rightIndexIntermediateTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_INDEX_INTERMEDIATE)
		rightIndexDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_INDEX_DISTAL)
		rightMiddleProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_MIDDLE_PROXIMAL)
		rightMiddleIntermediateTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_MIDDLE_INTERMEDIATE)
		rightMiddleDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_MIDDLE_DISTAL)
		rightRingProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_RING_PROXIMAL)
		rightRingIntermediateTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_RING_INTERMEDIATE)
		rightRingDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_RING_DISTAL)
		rightLittleProximalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_LITTLE_PROXIMAL)
		rightLittleIntermediateTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_LITTLE_INTERMEDIATE)
		rightLittleDistalTracker = getTrackerForSkeleton(trackers, TrackerPosition.RIGHT_LITTLE_DISTAL)

		// Check for specific conditions and cache them
		hasSpineTracker = upperChestTracker != null || chestTracker != null || waistTracker != null || hipTracker != null
		hasKneeTrackers = leftUpperLegTracker != null && rightUpperLegTracker != null
		hasLeftArmTracker = leftLowerArmTracker != null || leftUpperArmTracker != null
		hasRightArmTracker = rightLowerArmTracker != null || rightUpperArmTracker != null
		hasLeftFingerTracker = leftThumbMetacarpalTracker != null ||
			leftThumbProximalTracker != null ||
			leftThumbDistalTracker != null ||
			leftIndexProximalTracker != null ||
			leftIndexIntermediateTracker != null ||
			leftIndexDistalTracker != null ||
			leftMiddleProximalTracker != null ||
			leftMiddleIntermediateTracker != null ||
			leftMiddleDistalTracker != null ||
			leftRingProximalTracker != null ||
			leftRingIntermediateTracker != null ||
			leftRingDistalTracker != null ||
			leftLittleProximalTracker != null ||
			leftLittleIntermediateTracker != null ||
			leftLittleDistalTracker != null
		hasRightFingerTracker = rightThumbMetacarpalTracker != null ||
			rightThumbProximalTracker != null ||
			rightThumbDistalTracker != null ||
			rightIndexProximalTracker != null ||
			rightIndexIntermediateTracker != null ||
			rightIndexDistalTracker != null ||
			rightMiddleProximalTracker != null ||
			rightMiddleIntermediateTracker != null ||
			rightMiddleDistalTracker != null ||
			rightRingProximalTracker != null ||
			rightRingIntermediateTracker != null ||
			rightRingDistalTracker != null ||
			rightLittleProximalTracker != null ||
			rightLittleIntermediateTracker != null ||
			rightLittleDistalTracker != null

		// Rebuilds the arm skeleton nodes attachments
		assembleSkeletonArms(true)

		// Refresh all skeleton node offsets based on new trackers
		humanPoseManager.updateNodeOffsetsInSkeleton()

		// Update tap detection's trackers
		tapDetectionManager?.refresh()

		userHeightCalibration?.checkTrackers()

		// Rebuild Ik Solver
		ikSolver.buildChains(trackers)

		// Update bones tracker field
		refreshBoneTracker()

		// Update tracker skeleton
		trackerSkeleton = TrackerSkeleton(this)
	}

	/**
	 * Set computed trackers from list
	 */
	private fun setComputedTrackers(trackers: List<Tracker>) {
		for (t in trackers) {
			setComputedTracker(t)
		}
	}

	/**
	 * Set computed tracker
	 */
	private fun setComputedTracker(tracker: Tracker) {
		when (tracker.trackerPosition) {
			TrackerPosition.HEAD -> computedHeadTracker = tracker
			TrackerPosition.UPPER_CHEST -> computedChestTracker = tracker
			TrackerPosition.HIP -> computedHipTracker = tracker
			TrackerPosition.LEFT_UPPER_LEG -> computedLeftKneeTracker = tracker
			TrackerPosition.LEFT_FOOT -> computedLeftFootTracker = tracker
			TrackerPosition.RIGHT_UPPER_LEG -> computedRightKneeTracker = tracker
			TrackerPosition.RIGHT_FOOT -> computedRightFootTracker = tracker
			TrackerPosition.LEFT_UPPER_ARM -> computedLeftElbowTracker = tracker
			TrackerPosition.RIGHT_UPPER_ARM -> computedRightElbowTracker = tracker
			TrackerPosition.LEFT_HAND -> computedLeftHandTracker = tracker
			TrackerPosition.RIGHT_HAND -> computedRightHandTracker = tracker
			else -> {}
		}
	}

	/**
	 * Get output tracker from TrackerRole
	 */
	fun getComputedTracker(trackerRole: TrackerRole): Tracker = when (trackerRole) {
		TrackerRole.HEAD -> computedHeadTracker!!
		TrackerRole.CHEST -> computedChestTracker!!
		TrackerRole.WAIST -> computedHipTracker!!
		TrackerRole.LEFT_KNEE -> computedLeftKneeTracker!!
		TrackerRole.LEFT_FOOT -> computedLeftFootTracker!!
		TrackerRole.RIGHT_KNEE -> computedRightKneeTracker!!
		TrackerRole.RIGHT_FOOT -> computedRightFootTracker!!
		TrackerRole.LEFT_ELBOW -> computedLeftElbowTracker!!
		TrackerRole.RIGHT_ELBOW -> computedRightElbowTracker!!
		TrackerRole.LEFT_HAND -> computedLeftHandTracker!!
		TrackerRole.RIGHT_HAND -> computedRightHandTracker!!
		else -> throw IllegalArgumentException("Unsupported computed tracker's TrackerRole in HumanSkeleton")
	}

	/**
	 * Updates the pose from tracker positions
	 */
	@VRServerThread
	fun updatePose() {
		tapDetectionManager?.update()
		userHeightCalibration?.tick()

		StayAligned.adjustNextTracker(trackerSkeleton, stayAlignedConfig)

		updateTransforms()
		updateBones()
		if (modCorrections && humanPoseManager.server != null) logSitting()
		if (enforceConstraints) {
			// TODO re-enable toggling correctConstraints once
			// https://github.com/SlimeVR/SlimeVR-Server/issues/1297 is solved
			headBone.updateWithConstraints(false)
		}
		// SlimeVR Mod: arms from the controllers bend at the elbow
		if (modCorrections && !pauseTracking) {
			if (isTrackingLeftArmFromController && leftUpperArmTracker == null && leftLowerArmTracker == null) {
				bendArmFromController(leftUpperArmBone, leftLowerArmBone, leftElbowTrackerBone, leftHandTrackerBone, -1f)
			}
			if (isTrackingRightArmFromController && rightUpperArmTracker == null && rightLowerArmTracker == null) {
				bendArmFromController(rightUpperArmBone, rightLowerArmBone, rightElbowTrackerBone, rightHandTrackerBone, 1f)
			}
		}
		updateComputedTrackers()

		// Don't run post-processing if the tracking is paused
		if (pauseTracking) return

		legTweaks.tweakLegs()
		if (modCorrections && legTweaks.feetPlanted) learnKneeLevel()
		localizer.update()

		// SlimeVR Mod: never send a broken pose to SteamVR
		keepComputedTrackersValid()
	}

	/**
	 * Refresh the attachedTracker field in each bone
	 */
	private fun refreshBoneTracker() {
		for (bone in allHumanBones) {
			bone.attachedTracker = getTrackerForBone(bone.boneType)
		}
	}

	/**
	 * Update all the bones by updating the roots
	 */
	@ThreadSafe
	fun updateBones() {
		headBone.update()
		if (isTrackingLeftArmFromController) leftHandTrackerBone.update()
		if (isTrackingRightArmFromController) rightHandTrackerBone.update()
	}

	/**
	 * Update all the bones' transforms from trackers
	 */
	private fun updateTransforms() {
		// Head
		updateHeadTransforms()

		// Stop at head (for the body to follow) if tracking is paused
		if (pauseTracking) return

		// Spine
		updateSpineTransforms()

		// Left leg
		updateLegTransforms(
			leftUpperLegBone,
			leftKneeTrackerBone,
			leftLowerLegBone,
			leftFootBone,
			leftFootTrackerBone,
			leftUpperLegTracker,
			leftLowerLegTracker,
			leftFootTracker,
		)

		// Right leg
		updateLegTransforms(
			rightUpperLegBone,
			rightKneeTrackerBone,
			rightLowerLegBone,
			rightFootBone,
			rightFootTrackerBone,
			rightUpperLegTracker,
			rightLowerLegTracker,
			rightFootTracker,
		)

		// SlimeVR Mod: legs at the same height
		if (modCorrections && hasKneeTrackers) {
			levelKnees()
			levelLyingLegs()
			spreadLegs()
		}

		// Left arm
		updateArmTransforms(
			isTrackingLeftArmFromController,
			leftUpperShoulderBone,
			leftShoulderBone,
			leftUpperArmBone,
			leftElbowTrackerBone,
			leftLowerArmBone,
			leftHandBone,
			leftHandTrackerBone,
			leftShoulderTracker,
			leftUpperArmTracker,
			leftLowerArmTracker,
			leftHandTracker,
		)

		// Right arm
		updateArmTransforms(
			isTrackingRightArmFromController,
			rightUpperShoulderBone,
			rightShoulderBone,
			rightUpperArmBone,
			rightElbowTrackerBone,
			rightLowerArmBone,
			rightHandBone,
			rightHandTrackerBone,
			rightShoulderTracker,
			rightUpperArmTracker,
			rightLowerArmTracker,
			rightHandTracker,
		)

		// Left thumb
		updateFingerTransforms(
			leftHandTrackerBone.getGlobalRotation(),
			leftThumbMetacarpalBone,
			leftThumbProximalBone,
			leftThumbDistalBone,
			leftThumbMetacarpalTracker,
			leftThumbProximalTracker,
			leftThumbDistalTracker,
		)

		// Left index
		updateFingerTransforms(
			leftHandTrackerBone.getGlobalRotation(),
			leftIndexProximalBone,
			leftIndexIntermediateBone,
			leftIndexDistalBone,
			leftIndexProximalTracker,
			leftIndexIntermediateTracker,
			leftIndexDistalTracker,
		)

		// Left middle
		updateFingerTransforms(
			leftHandTrackerBone.getGlobalRotation(),
			leftMiddleProximalBone,
			leftMiddleIntermediateBone,
			leftMiddleDistalBone,
			leftMiddleProximalTracker,
			leftMiddleIntermediateTracker,
			leftMiddleDistalTracker,
		)

		// Left ring
		updateFingerTransforms(
			leftHandTrackerBone.getGlobalRotation(),
			leftRingProximalBone,
			leftRingIntermediateBone,
			leftRingDistalBone,
			leftRingProximalTracker,
			leftRingIntermediateTracker,
			leftRingDistalTracker,
		)

		// Left little
		updateFingerTransforms(
			leftHandTrackerBone.getGlobalRotation(),
			leftLittleProximalBone,
			leftLittleIntermediateBone,
			leftLittleDistalBone,
			leftLittleProximalTracker,
			leftLittleIntermediateTracker,
			leftLittleDistalTracker,
		)

		// Right thumb
		updateFingerTransforms(
			rightHandTrackerBone.getGlobalRotation(),
			rightThumbMetacarpalBone,
			rightThumbProximalBone,
			rightThumbDistalBone,
			rightThumbMetacarpalTracker,
			rightThumbProximalTracker,
			rightThumbDistalTracker,
		)

		// Right index
		updateFingerTransforms(
			rightHandTrackerBone.getGlobalRotation(),
			rightIndexProximalBone,
			rightIndexIntermediateBone,
			rightIndexDistalBone,
			rightIndexProximalTracker,
			rightIndexIntermediateTracker,
			rightIndexDistalTracker,
		)

		// Right middle
		updateFingerTransforms(
			rightHandTrackerBone.getGlobalRotation(),
			rightMiddleProximalBone,
			rightMiddleIntermediateBone,
			rightMiddleDistalBone,
			rightMiddleProximalTracker,
			rightMiddleIntermediateTracker,
			rightMiddleDistalTracker,
		)

		// Right ring
		updateFingerTransforms(
			rightHandTrackerBone.getGlobalRotation(),
			rightRingProximalBone,
			rightRingIntermediateBone,
			rightRingDistalBone,
			rightRingProximalTracker,
			rightRingIntermediateTracker,
			rightRingDistalTracker,
		)

		// Right little
		updateFingerTransforms(
			rightHandTrackerBone.getGlobalRotation(),
			rightLittleProximalBone,
			rightLittleIntermediateBone,
			rightLittleDistalBone,
			rightLittleProximalTracker,
			rightLittleIntermediateTracker,
			rightLittleDistalTracker,
		)
	}

	/**
	 * Update the head and neck bone transforms
	 */
	private fun updateHeadTransforms() {
		var headRot = IDENTITY
		headTracker?.let { head ->
			// Set head position
			if (head.hasPosition) headBone.setPosition(head.position)

			// Get head rotation
			headRot = head.getRotation()

			// Set head rotation
			headBone.setRotation(headRot)
			headTrackerBone.setRotation(headRot)

			// Get neck rotation
			neckTracker?.let { headRot = it.getRotation() }

			// Set neck rotation
			neckBone.setRotation(headRot)
		} ?: run {
			// Set head position
			if (!localizer.getEnabled()) headBone.setPosition(NULL)

			// Get neck or spine rotation (else is identity)
			getFirstAvailableTracker(
				neckTracker,
				upperChestTracker,
				chestTracker,
				waistTracker,
				hipTracker,
			)?.let { headRot = it.getRotation() }

			headBone.setRotation(headRot)
			headTrackerBone.setRotation(headRot)
			neckBone.setRotation(headRot)
		}
	}

	/**
	 * Update the spine transforms, from the upper chest to the hip
	 */
	private fun updateSpineTransforms() {
		if (hasSpineTracker) {
			// Upper chest and chest tracker
			getFirstAvailableTracker(upperChestTracker, chestTracker, waistTracker, hipTracker)?.let {
				upperChestBone.setRotation(it.getRotation())
				chestTrackerBone.setRotation(it.getRotation())
			}

			// Chest
			getFirstAvailableTracker(chestTracker, upperChestTracker, waistTracker, hipTracker)?.let {
				chestBone.setRotation(it.getRotation())
			}

			// Waist
			getFirstAvailableTracker(waistTracker, chestTracker, hipTracker, upperChestTracker)?.let {
				waistBone.setRotation(it.getRotation())
			}

			// Hip and hip tracker
			getFirstAvailableTracker(hipTracker, waistTracker, chestTracker, upperChestTracker)?.let {
				hipBone.setRotation(it.getRotation())
				hipTrackerBone.setRotation(it.getRotation())
			}
		} else if (headTracker != null) {
			// Align with neck's yaw
			val yawRot = neckBone.getGlobalRotation().project(POS_Y).unit()
			upperChestBone.setRotation(yawRot)
			chestTrackerBone.setRotation(yawRot)
			chestBone.setRotation(yawRot)
			waistBone.setRotation(yawRot)
			hipBone.setRotation(yawRot)
			hipTrackerBone.setRotation(yawRot)
		}

		// Extended spine model
		if (extendedSpineModel && hasSpineTracker) {
			// Tries to guess missing lower spine trackers by interpolating rotations
			if (waistTracker == null) {
				getFirstAvailableTracker(chestTracker, upperChestTracker)?.let { chest ->
					hipTracker?.let {
						// Calculates waist from chest + hip
						var hipRot = it.getRotation()
						var chestRot = chest.getRotation()

						// Interpolate between the chest and the hip
						chestRot = chestRot.interpQ(hipRot, waistFromChestHipAveraging)

						// Set waist's rotation
						waistBone.setRotation(chestRot)
					} ?: run {
						if (hasKneeTrackers) {
							// Calculates waist from chest + legs
							var leftLegRot = leftUpperLegTracker?.getRotation() ?: IDENTITY
							var rightLegRot = rightUpperLegTracker?.getRotation() ?: IDENTITY
							var chestRot = chest.getRotation()

							// Interpolate between the pelvis, averaged from the legs, and the chest
							chestRot = chestRot.interpQ(leftLegRot.lerpQ(rightLegRot, 0.5f), waistFromChestLegsAveraging).unit()

							// Set waist's rotation
							waistBone.setRotation(chestRot)
						}
					}
				}
			}
			if (hipTracker == null && hasKneeTrackers) {
				waistTracker?.let {
					// Calculates hip from waist + legs
					var leftLegRot = leftUpperLegTracker?.getRotation() ?: IDENTITY
					var rightLegRot = rightUpperLegTracker?.getRotation() ?: IDENTITY
					var waistRot = it.getRotation()

					// Interpolate between the pelvis, averaged from the legs, and the chest
					waistRot = waistRot.interpQ(leftLegRot.lerpQ(rightLegRot, 0.5f), hipFromWaistLegsAveraging).unit()

					// Set hip rotation
					hipBone.setRotation(waistRot)
					hipTrackerBone.setRotation(waistRot)
				} ?: run {
					getFirstAvailableTracker(chestTracker, upperChestTracker)?.let {
						// Calculates hip from chest + legs
						var leftLegRot = leftUpperLegTracker?.getRotation() ?: IDENTITY
						var rightLegRot = rightUpperLegTracker?.getRotation() ?: IDENTITY
						var chestRot = it.getRotation()

						// Interpolate between the pelvis, averaged from the legs, and the chest
						chestRot = chestRot.interpQ(leftLegRot.lerpQ(rightLegRot, 0.5f), hipFromChestLegsAveraging).unit()

						// Set hip rotation
						hipBone.setRotation(chestRot)
						hipTrackerBone.setRotation(chestRot)
					}
				}
			}
		}

		// Extended pelvis model
		if (extendedPelvisModel && hasKneeTrackers && hipTracker == null) {
			val leftLegRot = leftUpperLegTracker?.getRotation() ?: IDENTITY
			val rightLegRot = rightUpperLegTracker?.getRotation() ?: IDENTITY
			val hipRot = hipBone.getLocalRotation()

			val extendedPelvisRot = extendedPelvisYawRoll(leftLegRot, rightLegRot, hipRot)

			// Interpolate between the hipRot and extendedPelvisRot
			val newHipRot = hipRot.interpR(
				if (extendedPelvisRot.lenSq() != 0.0f) extendedPelvisRot else IDENTITY,
				hipLegsAveraging,
			)

			// Set new hip rotation
			hipBone.setRotation(newHipRot)
			hipTrackerBone.setRotation(newHipRot)
		}

		// SlimeVR Mod: less back bend when sitting
		straightenBackWhenSitting()

		// Set left and right hip rotations to the hip's
		// SlimeVR Mod: only partly, so big hip moves don't drag the knees
		val legsHipRot = legsHipRotation(hipBone.getLocalRotation())
		leftHipBone.setRotation(legsHipRot)
		rightHipBone.setRotation(legsHipRot)
	}

	/**
	 * SlimeVR Mod: shin direction without a shin tracker (feet + elbows set).
	 * - Foot flat on the floor: the ankle is on the floor under the knee, so
	 *   the shin is tilted just enough to reach it (forward like in a squat).
	 * - Foot lifted or tilted: the shin follows the foot (ankle at ~90 deg).
	 * The floor height is taken at the standing full reset (legs straight).
	 */
	private fun estimateShin(upperLegBone: Bone, lowerLegBone: Bone, footTracker: Tracker, thighRot: Quaternion): Quaternion {
		val knee = upperLegBone.getTailPosition() // last frame, close enough
		val shinLength = lowerLegBone.length
		val footRot = footTracker.getRotation()

		// Shin following the foot: normally the shin is at ~90 deg from the
		// foot (down along the foot's "up"). Kneeling, the foot lies upside
		// down in line with the shin (toes pointing away from the knee).
		val footUp = footRot.sandwich(POS_Y)
		val footForward = footRot.sandwich(Vector3(0f, 0f, -1f))
		val inLine = ((0.2f - footUp.y) / 0.6f).coerceIn(0f, 1f)
		val fromFoot = -footUp * (1f - inLine) + footForward * inLine

		// Calibrate the floor a few frames after a standing reset
		if (shinFloorCalibrateFrames > 0) {
			shinFloorCalibrateFrames--
			if (shinFloorCalibrateFrames == 0) shinFloorY = knee.y - shinLength
		}

		var direction = fromFoot
		val floorY = shinFloorY
		if (floorY != null && shinLength > 0.05f) {
			val drop = knee.y - floorY
			// 1 when the foot can reach the floor, 0 when it's clearly lifted
			val onFloor = (1f - (drop - shinLength) / (shinLength * SHIN_LIFT_MARGIN)).coerceIn(0f, 1f)
			// Only for a foot that is about flat
			val flat = ((footUp.y - SHIN_FLAT_MIN) / (1f - SHIN_FLAT_MIN)).coerceIn(0f, 1f)
			val weight = onFloor * flat
			if (weight > 0f) {
				val down = drop.coerceIn(0f, shinLength)
				val across = sqrt(max(shinLength * shinLength - down * down, 0f))
				// The ankle sits behind the knee along the foot's heading
				val flatForward = Vector3(footForward.x, 0f, footForward.z)
				val ahead = if (flatForward.lenSq() > 1e-6f) flatForward.unit() else Vector3(0f, 0f, -1f)
				val toAnkle = Vector3(-ahead.x * across, -down, -ahead.z * across)
				val fromFloor = if (toAnkle.lenSq() > 1e-6f) toAnkle.unit() else NEG_Y
				direction = (fromFoot * (1f - weight) + fromFloor * weight)
			}
		}
		if (direction.lenSq() < 1e-6f) return thighRot.project(POS_Y).unit()

		// Shin pointing that way, keeping the heading of the thigh
		val thighYaw = thighRot.project(POS_Y).unit()
		val localDir = thighYaw.inv().sandwich(direction.unit())
		return thighYaw * fromTo(NEG_Y, localDir)
	}

	/**
	 * SlimeVR Mod: sitting slightly slouched, the trackers on the chest and the
	 * pelvis tilt much more than the spine really bends, so the back looks
	 * folded. When the thighs are close to flat (sitting), the upper back bones
	 * lose part of their tilt. The pelvis isn't touched and stays where the
	 * trackers put it, so leaning forward doesn't move the body.
	 */
	private fun straightenBackWhenSitting() {
		if (!modCorrections) return
		val left = leftUpperLegTracker ?: return
		val right = rightUpperLegTracker ?: return

		// How upright the thighs are: 1 standing, 0 sitting
		val thighs = (-left.getRotation().sandwich(NEG_Y).y - right.getRotation().sandwich(NEG_Y).y) / 2f
		val sitting = ((SITTING_THIGH_START - thighs) / (SITTING_THIGH_START - SITTING_THIGH_FULL)).coerceIn(0f, 1f)
		if (sitting <= 0f) return

		// Not when lying down (pelvis close to flat)
		val pelvisUpright = -hipBone.getLocalRotation().sandwich(NEG_Y).y
		val notLying = ((pelvisUpright - SITTING_PELVIS_LYING) / (SITTING_PELVIS_UPRIGHT - SITTING_PELVIS_LYING)).coerceIn(0f, 1f)
		val amount = SITTING_BACK_STRAIGHTEN * sitting * notLying
		if (amount <= 0f) return

		fun straighten(rot: Quaternion): Quaternion {
			val yaw = rot.project(POS_Y)
			if (yaw.lenSq() < 1e-6f) return rot
			// Only a slouch is straightened: up to SITTING_SLOUCH_MAX the tilt
			// is reduced, then the reduction fades out, so leaning forward on
			// purpose (40 deg and more) goes through fully
			val tilt = rot.angleToR(yaw.unit())
			val share = when {
				tilt <= SITTING_SLOUCH_MAX -> amount
				tilt < 2f * SITTING_SLOUCH_MAX -> amount * (2f * SITTING_SLOUCH_MAX - tilt) / tilt
				else -> 0f
			}
			if (share <= 0f) return rot
			return rot.interpR(yaw.unit(), share)
		}

		val upperChestRaw = upperChestBone.getLocalRotation()
		val chestRaw = chestBone.getLocalRotation()
		val waistRaw = waistBone.getLocalRotation()
		val upperChestRot = straighten(upperChestRaw)
		val chestRot = straighten(chestRaw)
		val waistRot = straighten(waistRaw)

		// The head is anchored to the headset, so a straighter back would put
		// the pelvis further forward and the body slid forward when leaning.
		// The straightened back is turned so it still ends where the trackers
		// put the pelvis: only the curve changes, not where the hips sit.
		var rawSpan = upperChestRaw.sandwich(NEG_Y) * upperChestBone.length
		rawSpan += chestRaw.sandwich(NEG_Y) * chestBone.length
		rawSpan += waistRaw.sandwich(NEG_Y) * waistBone.length
		var newSpan = upperChestRot.sandwich(NEG_Y) * upperChestBone.length
		newSpan += chestRot.sandwich(NEG_Y) * chestBone.length
		newSpan += waistRot.sandwich(NEG_Y) * waistBone.length
		if (rawSpan.lenSq() < 1e-6f || newSpan.lenSq() < 1e-6f) return
		val keepHips = fromTo(newSpan.unit(), rawSpan.unit())
		if (!isFinite(keepHips)) return

		upperChestBone.setRotation(keepHips * upperChestRot)
		chestTrackerBone.setRotation(keepHips * upperChestRot)
		chestBone.setRotation(keepHips * chestRot)
		waistBone.setRotation(keepHips * waistRot)
	}

	/**
	 * SlimeVR Mod: rotation used to place the hip joints (where the legs start).
	 * Copying the pelvis fully moves the hip joints, and so the knees, a lot
	 * when swinging or twisting the hips, while in real life the legs absorb
	 * most of it. Here the hip joints only take part of the pelvis tilt, and
	 * their heading sits between the pelvis and the thighs.
	 */
	private fun legsHipRotation(hipRot: Quaternion): Quaternion {
		if (!modCorrections) return hipRot
		val left = leftUpperLegTracker ?: return hipRot
		val right = rightUpperLegTracker ?: return hipRot

		// Only when the pelvis is roughly upright: lying down, the hip joints
		// follow the pelvis fully like in the official version
		val pelvisUpright = (-hipRot.sandwich(NEG_Y).y).coerceIn(-1f, 1f)
		val upright = ((pelvisUpright - PELVIS_LEANING_MAX) / (PELVIS_LEANING_FULL - PELVIS_LEANING_MAX)).coerceIn(0f, 1f)
		if (upright <= 0f) return hipRot

		val hipYaw = hipRot.project(POS_Y).unit()

		// Heading of the thighs, only trusted when both point roughly down
		// (raised legs give a meaningless heading and would flip the hips)
		val leftDown = -left.getRotation().sandwich(NEG_Y).y
		val rightDown = -right.getRotation().sandwich(NEG_Y).y
		val legsTrust = ((min(leftDown, rightDown) - PELVIS_UPRIGHT_MIN) / (PELVIS_UPRIGHT_FULL - PELVIS_UPRIGHT_MIN)).coerceIn(0f, 1f)
		var heading = hipYaw
		if (legsTrust > 0f) {
			val legsYaw = left.getRotation().interpR(right.getRotation(), 0.5f).project(POS_Y)
			if (legsYaw.lenSq() > 0.01f) {
				heading = hipYaw.interpR(legsYaw.unit(), PELVIS_TWIST_FROM_LEGS * legsTrust * upright)
			}
		}

		// Tilt and sway of the pelvis, without its heading
		val tilt = hipYaw.inv() * hipRot
		val tiltShare = 1f - (1f - PELVIS_TILT_ON_LEGS) * upright
		return heading * IDENTITY.interpR(tilt, tiltShare)
	}

	/**
	 * Update a leg's transforms, from its hip to its foot
	 */
	private fun updateLegTransforms(
		upperLegBone: Bone,
		kneeTrackerBone: Bone,
		lowerLegBone: Bone,
		footBone: Bone,
		footTrackerBone: Bone,
		upperLegTracker: Tracker?,
		lowerLegTracker: Tracker?,
		footTracker: Tracker?,
	) {
		var legRot = IDENTITY

		upperLegTracker?.let {
			// Get upper leg rotation
			legRot = it.getRotation()
		} ?: run {
			// Use hip's yaw
			legRot = hipBone.getLocalRotation().project(POS_Y).unit()
		}
		// Set upper leg rotation
		upperLegBone.setRotation(legRot)
		kneeTrackerBone.setRotation(legRot)

		lowerLegTracker?.let {
			// Get lower leg rotation
			legRot = it.getRotation()
		} ?: run {
			// SlimeVR Mod: no shin tracker but a foot tracker, estimate the shin
			footTracker?.takeIf { modCorrections }?.let { foot ->
				legRot = estimateShin(upperLegBone, lowerLegBone, foot, legRot)
			} ?: run {
				// Use lower leg or hip's yaw
				legRot = legRot.project(POS_Y).unit()
			}
		}
		// Set lower leg rotation
		lowerLegBone.setRotation(legRot)

		// Get foot rotation
		footTracker?.let { legRot = it.getRotation() }
		// Set foot rotation
		footBone.setRotation(legRot)
		footTrackerBone.setRotation(legRot)

		// Extended knee model
		if (extendedKneeModel) {
			upperLegTracker?.let { upper ->
				lowerLegTracker?.let { lower ->
					// Averages the upper leg's rotation with the local lower leg's
					// pitch and roll and apply to the tracker node.
					val upperRot = upper.getRotation()
					val lowerRot = lower.getRotation()
					val extendedRot = extendedKneeYawRoll(upperRot, lowerRot)

					upperLegBone.setRotation(upperRot.interpR(extendedRot, kneeAnkleAveraging))
					kneeTrackerBone.setRotation(upperRot.interpR(extendedRot, kneeTrackerAnkleAveraging))
				}
			}
		}

		// SlimeVR Mod: sitting on the heels, keep the legs folded straight
		// under the body instead of rising or going off to the sides
		if (modCorrections && upperLegTracker != null && lowerLegTracker != null) {
			correctSittingOnHeels(upperLegBone, kneeTrackerBone, lowerLegBone, footBone, footTrackerBone, footTracker != null)
		}
	}

	/**
	 * SlimeVR Mod: sitting on the heels, the thighs lie forward and the shins
	 * lie flat on the floor behind the knees. In that pose the trackers slide
	 * on the legs and their small mounting errors show a lot, so the legs
	 * looked raised or spread to the sides. Here, only in that pose (pelvis
	 * upright, thigh forward, shin flat and backward), the thigh is kept
	 * within ~30 deg of straight ahead and never pointing up, and the shin
	 * lies about flat, back under the thigh. Kneeling up, sitting
	 * cross-legged or lying down aren't touched.
	 */
	private fun correctSittingOnHeels(
		upperLegBone: Bone,
		kneeTrackerBone: Bone,
		lowerLegBone: Bone,
		footBone: Bone,
		footTrackerBone: Bone,
		hasFootTracker: Boolean,
	) {
		val hipRot = hipBone.getLocalRotation() * hipBone.rotationOffset.inv()
		val pelvisUpright = -hipRot.sandwich(NEG_Y).y
		// On the heels the pelvis is upright. Reclined in bed it isn't, and the
		// correction fought the raised knees there (jerky legs)
		val upright = ((pelvisUpright - PELVIS_LEANING_MAX) / (PELVIS_LEANING_FULL - PELVIS_LEANING_MAX)).coerceIn(0f, 1f)
		if (upright <= 0f) return
		val hipYaw = hipRot.project(POS_Y)
		if (hipYaw.lenSq() < 1e-6f) return
		val forwardRaw = hipYaw.unit().sandwich(Vector3(0f, 0f, -1f))
		val forwardFlat = Vector3(forwardRaw.x, 0f, forwardRaw.z)
		if (forwardFlat.lenSq() < 1e-6f) return
		val forward = forwardFlat.unit()

		val thighRot = upperLegBone.getLocalRotation() * upperLegBone.rotationOffset.inv()
		val shinRot = lowerLegBone.getLocalRotation() * lowerLegBone.rotationOffset.inv()
		val thighDir = thighRot.sandwich(NEG_Y)
		val shinDir = shinRot.sandwich(NEG_Y)

		// Both legs must be folded: standing on one leg and bending the other
		// knee (heel up behind) looks the same for that one leg, and its shin
		// must then move freely
		val left = leftUpperLegTracker ?: return
		val leftShin = leftLowerLegTracker ?: return
		val right = rightUpperLegTracker ?: return
		val rightShin = rightLowerLegTracker ?: return
		val bothLegs = min(
			heelsLegWeight(left.getRotation().sandwich(NEG_Y), leftShin.getRotation().sandwich(NEG_Y), forward),
			heelsLegWeight(right.getRotation().sandwich(NEG_Y), rightShin.getRotation().sandwich(NEG_Y), forward),
		)
		if (bothLegs <= 0f) return

		val weight = upright * bothLegs * heelsLegWeight(thighDir, shinDir, forward)
		if (weight <= 0f) return

		val newThigh = limitDirection(thighDir, forward, -1f, HEELS_THIGH_MAX_UP)
		val thighFlat = Vector3(newThigh.x, 0f, newThigh.z)
		val behind = if (thighFlat.lenSq() > 1e-6f) -thighFlat.unit() else -forward
		val newShin = limitDirection(shinDir, behind, -HEELS_SHIN_MAX_TILT, HEELS_SHIN_MAX_TILT)

		val thighFix = IDENTITY.interpR(fromTo(thighDir, newThigh), weight)
		val shinFix = IDENTITY.interpR(fromTo(shinDir, newShin), weight)
		if (!isFinite(thighFix) || !isFinite(shinFix)) return

		upperLegBone.setRotation(thighFix * thighRot)
		kneeTrackerBone.setRotation(thighFix * (kneeTrackerBone.getLocalRotation() * kneeTrackerBone.rotationOffset.inv()))
		lowerLegBone.setRotation(shinFix * shinRot)
		if (!hasFootTracker) {
			// The foot follows the shin when there is no foot tracker
			val footRot = footBone.getLocalRotation() * footBone.rotationOffset.inv()
			footBone.setRotation(shinFix * footRot)
			footTrackerBone.setRotation(shinFix * footRot)
		}
	}

	// SlimeVR Mod: holds kneeLevel. It stays through resets and restarts: over 8
	// real calibrations the gap was always on the same side (1.6 to 8 deg).
	private var legTweaksConfig = LegTweaksConfig()

	/**
	 * SlimeVR Mod: axis bending the thigh forward from the pelvis, its length is
	 * how much it is bent: 0 standing, 1 from 60 deg on
	 */
	private fun thighBendAxis(upperLegBone: Bone): Vector3 {
		val pelvisDown = hipBone.getLocalRotation().sandwich(NEG_Y)
		val thigh = upperLegBone.getLocalRotation().sandwich(NEG_Y)
		val axis = pelvisDown cross thigh
		if (axis.lenSq() < 1e-4f) return NULL
		return axis.unit() * ((1f - (pelvisDown dot thigh)) * 2f).coerceIn(0f, 1f)
	}

	/**
	 * SlimeVR Mod: one knee ended up higher than the other when seated or
	 * squatting, by a different amount after each calibration. The thighs get
	 * the bend found by [learnKneeLevel], nothing when standing.
	 */
	private fun levelKnees() {
		val kneeLevel = legTweaksConfig.kneeLevel
		if (kneeLevel == 0f) return
		for ((thigh, knee, amount) in listOf(
			Triple(leftUpperLegBone, leftKneeTrackerBone, kneeLevel),
			Triple(rightUpperLegBone, rightKneeTrackerBone, -kneeLevel),
		)) {
			val turn = Quaternion.fromRotationVector(thighBendAxis(thigh) * amount)
			thigh.setRotationRaw(turn * thigh.getLocalRotation())
			knee.setRotationRaw(turn * knee.getLocalRotation())
		}
	}

	/**
	 * SlimeVR Mod: with both feet flat on the floor and the thighs bent, the two
	 * legs must reach the same height. If they don't, a thigh is off.
	 */
	private fun learnKneeLevel() {
		if (abs(hipBone.getLocalRotation().sandwich(Vector3.POS_X).y) > KNEE_LEVEL_MAX_HIP_ROLL) return
		val gap = leftFootBone.getPosition().y - rightFootBone.getPosition().y
		if (abs(gap) > KNEE_LEVEL_MAX_FEET_GAP) return
		// Height gained by the foot for each radian of kneeLevel
		val gain = { bone: Bone -> (thighBendAxis(bone) cross (bone.getTailPosition() - bone.getPosition())).y }
		val left = gain(leftUpperLegBone)
		val right = gain(rightUpperLegBone)
		if (min(left, right) < leftUpperLegBone.length * 0.4f) return
		val rate = legTweaks.bufferHead.getTimeDelta()
		if (rate <= 0f) return
		val share = min(1f / (rate * KNEE_LEVEL_TIME), 1f)
		val level = legTweaksConfig.kneeLevel - gap / (left + right) * share
		if (level.isFinite()) legTweaksConfig.kneeLevel = level.coerceIn(-KNEE_LEVEL_MAX, KNEE_LEVEL_MAX)
	}

	/**
	 * SlimeVR Mod: lying on the back or the belly, both legs rest at the same
	 * height. A leg raised on purpose isn't touched.
	 */
	private fun levelLyingLegs() {
		val pelvisFlat = abs(hipBone.getLocalRotation().sandwich(Vector3(0f, 0f, -1f)).y)
		val lying = ((pelvisFlat - 0.6f) / 0.25f).coerceIn(0f, 1f)
		if (lying <= 0f) return

		fun level(leftBones: List<Bone>, rightBones: List<Bone>) {
			val left = leftBones[0].getLocalRotation().sandwich(NEG_Y)
			val right = rightBones[0].getLocalRotation().sandwich(NEG_Y)
			val resting = ((LYING_LEG_RAISED_FULL - max(abs(left.y), abs(right.y))) / (LYING_LEG_RAISED_FULL - LYING_LEG_RAISED_START)).coerceIn(0f, 1f)
			val weight = lying * resting
			if (weight <= 0f) return
			val middle = (left.y + right.y) / 2f
			for ((bones, dir) in listOf(leftBones to left, rightBones to right)) {
				val turn = fromTo(dir, Vector3(dir.x, dir.y + (middle - dir.y) * weight, dir.z).unit())
				bones.forEach { it.setRotationRaw(turn * it.getLocalRotation()) }
			}
		}
		level(listOf(leftUpperLegBone, leftKneeTrackerBone), listOf(rightUpperLegBone, rightKneeTrackerBone))
		level(listOf(leftLowerLegBone), listOf(rightLowerLegBone))
	}

	/**
	 * SlimeVR Mod: how much one leg is in the "sitting on the heels" pose:
	 * thigh forward, shin about flat (and not raised) pointing backward
	 */
	private fun heelsLegWeight(thighDir: Vector3, shinDir: Vector3, forward: Vector3): Float {
		if (shinDir.y > HEELS_SHIN_FLAT_FULL) return 0f // foot higher than the knee
		// Knees raised (in bed): not sitting on the heels
		val notRaised = ((HEELS_THIGH_UP_FULL - thighDir.y) / (HEELS_THIGH_UP_FULL - HEELS_THIGH_UP_START)).coerceIn(0f, 1f)
		if (notRaised <= 0f) return 0f
		val flat = ((HEELS_SHIN_FLAT_START - abs(shinDir.y)) / (HEELS_SHIN_FLAT_START - HEELS_SHIN_FLAT_FULL)).coerceIn(0f, 1f)
		val back = ((-shinDir.dot(forward) - HEELS_SHIN_BACK_START) / (HEELS_SHIN_BACK_FULL - HEELS_SHIN_BACK_START)).coerceIn(0f, 1f)
		val ahead = ((thighDir.dot(forward) - HEELS_THIGH_FORWARD_START) / (HEELS_THIGH_FORWARD_FULL - HEELS_THIGH_FORWARD_START)).coerceIn(0f, 1f)
		return flat * back * ahead * notRaised
	}

	/**
	 * SlimeVR Mod: the direction turned (around the vertical) to at most
	 * HEELS_MAX_SPREAD from center (flat, unit), with its height part kept
	 * between minY and maxY
	 */
	private fun limitDirection(direction: Vector3, center: Vector3, minY: Float, maxY: Float): Vector3 {
		val y = direction.y.coerceIn(minY, maxY)
		val flatLength = sqrt(max(1f - y * y, 0f))
		val flat = Vector3(direction.x, 0f, direction.z)
		var heading = center
		if (flat.lenSq() > 1e-6f) {
			val h = flat.unit()
			// Signed angle from center to h around +Y
			val angle = atan2(center.z * h.x - center.x * h.z, center.dot(h))
				.coerceIn(-HEELS_MAX_SPREAD, HEELS_MAX_SPREAD)
			heading = Quaternion.rotationAroundYAxis(angle).sandwich(center)
		}
		return Vector3(heading.x * flatLength, y, heading.z * flatLength)
	}

	private fun isFinite(q: Quaternion): Boolean = q.w.isFinite() && q.x.isFinite() && q.y.isFinite() && q.z.isFinite()

	private fun isFinite(v: Vector3): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()

	// SlimeVR Mod: last good pose of each output tracker
	private class GoodPose(var position: Vector3, var rotation: Quaternion)
	private val goodPoses = HashMap<Tracker, GoodPose>()

	/**
	 * SlimeVR Mod: an output tracker with a broken (NaN) position or rotation
	 * disappears in SteamVR, and VRChat then loses that body part. If that
	 * ever happens, keep its last good pose instead.
	 */
	private fun keepComputedTrackersValid() {
		for (tracker in listOf(
			computedHeadTracker,
			computedChestTracker,
			computedHipTracker,
			computedLeftKneeTracker,
			computedRightKneeTracker,
			computedLeftFootTracker,
			computedRightFootTracker,
			computedLeftElbowTracker,
			computedRightElbowTracker,
			computedLeftHandTracker,
			computedRightHandTracker,
		)) {
			if (tracker == null) continue
			val position = tracker.position
			val rotation = tracker.getRawRotation()
			val good = goodPoses[tracker]
			if (isFinite(position) && isFinite(rotation)) {
				if (good == null) {
					goodPoses[tracker] = GoodPose(position, rotation)
				} else {
					good.position = position
					good.rotation = rotation
				}
			} else if (good != null) {
				tracker.position = good.position
				tracker.setRotation(good.rotation)
			}
		}
	}

	/**
	 * Update an arm's transforms, from its shoulder to its hand
	 */
	private fun updateArmTransforms(
		isTrackingFromController: Boolean,
		upperShoulderBone: Bone,
		shoulderBone: Bone,
		upperArmBone: Bone,
		elbowTrackerBone: Bone,
		lowerArmBone: Bone,
		handBone: Bone,
		handTrackerBone: Bone,
		shoulderTracker: Tracker?,
		upperArmTracker: Tracker?,
		lowerArmTracker: Tracker?,
		handTracker: Tracker?,
	) {
		// SlimeVR Mod: the shoulders follow the chest with the controllers too
		// (they stayed facing one way, see bendArmFromController)
		if (modCorrections || !isTrackingFromController) {
			upperShoulderBone.setRotation(upperChestBone.getLocalRotation())
			shoulderBone.setRotation(shoulderTracker?.getRotation() ?: upperChestBone.getLocalRotation())
		}

		if (isTrackingFromController) { // From controller
			// Set hand rotation and position from tracker
			handTracker?.let {
				handTrackerBone.setPosition(it.position)
				handTrackerBone.setRotation(it.getRotation())
				handBone.setRotation(it.getRotation())
			}

			// Get lower arm rotation
			var armRot = getFirstAvailableTracker(lowerArmTracker, upperArmTracker)?.getRotation() ?: IDENTITY
			// Set lower arm rotation
			lowerArmBone.setRotation(armRot)

			// Get upper arm rotation
			armRot = getFirstAvailableTracker(upperArmTracker, lowerArmTracker)?.getRotation() ?: IDENTITY
			// Set elbow tracker rotation
			elbowTrackerBone.setRotation(armRot)
		} else { // From HMD
			var armRot = shoulderTracker?.getRotation() ?: upperChestBone.getLocalRotation()

			if (upperArmTracker != null || lowerArmTracker != null) {
				// Get upper arm rotation
				getFirstAvailableTracker(upperArmTracker, lowerArmTracker)?.let { armRot = it.getRotation() }
				// Set upper arm and elbow tracker rotation
				upperArmBone.setRotation(armRot)
				elbowTrackerBone.setRotation(armRot)

				// Get lower arm rotation
				getFirstAvailableTracker(lowerArmTracker, upperArmTracker)?.let { armRot = it.getRotation() }
				// Set lower arm rotation
				lowerArmBone.setRotation(armRot)
			} else {
				// Fallback arm rotation as upper chest
				armRot = upperChestBone.getLocalRotation()
				upperArmBone.setRotation(armRot)
				elbowTrackerBone.setRotation(armRot)
				lowerArmBone.setRotation(armRot)
			}

			// Get hand rotation
			handTracker?.let { armRot = it.getRotation() }
			// Set hand, and hand tracker rotation
			handBone.setRotation(armRot)
			handTrackerBone.setRotation(armRot)
		}
	}

	/**
	 * SlimeVR Mod: an arm tracked from its controller without arm trackers hung
	 * straight from the controller and from the shoulder, in two pieces. Here
	 * the elbow is placed between the shoulder and the wrist (2-bone IK),
	 * pointing down, back and a bit outward like a relaxed arm.
	 * [side] is -1 for the left arm, 1 for the right one.
	 */
	private fun bendArmFromController(
		upperArmBone: Bone,
		lowerArmBone: Bone,
		elbowTrackerBone: Bone,
		handTrackerBone: Bone,
		side: Float,
	) {
		val shoulder = upperArmBone.getPosition()
		val wrist = lowerArmBone.getPosition() // the lower arm goes from the wrist up to the elbow here
		val upperLen = upperArmBone.length
		val lowerLen = lowerArmBone.length
		val toWrist = wrist - shoulder
		val dist = toWrist.len()
		if (dist < 1e-4f || upperLen < 1e-4f || lowerLen < 1e-4f) return
		val dir = toWrist / dist

		// Law of cosines, reach clamped so a too far controller gives a straight arm
		val reach = dist.coerceIn(abs(upperLen - lowerLen) + 1e-3f, upperLen + lowerLen - 1e-3f)
		val cosShoulder = ((upperLen * upperLen + reach * reach - lowerLen * lowerLen) / (2f * upperLen * reach)).coerceIn(-1f, 1f)
		val sinShoulder = sqrt(1f - cosShoulder * cosShoulder)

		val chestRot = upperChestBone.getGlobalRotation()
		val hint = chestRot.sandwich(Vector3(side * ELBOW_OUTWARD, -1f, ELBOW_BACKWARD))
		val pole = hint - dir * (hint dot dir)
		if (pole.lenSq() < 1e-6f) return // elbow direction undefined this frame, keep the last one
		val upperDir = dir * cosShoulder + pole.unit() * sinShoulder
		val elbow = shoulder + upperDir * upperLen
		val toElbow = elbow - wrist
		if (toElbow.lenSq() < 1e-8f) return

		pointBone(upperArmBone, upperDir, chestRot * upperArmBone.rotationOffset)
		pointBone(lowerArmBone, toElbow.unit(), handTrackerBone.getGlobalRotation() * lowerArmBone.rotationOffset)
		upperArmBone.update()
		elbowTrackerBone.setRotation(upperArmBone.getGlobalRotation() * upperArmBone.rotationOffset.inv())
		handTrackerBone.update()
	}

	/**
	 * SlimeVR Mod: turns [bone] (global rotation, no offset added) to point along
	 * [dir], by the smallest turn from [from] (keeps its twist), or from the
	 * bone's current rotation when [from] points the opposite way.
	 */
	private fun pointBone(bone: Bone, dir: Vector3, from: Quaternion) {
		val fromDir = from.sandwich(NEG_Y)
		val rot = if ((fromDir dot dir) > -0.9f) {
			fromTo(fromDir, dir) * from
		} else {
			fromTo((bone.getTailPosition() - bone.getPosition()).unit(), dir) * bone.getGlobalRotation()
		}
		if (isFinite(rot)) bone.setRotationRaw(rot)
	}

	/**
	 * Update a finger's 3 bones' transforms
	 */
	private fun updateFingerTransforms(
		handRotation: Quaternion,
		proximalBone: Bone,
		intermediateBone: Bone,
		distalBone: Bone,
		proximalTracker: Tracker?,
		intermediateTracker: Tracker?,
		distalTracker: Tracker?,
	) {
		if (distalTracker == null && intermediateTracker == null && proximalTracker == null) {
			// Set fingers' rotations to the hand's if no finger tracker
			proximalBone.setRotation(handRotation)
			intermediateBone.setRotation(handRotation)
			distalBone.setRotation(handRotation)
		}

		// Note: we use interpQ instead of interpR in order to slerp over 180 degrees.
		// Start of finger
		proximalTracker?.let {
			val fingerRot = if (it.trackerDataType == TrackerDataType.FLEX_RESISTANCE ||
				it.trackerDataType == TrackerDataType.FLEX_ANGLE
			) {
				handRotation * it.getRotation()
			} else {
				it.getRotation()
			}

			proximalBone.setRotation(fingerRot)
			if (intermediateTracker == null) intermediateBone.setRotation(handRotation.interpQ(fingerRot, 2.12f))
			if (distalTracker == null) distalBone.setRotation(handRotation.interpQ(fingerRot, 3.03f))
		}
		// Middle of finger
		intermediateTracker?.let {
			val fingerRot = if (it.trackerDataType == TrackerDataType.FLEX_RESISTANCE ||
				it.trackerDataType == TrackerDataType.FLEX_ANGLE
			) {
				handRotation * it.getRotation()
			} else {
				it.getRotation()
			}

			if (proximalTracker == null) proximalBone.setRotation(handRotation.interpQ(fingerRot, 0.47f))
			intermediateBone.setRotation(fingerRot)
			if (distalTracker == null) distalBone.setRotation(handRotation.interpQ(fingerRot, 1.43f))
		}
		// Tip of finger
		distalTracker?.let {
			val fingerRot = if (it.trackerDataType == TrackerDataType.FLEX_RESISTANCE ||
				it.trackerDataType == TrackerDataType.FLEX_ANGLE
			) {
				handRotation * it.getRotation()
			} else {
				it.getRotation()
			}

			if (proximalTracker == null && intermediateTracker == null) proximalBone.setRotation(handRotation.interpQ(fingerRot, 0.33f))
			if (intermediateTracker == null) intermediateBone.setRotation(handRotation.interpQ(fingerRot, 0.7f))
			distalBone.setRotation(fingerRot)
		}
	}

	/**
	 * Rotates the first Quaternion to match its yaw and roll to the rotation of
	 * the second Quaternion
	 *
	 * @param knee the first Quaternion
	 * @param ankle the second Quaternion
	 * @return the rotated Quaternion
	 */
	private fun extendedKneeYawRoll(knee: Quaternion, ankle: Quaternion): Quaternion {
		val r = knee.inv() * ankle
		val c = Quaternion(r.w, -r.x, 0f, 0f)
		return (knee * r * c).unit()
	}

	/**
	 * Rotates the third Quaternion to match its yaw and roll to the rotation of
	 * the average of the first and second quaternions.
	 *
	 * @param leftKnee the first Quaternion
	 * @param rightKnee the second Quaternion
	 * @param hip the third Quaternion
	 * @return the rotated Quaternion
	 */
	private fun extendedPelvisYawRoll(
		leftKnee: Quaternion,
		rightKnee: Quaternion,
		hip: Quaternion,
	): Quaternion {
		// R = InverseHip * (LeftLeft + RightLeg)
		// C = Quaternion(R.w, -R.x, 0, 0)
		// Pelvis = Hip * R * C
		// normalize(Pelvis)
		val r = hip.inv() * (leftKnee + rightKnee)
		val c = Quaternion(r.w, -r.x, 0f, 0f)
		return (hip * r * c).unit()
	}

	// Update the output trackers
	private fun updateComputedTrackers() {
		updateComputedTracker(computedHeadTracker, headTrackerBone)
		updateComputedTracker(computedChestTracker, chestTrackerBone)
		updateComputedTracker(computedHipTracker, hipTrackerBone)
		updateComputedTracker(computedLeftKneeTracker, leftKneeTrackerBone)
		updateComputedTracker(computedRightKneeTracker, rightKneeTrackerBone)
		updateComputedTracker(computedLeftFootTracker, leftFootTrackerBone)
		updateComputedTracker(computedRightFootTracker, rightFootTrackerBone)
		updateComputedTracker(computedLeftElbowTracker, leftElbowTrackerBone)
		updateComputedTracker(computedRightElbowTracker, rightElbowTrackerBone)
		updateComputedTracker(computedLeftHandTracker, leftHandTrackerBone)
		updateComputedTracker(computedRightHandTracker, rightHandTrackerBone)
	}

	private fun updateComputedTracker(computedTracker: Tracker?, trackerBone: Bone) {
		computedTracker?.let {
			it.position = trackerBone.getTailPosition()
			it.setRotation(trackerBone.getGlobalRotation() * trackerBone.rotationOffset.inv())
			it.dataTick()
			it.updateDerivedVelocity()
		}
	}

	// Skeleton Config toggles
	fun updateToggleState(configToggle: SkeletonConfigToggles, newValue: Boolean) {
		when (configToggle) {
			SkeletonConfigToggles.EXTENDED_SPINE_MODEL -> extendedSpineModel = newValue

			SkeletonConfigToggles.EXTENDED_PELVIS_MODEL -> extendedPelvisModel = newValue

			SkeletonConfigToggles.EXTENDED_KNEE_MODEL -> extendedKneeModel = newValue

			SkeletonConfigToggles.FORCE_ARMS_FROM_HMD -> {
				forceArmsFromHMD = newValue
				assembleSkeletonArms(true) // Rebuilds the arm skeleton nodes attachments
				computeDependentArmOffsets() // Refresh node offsets for arms
			}

			SkeletonConfigToggles.SKATING_CORRECTION -> legTweaks.setSkatingCorrectionEnabled(newValue)

			SkeletonConfigToggles.FLOOR_CLIP -> legTweaks.setFloorClipEnabled(newValue)

			SkeletonConfigToggles.TOE_SNAP -> legTweaks.toeSnapEnabled = newValue

			SkeletonConfigToggles.FOOT_PLANT -> legTweaks.footPlantEnabled = newValue

			SkeletonConfigToggles.SELF_LOCALIZATION -> localizer.setEnabled(newValue)

			SkeletonConfigToggles.USE_POSITION -> ikSolver.enabled = newValue

			SkeletonConfigToggles.ENFORCE_CONSTRAINTS -> enforceConstraints = newValue

			SkeletonConfigToggles.CORRECT_CONSTRAINTS -> {
				correctConstraints = newValue
				// SlimeVR Mod: smooth catch-up after Wi-Fi hiccups, off in "Origine"
				QuaternionMovingAverage.fluidGaps = newValue
			}
		}
	}

	// Skeleton Config ratios
	fun updateValueState(configValue: SkeletonConfigValues, newValue: Float) {
		when (configValue) {
			SkeletonConfigValues.WAIST_FROM_CHEST_HIP_AVERAGING -> waistFromChestHipAveraging = newValue
			SkeletonConfigValues.WAIST_FROM_CHEST_LEGS_AVERAGING -> waistFromChestLegsAveraging = newValue
			SkeletonConfigValues.HIP_FROM_CHEST_LEGS_AVERAGING -> hipFromChestLegsAveraging = newValue
			SkeletonConfigValues.HIP_FROM_WAIST_LEGS_AVERAGING -> hipFromWaistLegsAveraging = newValue
			SkeletonConfigValues.HIP_LEGS_AVERAGING -> hipLegsAveraging = newValue
			SkeletonConfigValues.KNEE_TRACKER_ANKLE_AVERAGING -> kneeTrackerAnkleAveraging = newValue
			SkeletonConfigValues.KNEE_ANKLE_AVERAGING -> kneeAnkleAveraging = newValue
		}
	}

	// Skeleton Config bone lengths
	fun updateNodeOffset(boneType: BoneType, offset: Vector3) {
		var transOffset = offset

		// If no head position, headShift and neckLength = 0
		if ((boneType == BoneType.HEAD || boneType == BoneType.NECK) && (headTracker == null || !(headTracker!!.hasPosition && headTracker!!.hasRotation))) {
			transOffset = NULL
		}
		// If trackingArmFromController, reverse
		if (((boneType == BoneType.LEFT_LOWER_ARM || boneType == BoneType.LEFT_HAND) && isTrackingLeftArmFromController) ||
			(
				(boneType == BoneType.RIGHT_LOWER_ARM || boneType == BoneType.RIGHT_HAND) &&
					isTrackingRightArmFromController
				)
		) {
			transOffset = -transOffset
		}

		// Compute bone rotation
		val rotOffset = if (transOffset.len() > 0f) {
			if (transOffset.unit().y == 1f) {
				I
			} else {
				fromTo(NEG_Y, transOffset)
			}
		} else {
			IDENTITY
		}

		// Get the bone
		val bone = getBone(boneType)

		// Update bone length
		bone.length = transOffset.len()

		// Set bone rotation offset
		bone.rotationOffset = rotOffset
	}

	private fun computeDependentArmOffsets() {
		humanPoseManager.computeNodeOffset(BoneType.LEFT_LOWER_ARM)
		humanPoseManager.computeNodeOffset(BoneType.RIGHT_LOWER_ARM)
		humanPoseManager.computeNodeOffset(BoneType.LEFT_HAND)
		humanPoseManager.computeNodeOffset(BoneType.RIGHT_HAND)
	}

	fun getBone(bone: BoneType): Bone = when (bone) {
		BoneType.HEAD -> headBone
		BoneType.HEAD_TRACKER -> headTrackerBone
		BoneType.NECK -> neckBone
		BoneType.UPPER_CHEST -> upperChestBone
		BoneType.CHEST_TRACKER -> chestTrackerBone
		BoneType.CHEST -> chestBone
		BoneType.WAIST -> waistBone
		BoneType.HIP -> hipBone
		BoneType.HIP_TRACKER -> hipTrackerBone
		BoneType.LEFT_HIP -> leftHipBone
		BoneType.RIGHT_HIP -> rightHipBone
		BoneType.LEFT_UPPER_LEG -> leftUpperLegBone
		BoneType.RIGHT_UPPER_LEG -> rightUpperLegBone
		BoneType.LEFT_KNEE_TRACKER -> leftKneeTrackerBone
		BoneType.RIGHT_KNEE_TRACKER -> rightKneeTrackerBone
		BoneType.LEFT_LOWER_LEG -> leftLowerLegBone
		BoneType.RIGHT_LOWER_LEG -> rightLowerLegBone
		BoneType.LEFT_FOOT -> leftFootBone
		BoneType.RIGHT_FOOT -> rightFootBone
		BoneType.LEFT_FOOT_TRACKER -> leftFootTrackerBone
		BoneType.RIGHT_FOOT_TRACKER -> rightFootTrackerBone
		BoneType.LEFT_UPPER_SHOULDER -> leftUpperShoulderBone
		BoneType.RIGHT_UPPER_SHOULDER -> rightUpperShoulderBone
		BoneType.LEFT_SHOULDER -> leftShoulderBone
		BoneType.RIGHT_SHOULDER -> rightShoulderBone
		BoneType.LEFT_UPPER_ARM -> leftUpperArmBone
		BoneType.RIGHT_UPPER_ARM -> rightUpperArmBone
		BoneType.LEFT_ELBOW_TRACKER -> leftElbowTrackerBone
		BoneType.RIGHT_ELBOW_TRACKER -> rightElbowTrackerBone
		BoneType.LEFT_LOWER_ARM -> leftLowerArmBone
		BoneType.RIGHT_LOWER_ARM -> rightLowerArmBone
		BoneType.LEFT_HAND -> leftHandBone
		BoneType.RIGHT_HAND -> rightHandBone
		BoneType.LEFT_HAND_TRACKER -> leftHandTrackerBone
		BoneType.RIGHT_HAND_TRACKER -> rightHandTrackerBone
		BoneType.LEFT_THUMB_METACARPAL -> leftThumbMetacarpalBone
		BoneType.LEFT_THUMB_PROXIMAL -> leftThumbProximalBone
		BoneType.LEFT_THUMB_DISTAL -> leftThumbDistalBone
		BoneType.LEFT_INDEX_PROXIMAL -> leftIndexProximalBone
		BoneType.LEFT_INDEX_INTERMEDIATE -> leftIndexIntermediateBone
		BoneType.LEFT_INDEX_DISTAL -> leftIndexDistalBone
		BoneType.LEFT_MIDDLE_PROXIMAL -> leftMiddleProximalBone
		BoneType.LEFT_MIDDLE_INTERMEDIATE -> leftMiddleIntermediateBone
		BoneType.LEFT_MIDDLE_DISTAL -> leftMiddleDistalBone
		BoneType.LEFT_RING_PROXIMAL -> leftRingProximalBone
		BoneType.LEFT_RING_INTERMEDIATE -> leftRingIntermediateBone
		BoneType.LEFT_RING_DISTAL -> leftRingDistalBone
		BoneType.LEFT_LITTLE_PROXIMAL -> leftLittleProximalBone
		BoneType.LEFT_LITTLE_INTERMEDIATE -> leftLittleIntermediateBone
		BoneType.LEFT_LITTLE_DISTAL -> leftLittleDistalBone
		BoneType.RIGHT_THUMB_METACARPAL -> rightThumbMetacarpalBone
		BoneType.RIGHT_THUMB_PROXIMAL -> rightThumbProximalBone
		BoneType.RIGHT_THUMB_DISTAL -> rightThumbDistalBone
		BoneType.RIGHT_INDEX_PROXIMAL -> rightIndexProximalBone
		BoneType.RIGHT_INDEX_INTERMEDIATE -> rightIndexIntermediateBone
		BoneType.RIGHT_INDEX_DISTAL -> rightIndexDistalBone
		BoneType.RIGHT_MIDDLE_PROXIMAL -> rightMiddleProximalBone
		BoneType.RIGHT_MIDDLE_INTERMEDIATE -> rightMiddleIntermediateBone
		BoneType.RIGHT_MIDDLE_DISTAL -> rightMiddleDistalBone
		BoneType.RIGHT_RING_PROXIMAL -> rightRingProximalBone
		BoneType.RIGHT_RING_INTERMEDIATE -> rightRingIntermediateBone
		BoneType.RIGHT_RING_DISTAL -> rightRingDistalBone
		BoneType.RIGHT_LITTLE_PROXIMAL -> rightLittleProximalBone
		BoneType.RIGHT_LITTLE_INTERMEDIATE -> rightLittleIntermediateBone
		BoneType.RIGHT_LITTLE_DISTAL -> rightLittleDistalBone
	}

	private fun getTrackerForBone(bone: BoneType?): Tracker? = when (bone) {
		BoneType.HEAD -> headTracker
		BoneType.NECK -> neckTracker
		BoneType.UPPER_CHEST -> upperChestTracker
		BoneType.CHEST -> chestTracker
		BoneType.WAIST -> waistTracker
		BoneType.HIP -> hipTracker
		BoneType.LEFT_UPPER_LEG -> leftUpperLegTracker
		BoneType.RIGHT_UPPER_LEG -> rightUpperLegTracker
		BoneType.LEFT_LOWER_LEG -> leftLowerLegTracker
		BoneType.RIGHT_LOWER_LEG -> rightLowerLegTracker
		BoneType.LEFT_FOOT -> leftFootTracker
		BoneType.RIGHT_FOOT -> rightFootTracker
		BoneType.LEFT_SHOULDER -> leftShoulderTracker
		BoneType.RIGHT_SHOULDER -> rightShoulderTracker
		BoneType.LEFT_UPPER_ARM -> leftUpperArmTracker
		BoneType.RIGHT_UPPER_ARM -> rightUpperArmTracker
		BoneType.LEFT_LOWER_ARM -> leftLowerArmTracker
		BoneType.RIGHT_LOWER_ARM -> rightLowerArmTracker
		BoneType.LEFT_HAND -> leftHandTracker
		BoneType.RIGHT_HAND -> rightHandTracker
		else -> null
	}

	/**
	 * Returns an array of all the non-tracker bones.
	 */
	val allHumanBones: Array<Bone>
		get() = arrayOf(
			headBone,
			neckBone,
			upperChestBone,
			chestBone,
			waistBone,
			hipBone,
			leftHipBone,
			rightHipBone,
			leftUpperLegBone,
			rightUpperLegBone,
			leftLowerLegBone,
			rightLowerLegBone,
			leftFootBone,
			rightFootBone,
			leftUpperShoulderBone,
			rightUpperShoulderBone,
			leftShoulderBone,
			rightShoulderBone,
			leftUpperArmBone,
			rightUpperArmBone,
			leftLowerArmBone,
			rightLowerArmBone,
			leftHandBone,
			rightHandBone,
			leftThumbMetacarpalBone,
			leftThumbProximalBone,
			leftThumbDistalBone,
			leftIndexProximalBone,
			leftIndexIntermediateBone,
			leftIndexDistalBone,
			leftMiddleProximalBone,
			leftMiddleIntermediateBone,
			leftMiddleDistalBone,
			leftRingProximalBone,
			leftRingIntermediateBone,
			leftRingDistalBone,
			leftLittleProximalBone,
			leftLittleIntermediateBone,
			leftLittleDistalBone,
			rightThumbMetacarpalBone,
			rightThumbProximalBone,
			rightThumbDistalBone,
			rightIndexProximalBone,
			rightIndexIntermediateBone,
			rightIndexDistalBone,
			rightMiddleProximalBone,
			rightMiddleIntermediateBone,
			rightMiddleDistalBone,
			rightRingProximalBone,
			rightRingIntermediateBone,
			rightRingDistalBone,
			rightLittleProximalBone,
			rightLittleIntermediateBone,
			rightLittleDistalBone,
		)

	/**
	 * Returns all the arm bones, tracker or not.
	 */
	private val allArmBones: Array<Bone>
		get() = arrayOf(
			leftUpperShoulderBone,
			rightUpperShoulderBone,
			leftShoulderBone,
			rightShoulderBone,
			leftUpperArmBone,
			rightUpperArmBone,
			leftElbowTrackerBone,
			rightElbowTrackerBone,
			leftLowerArmBone,
			rightLowerArmBone,
			leftHandBone,
			rightHandBone,
			leftHandTrackerBone,
			rightHandTrackerBone,
			leftThumbMetacarpalBone,
			leftThumbProximalBone,
			leftThumbDistalBone,
			leftIndexProximalBone,
			leftIndexIntermediateBone,
			leftIndexDistalBone,
			leftMiddleProximalBone,
			leftMiddleIntermediateBone,
			leftMiddleDistalBone,
			leftRingProximalBone,
			leftRingIntermediateBone,
			leftRingDistalBone,
			leftLittleProximalBone,
			leftLittleIntermediateBone,
			leftLittleDistalBone,
			rightThumbMetacarpalBone,
			rightThumbProximalBone,
			rightThumbDistalBone,
			rightIndexProximalBone,
			rightIndexIntermediateBone,
			rightIndexDistalBone,
			rightMiddleProximalBone,
			rightMiddleIntermediateBone,
			rightMiddleDistalBone,
			rightRingProximalBone,
			rightRingIntermediateBone,
			rightRingDistalBone,
			rightLittleProximalBone,
			rightLittleIntermediateBone,
			rightLittleDistalBone,
		)

	val hmdHeight: Float
		get() = headTracker?.position?.y ?: 0f

	/**
	 * Runs checks to know if we should (and are) performing the tracking of the
	 * left arm from the controller.
	 *
	 * @return a bool telling us if we are tracking the left arm from the
	 * controller or not.
	 */
	val isTrackingLeftArmFromController: Boolean
		get() = leftHandTracker != null && leftHandTracker!!.hasPosition && !forceArmsFromHMD

	/**
	 * Runs checks to know if we should (and are) performing the tracking of the
	 * right arm from the controller.
	 *
	 * @return a bool telling us if we are tracking the right arm from the
	 * controller or not.
	 */
	val isTrackingRightArmFromController: Boolean
		get() = rightHandTracker != null && rightHandTracker!!.hasPosition && !forceArmsFromHMD

	val trackersToReset: List<Tracker?>
		get() = listOf(
			neckTracker,
			upperChestTracker,
			chestTracker,
			waistTracker,
			hipTracker,
			leftUpperLegTracker,
			leftLowerLegTracker,
			leftFootTracker,
			rightUpperLegTracker,
			rightLowerLegTracker,
			rightFootTracker,
			leftLowerArmTracker,
			rightLowerArmTracker,
			leftUpperArmTracker,
			rightUpperArmTracker,
			leftHandTracker,
			rightHandTracker,
			leftShoulderTracker,
			rightShoulderTracker,
			leftThumbMetacarpalTracker,
			leftThumbProximalTracker,
			leftThumbDistalTracker,
			leftIndexProximalTracker,
			leftIndexIntermediateTracker,
			leftIndexDistalTracker,
			leftMiddleProximalTracker,
			leftMiddleIntermediateTracker,
			leftMiddleDistalTracker,
			leftRingProximalTracker,
			leftRingIntermediateTracker,
			leftRingDistalTracker,
			leftLittleProximalTracker,
			leftLittleIntermediateTracker,
			leftLittleDistalTracker,
			rightThumbMetacarpalTracker,
			rightThumbProximalTracker,
			rightThumbDistalTracker,
			rightIndexProximalTracker,
			rightIndexIntermediateTracker,
			rightIndexDistalTracker,
			rightMiddleProximalTracker,
			rightMiddleIntermediateTracker,
			rightMiddleDistalTracker,
			rightRingProximalTracker,
			rightRingIntermediateTracker,
			rightRingDistalTracker,
			rightLittleProximalTracker,
			rightLittleIntermediateTracker,
			rightLittleDistalTracker,
		)

	@JvmOverloads
	fun resetTrackersFull(resetSourceName: String?, bodyParts: List<Int> = ArrayList()) {
		humanPoseManager.server?.serverGuards?.onFullReset()

		var referenceRotation = IDENTITY
		headTracker?.let {
			if (bodyParts.isEmpty() || bodyParts.contains(BodyPart.HEAD)) {
				// Always reset the head (ifs in resetsHandler)
				it.resetsHandler.resetFull(referenceRotation)
			}
			referenceRotation = it.getRotation()
		}

		// Resets all axes of the trackers with the HMD as reference.
		for (tracker in trackersToReset) {
			// Only reset if tracker needsReset
			if (tracker != null && (tracker.allowReset || tracker.isHmd) && (bodyParts.isEmpty() || bodyParts.contains(tracker.trackerPosition?.bodyPart))) {
				tracker.resetsHandler.resetFull(referenceRotation)
			}
		}

		// Tell floorclip to reset its floor level on the next update
		// of the computed trackers
		if (!localizer.getEnabled()) {
			legTweaks.resetFloorLevel()
		}
		// SlimeVR Mod: standing straight, take the floor for the shin estimate
		shinFloorCalibrateFrames = 5
		legTweaks.resetBuffer()
		stanceSpread = 0f
		lastSittingLog = 0L
		localizer.reset()
		ikSolver.resetOffsets()
		LogManager.info("[HumanSkeleton] Reset: full ($resetSourceName)")
	}

	@VRServerThread
	@JvmOverloads
	fun resetTrackersYaw(resetSourceName: String?, bodyParts: List<Int> = TrackerUtils.allBodyPartsButFingers) {
		// SlimeVR Mod: standing or on a chair, legs all facing straight ahead look
		// stuck together, and feet really turned out turn in as soon as they move.
		val playerPose = PlayerPose.ofTrackers(trackerSkeleton)
		val upright = modCorrections && (playerPose == PlayerPose.STANDING || playerPose == PlayerPose.SITTING_IN_CHAIR)
		var extraYaw = if (upright) naturalLegYaw(RelaxedPose.forPose(playerPose, stayAlignedConfig, true)) else emptyMap()

		// Resets the yaw of the trackers with the head as reference.
		var referenceRotation = IDENTITY
		headTracker?.let {
			if (bodyParts.isEmpty() || bodyParts.contains(BodyPart.HEAD)) {
				// Only reset if head allowReset and isn't computed
				if (it.allowReset && !it.isComputed) {
					it.resetsHandler.resetYaw(referenceRotation)
				}
			}
			referenceRotation = it.getRotation()
		}
		if (modCorrections && !upright) extraYaw = lyingYaw(referenceRotation)
		val out = extraYaw.entries.joinToString { (tracker, yaw) -> "${tracker.trackerPosition} ${"%.0f".format(yaw)}" }
		for (tracker in trackersToReset) {
			// Only reset if tracker allowReset
			if (tracker != null && tracker.allowReset && (bodyParts.isEmpty() || bodyParts.contains(tracker.trackerPosition?.bodyPart))) {
				tracker.resetsHandler.resetYaw(Quaternion.rotationAroundYAxis(Angle.ofDeg(extraYaw[tracker] ?: 0f).toRad()) * referenceRotation)
			}
		}
		legTweaks.resetBuffer()
		if (upright && playerPose == PlayerPose.STANDING) measureStance()
		LogManager.info("[HumanSkeleton] Reset: yaw ($resetSourceName), $playerPose, extra yaw: $out")
	}

	/**
	 * SlimeVR Mod: lying down, turning the head on the pillow was read as turning
	 * the whole body: a head turned 30 deg gave a body 30 deg askew. The hips were
	 * also off when partly raised and rolled. From the feet to the top of the head
	 * the body is in line however it's rolled, so that line is aligned instead.
	 *
	 * Gives the yaw (deg) to add to the head's for each tracker, nothing if the
	 * head or the torso isn't lying.
	 */
	private fun lyingYaw(head: Quaternion): Map<Tracker, Float> {
		val up = { rotation: Quaternion -> rotation.sandwich(Vector3.POS_Y) }
		val lineYaw = { rotation: Quaternion -> up(rotation).let { Angle.ofRad(atan2(it.x, it.z)) } }
		val torso = listOfNotNull(hipTracker, waistTracker, chestTracker, upperChestTracker, neckTracker)
		val rotations = torso.associateWith { it.getAdjustedRotationForceStayAligned() }
		if (torso.isEmpty() || (rotations.values + head).any { abs(up(it).y) > LYING_MAX_UP }) return emptyMap()

		val headLine = lineYaw(head)
		val headYaw = head.project(Vector3.POS_Y).let { Angle.ofRad(2f * atan2(it.y, it.w)) }
		val turns = rotations.mapValues { (_, rotation) -> headLine - lineYaw(rotation) }
		val hips = torso.first()
		val facingUp = rotations.getValue(hips).sandwich(Vector3(0f, 0f, -1f)).y

		return trackersToReset.filterNotNull().associateWith {
			val yaw = when {
				it in turns -> trackerYaw(it) + turns.getValue(it)

				facingUp > LYING_ON_SIDE_MAX -> headLine

				facingUp < -LYING_ON_SIDE_MAX -> headLine + Angle.ofDeg(180f)

				// On the side the legs' yaw can't be read: they turn with the hips
				else -> trackerYaw(it) + turns.getValue(hips)
			}
			(yaw - headYaw).toDeg()
		}
	}

	/**
	 * How far (deg) each leg points outwards from the hips after a yaw reset (left
	 * is positive). Feet and legs turned out are natural (20 to 30 deg on real
	 * logs, when the torso only drifted by a few): that's kept. Turned in, or
	 * out too far, is drift: back to [relaxedPose].
	 */
	private fun naturalLegYaw(relaxedPose: RelaxedPose?): Map<Tracker, Float> {
		val hip = hipTracker?.let { trackerYaw(it) }
		val head = headTracker?.let { trackerYaw(it) }
		// Not aligned at all yet: nothing to keep
		val aligned = hip != null && head != null && abs((hip - head).toDeg()) < TORSO_ALIGNED_MAX
		val turnedOut = { tracker: Tracker?, side: Float, relaxed: Angle? ->
			tracker?.let {
				val rest = max(relaxed?.toDeg() ?: 0f, 0f)
				val now = if (aligned) (trackerYaw(it) - hip!!).toDeg() * side else rest
				val out = if (now in rest..LEG_TURNED_OUT_MAX) now else rest
				it to out * side
			}
		}
		return listOfNotNull(
			turnedOut(leftUpperLegTracker, 1f, relaxedPose?.upperLeg),
			turnedOut(leftLowerLegTracker, 1f, relaxedPose?.lowerLeg),
			turnedOut(leftFootTracker, 1f, relaxedPose?.foot),
			turnedOut(rightUpperLegTracker, -1f, relaxedPose?.upperLeg),
			turnedOut(rightLowerLegTracker, -1f, relaxedPose?.lowerLeg),
			turnedOut(rightFootTracker, -1f, relaxedPose?.foot),
		).toMap()
	}

	// SlimeVR Mod: how much each leg is opened (rad), see measureStance
	private var stanceSpread = 0f

	/**
	 * SlimeVR Mod: legs calibrated with the feet wide apart lean in when standing
	 * normally, down to feet going through each other. A standing yaw reset opens
	 * both legs by what's missing.
	 */
	private fun measureStance() {
		val hip = hipTracker ?: return
		val toLeft = Quaternion.rotationAroundYAxis(trackerYaw(hip).toRad()).sandwich(-Vector3.POS_X)
		val sideways = { tracker: Tracker?, bone: Bone ->
			tracker?.let { (it.getAdjustedRotationForceStayAligned().sandwich(NEG_Y) dot toLeft) * bone.length } ?: 0f
		}
		val gap = (leftUpperLegBone.getPosition() - rightUpperLegBone.getPosition()).len() +
			sideways(leftUpperLegTracker, leftUpperLegBone) +
			sideways(leftLowerLegTracker, leftLowerLegBone) -
			sideways(rightUpperLegTracker, rightUpperLegBone) -
			sideways(rightLowerLegTracker, rightLowerLegBone)
		val legLength = leftUpperLegBone.length + leftLowerLegBone.length
		stanceSpread = ((STANCE_MIN_GAP - gap) / 2f / legLength).coerceIn(0f, STANCE_SPREAD_MAX)
		LogManager.info("[HumanSkeleton] Stance: feet ${"%.0f".format(gap * 100f)} cm apart, legs opened by ${"%.1f".format(Math.toDegrees(stanceSpread.toDouble()))} deg each")
	}

	private fun spreadLegs() {
		if (stanceSpread == 0f) return
		val forward = hipBone.getLocalRotation().sandwich(Vector3(0f, 0f, -1f))
		val left = Quaternion.fromRotationVector(forward * stanceSpread)
		for (bone in listOf(leftUpperLegBone, leftKneeTrackerBone, leftLowerLegBone)) {
			bone.setRotationRaw(left * bone.getLocalRotation())
		}
		for (bone in listOf(rightUpperLegBone, rightKneeTrackerBone, rightLowerLegBone)) {
			bone.setRotationRaw(left.inv() * bone.getLocalRotation())
		}
	}

	/**
	 * if bodyParts is empty, this resets mounting for all trackers.
	 * Keep in mind TrackerResetsHandler.kt has some logic as well for which trackers get reset (feet)
	 */
	@VRServerThread
	@JvmOverloads
	fun resetTrackersMounting(resetSourceName: String?, bodyParts: List<Int>) {
		val trackersToReset = trackersToReset

		// TODO: PLEASE rewrite this handling at some point in the future... This is so
		//  hacky!! Surely there's a better way to check reset status - Butterscotch
		// If there's a server present (required for status) and any tracker reports a
		// non-zero reset status (indicates reset required), then block mounting reset,
		// as it requires a full reset first
		if (humanPoseManager.server != null && trackersToReset.any { it != null && it.needReset }) {
			LogManager.info("[HumanSkeleton] Reset: mounting ($resetSourceName) failed, reset required")
			return
		}

		// Resets the mounting orientation of the trackers with the HMD as reference.
		var referenceRotation = IDENTITY
		headTracker?.let {
			if (bodyParts.isEmpty() || bodyParts.contains(BodyPart.HEAD)) {
				// Only reset if head allowMounting or is computed but not HMD
				if (it.allowMounting || (it.isComputed && !it.isHmd)) {
					it.resetsHandler.resetMounting(referenceRotation)
				}
			}
			referenceRotation = it.getRotation()
		}

		for (tracker in trackersToReset) {
			// Only reset if tracker needsMounting
			if (tracker != null && tracker.allowMounting && (bodyParts.isEmpty() || bodyParts.contains(tracker.trackerPosition?.bodyPart))) {
				tracker.resetsHandler.resetMounting(referenceRotation)
			}
		}
		legTweaks.resetBuffer()
		localizer.reset()

		if (humanPoseManager.server != null) {
			humanPoseManager.server.configManager.vrConfig.resetsConfig.lastMountingMethod =
				MountingMethods.AUTOMATIC
			if (!humanPoseManager.server.trackingChecklistManager.resetMountingCompleted) {
				humanPoseManager.server.trackingChecklistManager.resetMountingCompleted = bodyParts.any { it ->
					val defaultParts = if (humanPoseManager.server.configManager.vrConfig.resetsConfig.resetMountingFeet) {
						TrackerUtils.allBodyPartsButFingers
					} else {
						TrackerUtils.allBodyPartsButFingersAndFeets
					}

					return@any defaultParts.contains(it)
				}
			}
			if (!humanPoseManager.server.trackingChecklistManager.feetResetMountingCompleted) {
				humanPoseManager.server.trackingChecklistManager.feetResetMountingCompleted = bodyParts.any { TrackerUtils.feetsBodyParts.contains(it) }
			}
			humanPoseManager.server.configManager.saveConfig()
		}

		LogManager.info("[HumanSkeleton] Reset: mounting ($resetSourceName)")
	}

	/**
	 * SlimeVR Mod: after each full reset then every 5 min, the log gets the feet
	 * when standing, or the thigh bends, the hip roll and the knee height gap when
	 * sitting (thighs bent more than 60 deg), to see where problems come from.
	 */
	private fun logSitting() {
		val left = leftUpperLegTracker ?: return
		val right = rightUpperLegTracker ?: return
		val now = System.currentTimeMillis()
		if (now - lastSittingLog < 300_000L) return
		val bendLeft = acos((-left.getRotation().sandwich(NEG_Y).y).coerceIn(-1f, 1f))
		val bendRight = acos((-right.getRotation().sandwich(NEG_Y).y).coerceIn(-1f, 1f))
		if (max(bendLeft, bendRight) < 0.35f) {
			lastSittingLog = now
			logStanding()
		}
		if (min(bendLeft, bendRight) < 1.05f) return
		lastSittingLog = now
		val hipSide = hipBone.getGlobalRotation().sandwich(Vector3.POS_X)
		val deg = { r: Float -> "%.1f".format(Math.toDegrees(r.toDouble())) }
		LogManager.info(
			"[HumanSkeleton] Sitting: thighs left ${deg(bendLeft)} right ${deg(bendRight)} deg" +
				", hip roll ${deg(kotlin.math.asin(hipSide.y.coerceIn(-1f, 1f)))} deg" +
				", knee level ${deg(legTweaksConfig.kneeLevel)} deg, knee height left - right ${"%.1f".format((leftUpperLegBone.getTailPosition().y - rightUpperLegBone.getTailPosition().y) * 100f)} cm$batteries",
		)
	}
	private var lastSittingLog = 0L

	/** The voltages, to adjust the battery curve (TrackersUDPServer) to the real trackers */
	private val batteries: String
		get() = ", batteries ${trackersToReset.mapNotNull { it?.batteryVoltage }.joinToString(" ") { "%.2f".format(it) }} V"

	/** Feet sent to SteamVR: gap seen from the hips, and how far they are held */
	private fun logStanding() {
		val left = computedLeftFootTracker?.position ?: return
		val right = computedRightFootTracker?.position ?: return
		val cm = { m: Float -> "%.0f".format(m * 100f) }
		val gap = hipBone.getGlobalRotation().inv().sandwich(left - right)
		val heldLeft = left - leftFootTrackerBone.getTailPosition()
		val heldRight = right - rightFootTrackerBone.getTailPosition()
		LogManager.info(
			"[HumanSkeleton] Standing: feet ${cm(-gap.x)} cm apart, left ${cm(-gap.z)} cm ahead" +
				", held off by ${cm(heldLeft.len())} and ${cm(heldRight.len())} cm$batteries",
		)
	}

	@VRServerThread
	fun clearTrackersMounting(resetSourceName: String?) {
		headTracker?.let {
			if (it.allowMounting) it.resetsHandler.clearMounting()
		}
		for (tracker in trackersToReset) {
			if (tracker != null &&
				tracker.allowMounting
			) {
				tracker.resetsHandler.clearMounting()
			}
		}
		legTweaks.resetBuffer()
		LogManager.info("[HumanSkeleton] Clear: mounting ($resetSourceName)")

		if (humanPoseManager.server != null) {
			humanPoseManager.server.trackingChecklistManager.resetMountingCompleted = false
			humanPoseManager.server.trackingChecklistManager.feetResetMountingCompleted = false
			humanPoseManager.server.configManager.saveConfig()
		}
	}

	fun updateTapDetectionConfig() {
		tapDetectionManager?.refresh()
	}

	fun updateLegTweaksConfig() {
		legTweaks.updateConfig()
	}

	/**
	 * Does not save to config
	 */
	fun setLegTweaksStateTemp(
		skatingCorrection: Boolean,
		floorClip: Boolean,
		toeSnap: Boolean,
		footPlant: Boolean,
	) {
		legTweaks.setSkatingCorrectionEnabled(skatingCorrection)
		legTweaks.setFloorClipEnabled(floorClip)
		legTweaks.toeSnapEnabled = toeSnap
		legTweaks.footPlantEnabled = footPlant
	}

	/**
	 * Resets to config values
	 */
	fun clearLegTweaksStateTemp(
		skatingCorrection: Boolean,
		floorClip: Boolean,
		toeSnap: Boolean,
		footPlant: Boolean,
	) {
		// only reset the true values as they are a mask for what to reset
		if (skatingCorrection) {
			legTweaks
				.setSkatingCorrectionEnabled(
					humanPoseManager.getToggle(SkeletonConfigToggles.SKATING_CORRECTION),
				)
		}
		if (floorClip) {
			legTweaks
				.setFloorClipEnabled(humanPoseManager.getToggle(SkeletonConfigToggles.FLOOR_CLIP))
		}
		if (toeSnap) legTweaks.toeSnapEnabled = humanPoseManager.getToggle(SkeletonConfigToggles.TOE_SNAP)
		if (footPlant) legTweaks.footPlantEnabled = humanPoseManager.getToggle(SkeletonConfigToggles.FOOT_PLANT)
	}

	val legTweaksState: BooleanArray
		get() {
			val state = BooleanArray(4)
			state[0] = legTweaks.floorClipEnabled
			state[1] = legTweaks.skatingCorrectionEnabled
			state[2] = legTweaks.toeSnapEnabled
			state[3] = legTweaks.footPlantEnabled
			return state
		}

	/**
	 * Master enable/disable of all leg tweaks (for Autobone)
	 */
	@VRServerThread
	fun setLegTweaksEnabled(value: Boolean) {
		legTweaks.enabled = value
	}

	/**
	 * enable/disable IK solver (for Autobone)
	 */
	@VRServerThread
	fun setIKSolverEnabled(value: Boolean) {
		ikSolver.enabled = value
	}

	@VRServerThread
	fun setFloorclipEnabled(value: Boolean) {
		humanPoseManager.setToggle(SkeletonConfigToggles.FLOOR_CLIP, value)
	}

	@VRServerThread
	fun setSkatingCorrectionEnabled(value: Boolean) {
		humanPoseManager.setToggle(SkeletonConfigToggles.SKATING_CORRECTION, value)
	}

	fun getPauseTracking(): Boolean = pauseTracking

	fun setPauseTracking(pauseTracking: Boolean, sourceName: String?) {
		if (!pauseTracking && this.pauseTracking) {
			// If unpausing tracking, clear the legtweaks buffer
			legTweaks.resetBuffer()
		}
		this.pauseTracking = pauseTracking
		LogManager.info("[HumanSkeleton] ${if (pauseTracking) "Pause" else "Unpause"} tracking ($sourceName)")
		// Report the new state of tracking pause
		humanPoseManager.trackingPauseHandler.sendTrackingPauseState(pauseTracking)
	}

	fun togglePauseTracking(sourceName: String?): Boolean {
		val newState = !pauseTracking
		setPauseTracking(newState, sourceName)
		return newState
	}
}
