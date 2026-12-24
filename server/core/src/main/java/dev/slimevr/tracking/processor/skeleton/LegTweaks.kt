package dev.slimevr.tracking.processor.skeleton

import com.jme3.math.FastMath
import dev.slimevr.config.LegTweaksConfig
import dev.slimevr.tracking.processor.Bone
import dev.slimevr.tracking.processor.config.SkeletonConfigToggles
import io.github.axisangles.ktmath.EulerAngles
import io.github.axisangles.ktmath.EulerOrder
import io.github.axisangles.ktmath.Quaternion
import io.github.axisangles.ktmath.Vector3
import kotlin.math.*

class LegTweaks(private val skeleton: HumanSkeleton) {
	/**
	 * here is an explanation of each parameter that may need explaining
	 * STANDING_CUTOFF_VERTICAL is the percentage the hip has to be below its
	 * position at calibration to register as the user not standing
	 * MAX_DISENGAGEMENT_OFFSET is how much the floor will be shifted to allow
	 * an offset to happen smoothly DYNAMIC_DISPLACEMENT_CUTOFF is the percent
	 * of downwards rotation that can contribute to dynamic displacement
	 * MAX_DYNAMIC_DISPLACEMENT is the max amount the floor will be moved up to
	 * account for the foot rotating downward and needing to be put higher to
	 * avoid clipping in the game world MIN_ACCEPTABLE_ERROR and
	 * MAX_ACCEPTABLE_ERROR Defines the distance where CORRECTION_WEIGHT_MIN and
	 * CORRECTION_WEIGHT_MAX are calculating a percent of velocity to correct
	 * rather than using the min or max FLOOR_CALIBRATION_OFFSET is the amount
	 * the floor plane is shifted up. This can help the feet from floating
	 * slightly above the ground
	 */

	companion object {
		// clip correction
		const val DYNAMIC_DISPLACEMENT_CUTOFF = 1.0f
		const val FLOOR_CALIBRATION_OFFSET = 0.0025f

		// skating correction
		private const val MIN_ACCEPTABLE_ERROR = 0.01f
		private const val MAX_ACCEPTABLE_ERROR = 0.05f
		private const val CORRECTION_WEIGHT_MIN = 0.55f
		private const val CORRECTION_WEIGHT_MAX = 0.70f
		private const val CONTINUOUS_CORRECTION_DIST = 0.5f
		private const val CONTINUOUS_CORRECTION_WARMUP = 175

		// knee / hip correction
		private const val KNEE_CORRECTION_WEIGHT = 0.00f
		private const val KNEE_LATERAL_WEIGHT = 0.8f
		private const val WAIST_PUSH_WEIGHT = 0.2f

		// COM calculation
		private const val HEAD_MASS = 0.0827f
		private const val THORAX_MASS = 0.1870f
		private const val ABDOMEN_MASS = 0.1320f
		private const val PELVIS_MASS = 0.1530f
		private const val THIGH_MASS = 0.1122f
		private const val LEG_AND_FOOT_MASS = 0.0620f
		private const val UPPER_ARM_MASS = 0.0263f
		private const val FOREARM_AND_HAND_MASS = 0.0224f

		// rotation correction
		private const val ROTATION_CORRECTION_VERTICAL = 0.1f
		private const val MAXIMUM_CORRECTION_ANGLE = 0.4f
		private const val MAXIMUM_CORRECTION_ANGLE_DELTA = 0.7f
		private const val MAXIMUM_TOE_DOWN_ANGLE = 0.8f
		private const val TOE_SNAP_COOLDOWN = 3.0f
		private const val MIN_DISTANCE_FOR_PLANT = 0.025f
		private const val MAX_DISTANCE_FOR_PLANT = 0.075f

		// misc
		const val NEARLY_ZERO = 0.001f
		private const val STANDING_CUTOFF_VERTICAL = 0.65f
		private const val MAX_DISENGAGEMENT_OFFSET = 0.30f
		private const val DEFAULT_ARM_DISTANCE = 0.15f
		private const val MAX_CORRECTION_STRENGTH_DELTA = 1.0f

		// SlimeVR Mod: below this, the shin is lying down (kneeling)
		private const val KNEELING_SHIN_UPRIGHT = 0.5f

		// SlimeVR Mod: time for an unlocked foot to glide back (seconds)
		private const val UNLOCK_BLEND_TIME = 0.25f

		// SlimeVR Mod: pelvis more tilted than ~60 deg: lying, feet never held
		private const val PELVIS_UPRIGHT_FOR_LOCK = 0.5f

		// SlimeVR Mod: foot lock from the foot tracker itself. The foot is
		// planted when its tracker is still (it doesn't depend on the computed
		// position, which moves when the hips move)
		private const val IMU_LOCK_ACCEL = 1.0f // m/s^2, linear acceleration
		private const val IMU_LOCK_GYRO = 0.6f // rad/s (~35 deg/s)
		private const val IMU_LOCK_DELAY = 0.06f // s still before locking

		// A locked foot only lets go on a clear move, not on the shakes and
		// rolls of a planted foot when the hips move fast or hard: the foot
		// tilted away from how it was planted (heel or toes lifted), or pushed
		// for a while (a real step)
		private const val IMU_UNLOCK_TILT = 0.35f // rad (~20 deg), turning in place doesn't count
		private const val IMU_UNLOCK_ACCEL = 3.0f // m/s^2
		private const val IMU_UNLOCK_PUSH_TIME = 0.05f // s above IMU_UNLOCK_ACCEL

		// A foot slid on the floor (dance glides, dragging steps) neither
		// tilts nor pushes hard, but it keeps going one way: its sideways
		// acceleration adds up to a speed, the shakes of a planted foot cancel
		// out. Forgetting the old speed keeps tracker noise from adding up.
		private const val IMU_UNLOCK_SLIDE_SPEED = 0.15f // m/s
		private const val IMU_SLIDE_MEMORY = 0.3f // s

		// No relock while the foot is still shown moving (mid-glide)
		private const val IMU_RELOCK_MAX_FOOT_SPEED = 0.15f // m/s

		// Safety: a foot slid slowly on the floor still follows the tracker
		// Under half the feet gap: at 0.3 the body could turn half around with the
		// feet still held, crossed. Squats and hip sways stay under 0.12.
		private const val IMU_LOCK_MAX_DRIFT = 0.15f // m, sideways from the lock

		private const val IMU_RELOCK_MAX_OFFSET = 0.05f // m, back near the tracker first

		// A held foot that is about flat is on the floor. The computed height is
		// off by up to ~10 cm in a squat, on a chair, getting up fast (the headset
		// is ahead of the trackers) or looking down, so the foot glides to the
		// floor and stays there. Otherwise (step, tiptoes) it follows its height.
		private const val IMU_LOCK_MAX_HEIGHT = 0.15f // m from the computed height
		private const val PLANTED_MAX_HEIGHT = 0.25f // m, for a foot already planted
		private const val PLANTED_MAX_TOE_TILT = 0.3f // foot tilted under ~17 deg
		private const val PLANTED_MAX_ABOVE_OTHER = 0.08f // m, higher than the other foot: on something
		private const val PLANTED_GLIDE_TIME = 0.3f // s
		private const val PLANTED_MAX_HIP_SHIFT = 0.06f // m

		// Two feet side by side on the floor can't be closer than this
		private const val PLANTED_FEET_MIN_GAP = 0.2f // m

		// Seated, a foot slid on the floor (without lifting it) doesn't tilt
		// or shake: it is seen by the leg changing shape, the foot moving
		// away from where it was under the hips
		private const val SEATED_THIGH_DOWN_MAX = -0.6f // thigh less than ~37 deg below flat
		private const val SEATED_SHIN_UPRIGHT = 0.75f // shin within ~40 deg of upright (not a squat)
		private const val SEATED_UNLOCK_SLIDE = 0.06f // m
		private const val SEATED_LEG_STILL_SPEED = 0.1f // m/s, relock once the leg stops

		// shortcut: the v21 protocol has no free setting for a mod profile, so
		// the lap dance profile is marked by a skating correction strength the
		// sliders can't reach (10 % steps). Upgrade if the mod gets its own field.
		const val LAP_DANCE_MARK = 0.35f

		// Lap dance: the floor is used a lot, so it lets the legs sink less
		// under it when the hips are low (normally up to 30 cm)
		private const val LAP_DANCE_DISENGAGEMENT_OFFSET = 0.15f
	}

	// state variables
	var floorLevel = 0f
		private set
	private var hipToFloorDist = 0f
	private var currentDisengagementOffset = 0.0f
	private var footLength = 0.0f
	private var currentCorrectionStrength = 0.3f // default value

	private var initialized = true
	var enabled = true // master switch

	private var alwaysUseFloorclip = false
	var floorClipEnabled = false
		private set
	var skatingCorrectionEnabled = false
		private set
	var toeSnapEnabled = false
	var footPlantEnabled = false
	private var active = false
	private var leftFramesLocked = 0
	private var rightFramesLocked = 0
	private var leftFramesUnlocked = 0
	private var rightFramesUnlocked = 0
	private var leftToeAngle = 0.0f
	private var leftToeTouched = false
	private var rightToeAngle = 0.0f
	private var rightToeTouched = false
	private var localizerMode = false

	/** SlimeVR Mod: lap dance profile on (see LAP_DANCE_MARK) */
	var lapDance = false
		private set

	// SlimeVR Mod: foot lock from the foot trackers
	private class ImuFootLock {
		var locked = false
		var stillTime = 0f
		var lockPosition = Vector3.NULL
		var lockRotation = Quaternion.IDENTITY
		var lockLeg = Vector3.NULL
		var previousLeg = Vector3.NULL
		var previousPosition = Vector3.NULL
		var slideVelocity = Vector3.NULL
		var pushTime = 0f
		var offset = Vector3.NULL
		var previousRotation: Quaternion? = null
		var onFloor = false
	}
	private val leftImuLock = ImuFootLock()
	private val rightImuLock = ImuFootLock()

	/** SlimeVR Mod: both feet held flat on the floor */
	val feetPlanted: Boolean
		get() = leftImuLock.locked && leftImuLock.onFloor && rightImuLock.locked && rightImuLock.onFloor

	// config
	private var config: LegTweaksConfig? = null

	// leg data
	private var leftFootPosition = Vector3.NULL
	private var rightFootPosition = Vector3.NULL
	private var leftKneePosition = Vector3.NULL
	private var rightKneePosition = Vector3.NULL
	private var hipPosition = Vector3.NULL
	private var leftFootRotation = Quaternion.IDENTITY
	private var rightFootRotation = Quaternion.IDENTITY

	private var leftFootAcceleration = Vector3.NULL
	private var rightFootAcceleration = Vector3.NULL
	private var leftLowerLegAcceleration = Vector3.NULL
	private var rightLowerLegAcceleration = Vector3.NULL

	// buffer for holding previous frames of data
	var bufferHead = LegTweaksBuffer()
		private set
	private var bufferInvalid = true

	constructor(skeleton: HumanSkeleton, config: LegTweaksConfig) : this(skeleton) {
		this.config = config
		updateConfig()
	}

	fun resetFloorLevel() {
		initialized = false
	}

	fun setFloorClipEnabled(floorClipEnabled: Boolean) {
		this.floorClipEnabled = floorClipEnabled

		// reset the buffer
		bufferHead = LegTweaksBuffer()
		bufferInvalid = true
	}

	fun setSkatingCorrectionEnabled(skatingCorrectionEnabled: Boolean) {
		this.skatingCorrectionEnabled = skatingCorrectionEnabled

		// reset the buffer
		bufferHead = LegTweaksBuffer()
		bufferInvalid = true
	}

	fun setLocalizerMode(value: Boolean) {
		localizerMode = value
		if (value) setFloorLevel(0.0f)
	}

	fun resetBuffer() {
		bufferInvalid = true
		// SlimeVR Mod: forget the foot locks after a reset
		for (lock in listOf(leftImuLock, rightImuLock)) {
			lock.locked = false
			lock.stillTime = 0f
			lock.pushTime = 0f
			lock.slideVelocity = Vector3.NULL
			lock.offset = Vector3.NULL
			lock.previousRotation = null
		}
	}

	fun setConfig(config: LegTweaksConfig) {
		this.config = config
		updateConfig()
	}

	fun updateConfig() {
		if (config == null) return

		updateHyperParameters(config!!.correctionStrength)
		lapDance = abs(config!!.correctionStrength - LAP_DANCE_MARK) < 0.001f
		floorClipEnabled =
			skeleton.humanPoseManager.getToggle(SkeletonConfigToggles.FLOOR_CLIP)
		alwaysUseFloorclip = config!!.alwaysUseFloorclip
		skatingCorrectionEnabled = skeleton.humanPoseManager
			.getToggle(SkeletonConfigToggles.SKATING_CORRECTION)
		toeSnapEnabled =
			skeleton.humanPoseManager.getToggle(SkeletonConfigToggles.TOE_SNAP)
		footPlantEnabled =
			skeleton.humanPoseManager.getToggle(SkeletonConfigToggles.FOOT_PLANT)
	}

	// tweak the position of the legs based on data from the last frames
	fun tweakLegs() {
		// If user doesn't have knees or legtweaks is disabled,
		// don't spend time doing calculations!
		if ((!skeleton.hasKneeTrackers && !alwaysUseFloorclip) || !enabled) return

		// update the class with the latest data from the skeleton
		// if false is returned something indicated that the legs should not
		// be tweaked
		preUpdate()

		// SlimeVR Mod: lying in bed the floor means nothing (feet and knees
		// were pushed up and the feet turned flat now and then: jerky legs)
		val inBed = skeleton.modCorrections && !isPelvisUpright() && !lapDance

		// correct foot rotation's (Foot plant & Toe snap)
		if ((footPlantEnabled || toeSnapEnabled) && !inBed) correctFootRotations()

		// push the feet up if needed (Floor clip)
		// SlimeVR Mod: sitting on a seat, the feet stay above the floor even with
		// floor clip off (they went through it)
		val seated = skeleton.modCorrections &&
			(isSeated(skeleton.leftUpperLegBone, skeleton.leftLowerLegBone) || isSeated(skeleton.rightUpperLegBone, skeleton.rightLowerLegBone))
		if ((floorClipEnabled || seated) && !localizerMode && !inBed) correctClipping()

		// correct for skating if needed (Skating correction)
		// SlimeVR Mod: with foot trackers, the lock comes from the trackers
		if (skatingCorrectionEnabled) {
			if (skeleton.modCorrections && skeleton.leftFootTracker != null && skeleton.rightFootTracker != null) {
				lockFeetFromTrackers()
			} else {
				correctSkating()
			}
		}

		// calculate the correction for the knees
		if (initialized) solveLowerBody()

		// populate the corrected data into the current frame
		bufferHead
			.setCorrectedPositions(
				leftFootPosition,
				rightFootPosition,
				leftKneePosition,
				rightKneePosition,
				hipPosition,
			)

		// Set the corrected positions in the skeleton
		skeleton.computedHipTracker?.position = hipPosition
		skeleton.computedLeftKneeTracker?.position = leftKneePosition
		skeleton.computedRightKneeTracker?.position = rightKneePosition
		skeleton.computedLeftFootTracker?.position = leftFootPosition
		skeleton.computedRightFootTracker?.position = rightFootPosition
	}

	// update the hyperparameters with the config
	private fun updateHyperParameters(newStrength: Float) {
		LegTweaksBuffer.setSkatingVelocityThreshold(
			getScaledHyperParameter(
				newStrength,
				LegTweaksBuffer.getSkatingVelocityThreshold(),
			),
		)
		LegTweaksBuffer.setSkatingAccelerationThreshold(
			getScaledHyperParameter(
				newStrength,
				LegTweaksBuffer.getSkatingAccelerationThreshold(),
			),
		)
		currentCorrectionStrength = newStrength
	}

	private fun getScaledHyperParameter(newStrength: Float, currentValue: Float): Float = currentValue - currentCorrectionStrength * MAX_CORRECTION_STRENGTH_DELTA + newStrength * MAX_CORRECTION_STRENGTH_DELTA

	private fun setFloorLevel(floorLevel: Float) {
		this.floorLevel = floorLevel
		hipToFloorDist = hipPosition.y - floorLevel
	}

	// set the vectors in this object to the vectors in the skeleton
	private fun setVectors() {
		// set the positions of the feet and knees to the skeleton's
		// current positions
		hipPosition = skeleton.computedHipTracker?.position ?: Vector3.NULL
		leftKneePosition = skeleton.computedLeftKneeTracker?.position ?: Vector3.NULL
		rightKneePosition = skeleton.computedRightKneeTracker?.position ?: Vector3.NULL
		leftFootPosition = skeleton.computedLeftFootTracker?.position ?: Vector3.NULL
		rightFootPosition = skeleton.computedRightFootTracker?.position ?: Vector3.NULL
		leftFootRotation = skeleton.computedLeftFootTracker?.getRotation() ?: Quaternion.NULL
		rightFootRotation = skeleton.computedRightFootTracker?.getRotation() ?: Quaternion.NULL

		// get the vector for acceleration of the feet and lower legs
		leftFootAcceleration =
			if (skeleton.leftFootTracker != null) skeleton.leftFootTracker!!.getAcceleration() else Vector3.NULL
		rightFootAcceleration =
			if (skeleton.rightFootTracker != null) skeleton.rightFootTracker!!.getAcceleration() else Vector3.NULL
		leftLowerLegAcceleration =
			if (skeleton.leftLowerLegTracker != null) skeleton.leftLowerLegTracker!!.getAcceleration() else Vector3.NULL
		rightLowerLegAcceleration =
			if (skeleton.rightLowerLegTracker != null) skeleton.rightLowerLegTracker!!.getAcceleration() else Vector3.NULL
	}

	// updates the object with the latest data from the skeleton
	private fun preUpdate() {
		// populate the vectors with the latest data
		setVectors()

		// if not initialized, we need to calculate some values from this frame
		// to be used later (must happen immediately after reset)
		if (!initialized) {
			setFloorLevel(((leftFootPosition.y + rightFootPosition.y) / 2f + FLOOR_CALIBRATION_OFFSET))

			// invalidate the buffer since the non-initialized output may be
			// very wrong
			bufferInvalid = true
			initialized = true
		}

		// update the foot length
		footLength = skeleton.leftFootBone.length

		// if the user is standing start checking for a good time to enable leg
		// tweaks
		active = isStanding()

		// if the buffer is invalid add all the extra info
		if (bufferInvalid && !localizerMode) {
			bufferHead
				.setPositions(
					leftFootPosition,
					rightFootPosition,
					leftKneePosition,
					rightKneePosition,
					hipPosition,
				)

			// if active correct clipping before populating corrected positions
			if (active) {
				correctClipping()
			}

			bufferHead
				.setCorrectedPositions(
					leftFootPosition,
					rightFootPosition,
					leftKneePosition,
					rightKneePosition,
					hipPosition,
				)
			bufferHead.leftLegState = LegTweaksBuffer.UNLOCKED
			bufferHead.rightLegState = LegTweaksBuffer.UNLOCKED
			bufferInvalid = false
		}

		// update the buffer
		val leftFloorLevel: Float = (
			floorLevel +
				footLength *
				getFootOffset(leftFootRotation) -
				currentDisengagementOffset
			)
		val rightFloorLevel: Float = (
			floorLevel +
				footLength *
				getFootOffset(rightFootRotation) -
				currentDisengagementOffset
			)
		val leftFootAccel =
			if (skeleton.leftFootTracker != null) leftFootAcceleration else leftLowerLegAcceleration
		val rightFootAccel =
			if (skeleton.rightFootTracker != null) rightFootAcceleration else rightLowerLegAcceleration
		val detectionMode =
			if (skeleton.leftFootTracker != null && skeleton.rightFootTracker != null) LegTweaksBuffer.FOOT_ACCEL else LegTweaksBuffer.ANKLE_ACCEL
		val centerOfMass: Vector3 = computeCenterOfMass()

		// update the buffer head
		bufferHead = LegTweaksBuffer(
			leftFootPosition,
			rightFootPosition,
			leftKneePosition,
			rightKneePosition,
			leftFootRotation,
			rightFootRotation,
			leftFloorLevel,
			rightFloorLevel,
			leftFootAccel,
			rightFootAccel,
			detectionMode,
			hipPosition,
			centerOfMass,
			bufferHead,
			active,
		)

		// update the lock duration counters
		updateLockStateCounters()
	}

	// returns true if the foot is clipped and false if it is not
	private fun isClipped(leftOffset: Float, rightOffset: Float): Boolean = (
		leftFootPosition.y < floorLevel + leftOffset * footLength ||
			rightFootPosition.y < floorLevel + rightOffset * footLength
		)

	// corrects the foot position to be above the floor level that is calculated
	// on calibration
	private fun correctClipping() {
		// calculate how angled down the feet are as a scalar value between 0
		// and 1 (0 = flat, 1 = max angle)
		// SlimeVR Mod: when kneeling or sitting on the heels the knee touches
		// the floor and the foot lies flat behind it, so the "on tiptoes" offset
		// would push the leg (and the knee) up for nothing
		val leftKneeling = skeleton.modCorrections && isKneeling(leftKneePosition, leftFootPosition)
		val rightKneeling = skeleton.modCorrections && isKneeling(rightKneePosition, rightFootPosition)
		val leftOffset: Float = if (leftKneeling) 0f else getFootOffset(leftFootRotation)
		val rightOffset: Float = if (rightKneeling) 0f else getFootOffset(rightFootRotation)

		// if there is no clipping, return
		if (!isClipped(leftOffset, rightOffset) &&
			!(leftKneeling && leftKneePosition.y < floorLevel - currentDisengagementOffset) &&
			!(rightKneeling && rightKneePosition.y < floorLevel - currentDisengagementOffset)
		) {
			return
		}

		// move the feet to their new positions
		var avgOffset = 0f
		val leftFootUp = clipDisplacement(leftFootPosition.y, leftOffset)
		// Standing, the knee follows the foot. Kneeling, each one only goes
		// up to the floor, so the knee isn't lifted because of the foot.
		val leftKneeUp = if (leftKneeling) clipDisplacement(leftKneePosition.y, 0f) else leftFootUp
		if (leftFootUp > 0f || leftKneeUp > 0f) {
			leftFootPosition = Vector3(leftFootPosition.x, leftFootPosition.y + leftFootUp, leftFootPosition.z)
			leftKneePosition = Vector3(leftKneePosition.x, leftKneePosition.y + leftKneeUp, leftKneePosition.z)
			avgOffset += max(leftFootUp, leftKneeUp)
		}
		val rightFootUp = clipDisplacement(rightFootPosition.y, rightOffset)
		// Standing, the knee follows the foot. Kneeling, each one only goes
		// up to the floor, so the knee isn't lifted because of the foot.
		val rightKneeUp = if (rightKneeling) clipDisplacement(rightKneePosition.y, 0f) else rightFootUp
		if (rightFootUp > 0f || rightKneeUp > 0f) {
			rightFootPosition = Vector3(rightFootPosition.x, rightFootPosition.y + rightFootUp, rightFootPosition.z)
			rightKneePosition = Vector3(rightKneePosition.x, rightKneePosition.y + rightKneeUp, rightKneePosition.z)
			avgOffset += max(rightFootUp, rightKneeUp)
		}

		hipPosition = Vector3(
			hipPosition.x,
			hipPosition.y + avgOffset / 2 * WAIST_PUSH_WEIGHT,
			hipPosition.z,
		)
	}

	/** SlimeVR Mod: how much a point has to go up to stay above the floor */
	private fun clipDisplacement(height: Float, offset: Float): Float {
		val floor = floorLevel + footLength * offset - currentDisengagementOffset
		return if (height < floor) floor - height else 0f
	}

	/**
	 * SlimeVR Mod: the shin is closer to flat than upright, so the player is
	 * kneeling or sitting on their heels
	 */
	private fun isKneeling(kneePosition: Vector3, footPosition: Vector3): Boolean {
		val shin = kneePosition - footPosition
		val length = shin.len()
		if (length < NEARLY_ZERO) return false
		return shin.y / length < KNEELING_SHIN_UPRIGHT
	}

	// based on the data from the last frame compute a new position that reduces
	// ice skating
	private fun correctSkating() {
		// for either foot that is locked get its position (x and z only we let
		// y move freely) and set it to be there
		val bufPrev = bufferHead.parent ?: return

		// SlimeVR Mod: no lock on a kneeling leg (knee and foot on the floor),
		// otherwise the knees open up when sitting on the heels
		// Same when lying or half lying (in bed): the feet are never held
		val lying = skeleton.modCorrections && !isPelvisUpright()
		val leftKneeling = lying || (skeleton.modCorrections && isKneeling(leftKneePosition, leftFootPosition))
		val rightKneeling = lying || (skeleton.modCorrections && isKneeling(rightKneePosition, rightFootPosition))

		if (bufferHead.leftLegState == LegTweaksBuffer.LOCKED && !leftKneeling) {
			leftFootPosition = Vector3(
				bufPrev
					.leftFootPositionCorrected
					.x,
				leftFootPosition.y,
				bufPrev
					.leftFootPositionCorrected
					.z,
			)
		}
		if (bufferHead.rightLegState == LegTweaksBuffer.LOCKED && !rightKneeling) {
			rightFootPosition = Vector3(
				bufPrev
					.rightFootPositionCorrected
					.x,
				rightFootPosition.y,
				bufPrev
					.rightFootPositionCorrected
					.z,
			)
		}

		// for either foot that is unlocked get its last position and calculate
		// its position for this frame. the amount of displacement is based on
		// the distance between the last position, the current position, and
		// the hyperparameters
		// SlimeVR Mod: an unlocked foot glides back to its real position over a
		// short time instead of jumping, so lifting a foot stays smooth
		if (!skeleton.modCorrections) {
			// Official behavior ("Origine" profile)
			if (bufferHead.leftLegState == LegTweaksBuffer.UNLOCKED) {
				leftFootPosition = correctUnlockedFootTracker(leftFootPosition, bufPrev.leftFootPosition, bufPrev.leftFootPositionCorrected, bufferHead.leftFootVelocity, leftFramesUnlocked)
			}
			if (bufferHead.rightLegState == LegTweaksBuffer.UNLOCKED) {
				rightFootPosition = correctUnlockedFootTracker(rightFootPosition, bufPrev.rightFootPosition, bufPrev.rightFootPositionCorrected, bufferHead.rightFootVelocity, rightFramesUnlocked)
			}
			return
		}
		if (bufferHead.leftLegState == LegTweaksBuffer.UNLOCKED || leftKneeling) {
			leftFootPosition = blendUnlockedFoot(leftFootPosition, bufPrev.leftFootPosition, bufPrev.leftFootPositionCorrected)
		}
		if (bufferHead.rightLegState == LegTweaksBuffer.UNLOCKED || rightKneeling) {
			rightFootPosition = blendUnlockedFoot(rightFootPosition, bufPrev.rightFootPosition, bufPrev.rightFootPositionCorrected)
		}
	}

	/**
	 * SlimeVR Mod: locks each foot in place while its tracker is still, then
	 * lets it glide back smoothly when it moves. The knee follows the foot
	 * most of the way so the leg doesn't stretch. Never while lying down.
	 */
	private fun lockFeetFromTrackers() {
		val rate = bufferHead.getTimeDelta() // frames per second
		if (rate <= 0f) return
		val dt = 1f / rate
		// Sitting or crouching low the feet are on the floor too (the trackers
		// tell when they move), only lying down they are never held
		val holdFeet = isPelvisUpright()

		val leftOld = leftFootPosition
		val rightOld = rightFootPosition
		val leftKneeling = isKneeling(leftKneePosition, leftFootPosition)
		leftFootPosition = imuLockFoot(
			leftImuLock,
			leftFootPosition,
			leftFootRotation,
			leftFootAcceleration,
			dt,
			(leftKneeling && !lapDance) || !holdFeet,
			isSeated(skeleton.leftUpperLegBone, skeleton.leftLowerLegBone),
			leftFootPosition - hipPosition,
			rightOld.y,
		)
		leftKneePosition += kneeShift(leftFootPosition - leftOld, leftKneeling)

		val rightKneeling = isKneeling(rightKneePosition, rightFootPosition)
		rightFootPosition = imuLockFoot(
			rightImuLock,
			rightFootPosition,
			rightFootRotation,
			rightFootAcceleration,
			dt,
			(rightKneeling && !lapDance) || !holdFeet,
			isSeated(skeleton.rightUpperLegBone, skeleton.rightLowerLegBone),
			rightFootPosition - hipPosition,
			leftOld.y,
		)
		rightKneePosition += kneeShift(rightFootPosition - rightOld, rightKneeling)

		// Both feet brought up or down together: it's the whole body that was too
		// low or too high, so the hips follow instead of the legs bending
		val left = leftFootPosition.y - leftOld.y
		val right = rightFootPosition.y - rightOld.y
		if (left * right > 0f) {
			val shift = sign(left) * min(min(abs(left), abs(right)), PLANTED_MAX_HIP_SHIFT)
			hipPosition += Vector3(0f, shift, 0f)
		}

		if (feetPlanted) keepFeetApart(1f - exp(-dt / PLANTED_GLIDE_TIME))
	}

	/**
	 * SlimeVR Mod: planted feet side by side don't stick together or go through
	 * each other. Legs crossed on purpose (one foot well past the other) stay.
	 */
	private fun keepFeetApart(share: Float) {
		val toLeft = isolateYaw(skeleton.hipBone.getGlobalRotation() * skeleton.hipBone.rotationOffset.inv()).sandwich(-Vector3.POS_X)
		val gap = leftImuLock.lockPosition - rightImuLock.lockPosition
		val sideways = gap dot toLeft
		val ahead = gap - toLeft * sideways
		if (sideways >= PLANTED_FEET_MIN_GAP || sideways < -PLANTED_FEET_MIN_GAP / 2f) return
		if (ahead.x * ahead.x + ahead.z * ahead.z > PLANTED_FEET_MIN_GAP * PLANTED_FEET_MIN_GAP) return
		val push = toLeft * ((PLANTED_FEET_MIN_GAP - sideways) / 2f * share)
		leftImuLock.lockPosition += push
		rightImuLock.lockPosition -= push
	}

	/**
	 * SlimeVR Mod: how much the knee moves with the locked foot. Sideways the
	 * knee already follows the foot (solveLowerBody), so only the height,
	 * except kneeling in lap dance: the shin lies on the floor, the knee
	 * stays put with the foot.
	 */
	private fun kneeShift(footShift: Vector3, kneeling: Boolean): Vector3 = if (lapDance && kneeling) {
		footShift
	} else {
		Vector3(0f, footShift.y, 0f)
	}

	/**
	 * SlimeVR Mod: not lying down. Lying in bed the hips are high enough to
	 * look "standing" to the height check, so the pelvis angle is checked
	 * too: tilted more than ~60 deg is lying, unless the belly faces the
	 * floor, which is bending forward (standing or sitting) with the feet
	 * still on the floor.
	 */
	private fun isPelvisUpright(): Boolean {
		val hip = skeleton.hipBone
		val rot = hip.getLocalRotation() * hip.rotationOffset.inv()
		if (-rot.sandwich(Vector3.NEG_Y).y > PELVIS_UPRIGHT_FOR_LOCK) return true
		return rot.sandwich(Vector3(0f, 0f, -1f)).y < -PELVIS_UPRIGHT_FOR_LOCK
	}

	/**
	 * SlimeVR Mod: sitting on a seat with this foot on the floor: thigh close
	 * to flat and shin close to upright (a deep squat has the shin leaning
	 * forward, and there the hips move over the planted feet)
	 */
	private fun isSeated(thigh: Bone, shin: Bone): Boolean {
		val thighDir = thigh.getTailPosition() - thigh.getPosition()
		val shinDir = shin.getTailPosition() - shin.getPosition()
		if (thighDir.len() < NEARLY_ZERO || shinDir.len() < NEARLY_ZERO) return false
		return thighDir.y / thighDir.len() > SEATED_THIGH_DOWN_MAX &&
			shinDir.y / shinDir.len() < -SEATED_SHIN_UPRIGHT
	}

	/**
	 * [leg] is the foot from the hips, before any correction, and [otherHeight]
	 * the computed height of the other foot
	 */
	private fun imuLockFoot(
		state: ImuFootLock,
		position: Vector3,
		rotation: Quaternion,
		acceleration: Vector3,
		dt: Float,
		kneeling: Boolean,
		seated: Boolean,
		leg: Vector3,
		otherHeight: Float,
	): Vector3 {
		// Some firmwares send the acceleration with gravity, some without
		val accel = acceleration.len().let { if (it > 5f) abs(it - 9.81f) else it }
		// With gravity in it the sideways part can't be trusted, no slide then
		val sideways = if (acceleration.len() > 5f) Vector3.NULL else Vector3(acceleration.x, 0f, acceleration.z)
		state.slideVelocity = (state.slideVelocity + sideways * dt) * exp(-dt / IMU_SLIDE_MEMORY)
		val sliding = state.slideVelocity.len() > IMU_UNLOCK_SLIDE_SPEED
		val shown = position - state.previousPosition
		state.previousPosition = position
		val footSpeed = sqrt(shown.x * shown.x + shown.z * shown.z) / dt
		val turnSpeed = state.previousRotation?.let { rotation.angleToR(it) / dt } ?: 0f
		state.previousRotation = rotation

		val legSpeed = (leg - state.previousLeg).len() / dt
		state.previousLeg = leg
		val legStill = !seated || legSpeed < SEATED_LEG_STILL_SPEED
		val slide = leg - state.lockLeg
		val slid = seated && slide.x * slide.x + slide.z * slide.z > SEATED_UNLOCK_SLIDE * SEATED_UNLOCK_SLIDE

		val still = !kneeling && accel < IMU_LOCK_ACCEL && turnSpeed < IMU_LOCK_GYRO && legStill
		state.stillTime = if (still) state.stillTime + dt else 0f
		state.pushTime = if (accel > IMU_UNLOCK_ACCEL) state.pushTime + dt else 0f
		val moving = kneeling ||
			sliding ||
			state.pushTime >= IMU_UNLOCK_PUSH_TIME ||
			(state.locked && (slid || lifted(state.lockRotation, rotation)))
		val drift = state.lockPosition - position
		// Seated, a foot can really be lifted while staying flat
		val maxHeight = if (state.onFloor && !seated) PLANTED_MAX_HEIGHT else IMU_LOCK_MAX_HEIGHT
		val drifted = drift.x * drift.x + drift.z * drift.z > IMU_LOCK_MAX_DRIFT * IMU_LOCK_MAX_DRIFT ||
			abs(drift.y) > maxHeight ||
			position.y - otherHeight > IMU_LOCK_MAX_HEIGHT
		val nearTracker = state.offset.x * state.offset.x + state.offset.z * state.offset.z <
			IMU_RELOCK_MAX_OFFSET * IMU_RELOCK_MAX_OFFSET &&
			abs(state.offset.y) < IMU_LOCK_MAX_HEIGHT

		if (state.locked && (moving || drifted)) {
			state.locked = false
			state.stillTime = 0f
		} else if (!state.locked &&
			state.stillTime >= IMU_LOCK_DELAY &&
			nearTracker &&
			!sliding &&
			footSpeed < IMU_RELOCK_MAX_FOOT_SPEED
		) {
			// Lock where the foot is shown now, so there is no jump
			state.locked = true
			state.lockPosition = position + state.offset
			state.lockRotation = rotation
			state.lockLeg = leg
		}

		val toeTilt = computeUnitVector(rotation).y
		state.onFloor = abs(toeTilt) < PLANTED_MAX_TOE_TILT &&
			position.y - otherHeight < PLANTED_MAX_ABOVE_OTHER &&
			abs(position.y - floorLevel) < if (state.locked) maxHeight else IMU_LOCK_MAX_HEIGHT
		if (state.locked) {
			val height = if (state.onFloor) floorLevel + footLength * max(toeTilt, 0f) else position.y
			val glide = (height - state.lockPosition.y) * (1f - exp(-dt / PLANTED_GLIDE_TIME))
			state.lockPosition += Vector3(0f, glide, 0f)
		}

		val corrected = if (state.locked) {
			state.lockPosition
		} else {
			position + state.offset * exp(-dt / UNLOCK_BLEND_TIME)
		}
		state.offset = corrected - position
		return corrected
	}

	/**
	 * SlimeVR Mod: the foot tilted away from how it was planted. Getting flatter
	 * isn't lifting: the heels coming down when getting up from a squat.
	 */
	private fun lifted(planted: Quaternion, now: Quaternion): Boolean = tiltBetween(planted, now) > IMU_UNLOCK_TILT &&
		now.sandwich(Vector3.POS_Y).y < planted.sandwich(Vector3.POS_Y).y

	/**
	 * SlimeVR Mod: angle between two rotations, without the turn around the
	 * vertical (a foot turning in place on the floor isn't lifted)
	 */
	private fun tiltBetween(from: Quaternion, to: Quaternion): Float {
		val delta = to * from.inv()
		val turn = delta.project(Vector3.POS_Y)
		if (turn.lenSq() < 1e-6f) return delta.angleR()
		return (delta * turn.unit().inv()).angleR()
	}

	/**
	 * SlimeVR Mod: keeps the offset the lock left between the corrected and
	 * the real foot, and fades it out smoothly (no jump when the foot unlocks)
	 */
	private fun blendUnlockedFoot(footPosition: Vector3, previousFootPosition: Vector3, previousFootPositionCorrected: Vector3): Vector3 {
		val rate = bufferHead.getTimeDelta() // frames per second
		val dt = if (rate > 0f) 1f / rate else 0f
		val keep = exp(-dt / UNLOCK_BLEND_TIME)
		val offsetX = (previousFootPositionCorrected.x - previousFootPosition.x) * keep
		val offsetZ = (previousFootPositionCorrected.z - previousFootPosition.z) * keep
		return Vector3(footPosition.x + offsetX, footPosition.y, footPosition.z + offsetZ)
	}

	private fun correctUnlockedFootTracker(footPosition: Vector3, previousFootPosition: Vector3, previousFootPositionCorrected: Vector3, footVelocity: Vector3, framesUnlocked: Int): Vector3 {
		var newFootPosition = footPosition
		var footDif = footPosition - previousFootPositionCorrected
		footDif = Vector3(footDif.x, 0f, footDif.z)

		if (footDif.len() > NEARLY_ZERO) {
			val leftY = footPosition.y
			var temp = previousFootPositionCorrected
			val (x, _, z) = footVelocity

			// first add the difference from the last frame to this frame
			temp -= (previousFootPosition - footPosition)
			newFootPosition = Vector3(temp.x, leftY, temp.z)

			// if velocity and dif are pointing in the same direction,
			// add a small amount of velocity to the dif
			// else subtract a small amount of velocity from the dif
			// calculate the correction weight.
			// it is also right here where the constant correction is
			// applied
			val weight: Float = calculateCorrectionWeight(
				newFootPosition,
				previousFootPositionCorrected,
			)
			val constantCorrection = getConstantCorrectionQuantity(framesUnlocked)
			var newX = newFootPosition.x
			var newZ = newFootPosition.z

			if (x * footDif.x > 0) {
				newX += (
					x *
						weight +
						(
							constantCorrection
								*
								(if (x > 0) 1 else -1) /
								bufferHead.getTimeDelta()
							)
					)
			} else if (x * footDif.x < 0) {
				newX -= (
					x *
						weight +
						(
							constantCorrection
								*
								(if (x > 0) 1 else -1) /
								bufferHead.getTimeDelta()
							)
					)
			}
			if (z * footDif.z > 0) {
				newZ += (
					z *
						weight +
						(
							constantCorrection
								*
								(if (z > 0) 1 else -1) /
								bufferHead.getTimeDelta()
							)
					)
			} else if (z * footDif.z < 0) {
				newZ -= (
					z *
						weight +
						(
							constantCorrection
								*
								(if (z > 0) 1 else -1) /
								bufferHead.getTimeDelta()
							)
					)
			}

			// if the foot overshot the target, move it back to the target
			if (checkOverShoot(
					footPosition.x,
					previousFootPositionCorrected.x,
					newX,
				)
			) {
				newX = footPosition.x
			}
			if (checkOverShoot(
					footPosition.z,
					previousFootPositionCorrected.z,
					newZ,
				)
			) {
				newZ = footPosition.z
			}
			newFootPosition = Vector3(newX, newFootPosition.y, newZ)
		}

		return newFootPosition
	}

	// get the amount of the constant correction to apply.
	private fun getConstantCorrectionQuantity(framesUnlocked: Int): Float = if (framesUnlocked >= CONTINUOUS_CORRECTION_WARMUP) {
		CONTINUOUS_CORRECTION_DIST
	} else {
		(
			CONTINUOUS_CORRECTION_DIST
				* (leftFramesUnlocked.toFloat() / CONTINUOUS_CORRECTION_WARMUP)
			)
	}

	// correct the rotations of the feet
	// this is done by planting the foot better and by snapping the toes to the
	// ground
	private fun correctFootRotations() {
		if (bufferHead.parent == null) return

		// boolean for if there is a foot tracker
		val leftFootTracker = skeleton.leftFootTracker != null
		val rightFootTracker = skeleton.rightFootTracker != null

		// get the foot positions
		var leftFootRotation = bufferHead.leftFootRotation
		var rightFootRotation = bufferHead.rightFootRotation

		// between maximum correction angle and maximum correction angle delta
		// the values are interpolated
		val kneeAngleL = getXZAmount(leftFootPosition, leftKneePosition)
		val kneeAngleR = getXZAmount(rightFootPosition, rightKneePosition)
		val masterWeightL = getMasterWeight(kneeAngleL)
		val masterWeightR = getMasterWeight(kneeAngleR)

		// corrects rotations when planted firmly on the ground
		if (footPlantEnabled) {
			// the further from the ground the foot is, the less weight it
			// should have
			var weightL = getFootPlantWeight(leftFootPosition)
			var weightR = getFootPlantWeight(rightFootPosition)

			// if foot trackers exist add to the weights
			val leftFootYaw = isolateYaw(leftFootRotation)
			if (leftFootTracker) {
				weightL *= getRotationalDistanceToPlant(
					leftFootRotation,
					leftFootYaw,
				)
			}
			val rightFootYaw = isolateYaw(rightFootRotation)
			if (rightFootTracker) {
				weightR *= getRotationalDistanceToPlant(
					rightFootRotation,
					rightFootYaw,
				)
			}

			// perform the correction
			leftFootRotation = leftFootRotation
				.interpR(
					leftFootYaw,
					weightL * masterWeightL,
				)
			rightFootRotation = rightFootRotation
				.interpR(
					rightFootYaw,
					weightR * masterWeightR,
				)
		}

		// corrects rotations when the foot is in the air by rotating the foot
		// down so that the toes are touching
		if (toeSnapEnabled && !(leftFootTracker && rightFootTracker)) {
			// this correction step has its own weight vars
			var weightL: Float
			var weightR: Float

			// first compute the angle of the foot
			val angleL = getToeSnapAngle(leftFootPosition)
			val angleR = getToeSnapAngle(rightFootPosition)

			// then compute the weight of the correction
			weightL = getToeSnapWeight(leftFootPosition)
			weightR = getToeSnapWeight(rightFootPosition)

			// depending on the state variables, the correction weights should
			// be clamped
			if (!leftToeTouched) {
				weightL = min(weightL, leftToeAngle)
			}
			if (!rightToeTouched) {
				weightR = min(weightR, rightToeAngle)
			}

			// then slerp the rotation to the new rotation based on the weight
			if (!leftFootTracker) {
				leftFootRotation = leftFootRotation
					.interpR(
						replacePitch(leftFootRotation, -angleL),
						weightL * masterWeightL,
					)
			}
			if (!rightFootTracker) {
				rightFootRotation = rightFootRotation
					.interpR(
						replacePitch(rightFootRotation, -angleR),
						weightR * masterWeightR,
					)
			}

			// update state variables regarding toe snap
			if (leftFootPosition.y - floorLevel > footLength * MAXIMUM_TOE_DOWN_ANGLE) {
				leftToeTouched = false
				leftToeAngle = weightL
			} else if (leftFootPosition.y - floorLevel <= 0.0f) {
				leftToeTouched = true
				leftToeAngle = 1.0f
			}
			if (rightFootPosition.y - floorLevel > footLength * MAXIMUM_TOE_DOWN_ANGLE) {
				rightToeTouched = false
				rightToeAngle = weightR
			} else if (rightFootPosition.y - floorLevel <= 0.0f) {
				rightToeTouched = true
				rightToeAngle = 1.0f
			}
		}

		// update the foot rotations in the buffer
		bufferHead.setCorrectedRotations(leftFootRotation, rightFootRotation)

		// update the skeleton
		skeleton.computedLeftFootTracker?.setRotation(leftFootRotation)
		skeleton.computedRightFootTracker?.setRotation(rightFootRotation)
	}

	// returns the length of the xz components of the normalized difference
	// between two vectors
	private fun getXZAmount(vec1: Vector3, vec2: Vector3): Float {
		val (x, _, z) = (vec1 - vec2).unit()
		return Vector3(x, 0f, z).len()
	}

	// returns a float between 0 and 1 that represents the master weight for
	// foot rotation correciton
	private fun getMasterWeight(kneeAngle: Float): Float {
		val masterWeight = if (kneeAngle > MAXIMUM_CORRECTION_ANGLE &&
			kneeAngle < MAXIMUM_CORRECTION_ANGLE_DELTA
		) {
			(
				1.0f -
					(
						(kneeAngle - MAXIMUM_CORRECTION_ANGLE) /
							(MAXIMUM_CORRECTION_ANGLE_DELTA - MAXIMUM_CORRECTION_ANGLE)
						)
				)
		} else {
			0.0f
		}
		return if (kneeAngle < MAXIMUM_CORRECTION_ANGLE) 1.0f else masterWeight
	}

	// return the weight of the correction for toe snap
	private fun getToeSnapWeight(footPos: Vector3): Float {
		// then compute the weight of the correction
		val weight =
			if (footPos.y - floorLevel > footLength * TOE_SNAP_COOLDOWN) {
				0.0f
			} else {
				(
					1.0f -
						(
							(footPos.y - floorLevel - footLength) /
								(footLength * (TOE_SNAP_COOLDOWN - 1.0f))
							)
					)
			}
		return FastMath.clamp(weight, 0.0f, 1.0f)
	}

	// returns the angle of the foot for toe snap
	private fun getToeSnapAngle(footPos: Vector3): Float {
		val angle = FastMath.clamp(footPos.y - floorLevel, 0.0f, footLength)
		return if (angle > footLength * MAXIMUM_TOE_DOWN_ANGLE) {
			asin(
				MAXIMUM_TOE_DOWN_ANGLE,
			)
		} else {
			asin(
				angle / footLength,
			)
		}
	}

	// returns the weight for floor plant
	private fun getFootPlantWeight(footPos: Vector3): Float {
		val weight =
			if (footPos.y - floorLevel > ROTATION_CORRECTION_VERTICAL) 0.0f else 1.0f - (footPos.y - floorLevel) / ROTATION_CORRECTION_VERTICAL
		return FastMath.clamp(weight, 0.0f, 1.0f)
	}

	// returns the amount to slerp for foot plant when foot trackers are active
	private fun getRotationalDistanceToPlant(footRot: Quaternion, footRotYaw: Quaternion): Float {
		var angle = footRot.angleToR(footRotYaw)
		angle = (angle / (2 * Math.PI)).toFloat()
		angle = FastMath.clamp(
			angle,
			MIN_DISTANCE_FOR_PLANT,
			MAX_DISTANCE_FOR_PLANT,
		)
		return (
			1 -
				(
					(angle - MIN_DISTANCE_FOR_PLANT) /
						(MAX_DISTANCE_FOR_PLANT - MIN_DISTANCE_FOR_PLANT)
					)
			)
	}

	// returns true if it is likely the user is standing
	private fun isStanding(): Boolean {
		// if the hip is below the vertical cutoff, user is not standing
		val cutoff = (
			floorLevel +
				hipToFloorDist -
				(hipToFloorDist * STANDING_CUTOFF_VERTICAL)
			)
		if (hipPosition.y < cutoff) {
			currentDisengagementOffset = (
				(
					1 -
						(
							(floorLevel - hipPosition.y) /
								(floorLevel - cutoff)
							)
					) *
					(if (lapDance) LAP_DANCE_DISENGAGEMENT_OFFSET else MAX_DISENGAGEMENT_OFFSET)
				)
			return false
		}
		currentDisengagementOffset = 0f
		return true
	}

	// move the knees in to a position that is closer to the truth
	private fun solveLowerBody() {
		// calculate the left and right hip nodes in standing space
		val leftHip = hipPosition
		val rightHip = hipPosition

		// before moving the knees back closer to the hip nodes, offset them
		// the same amount the foot trackers where offset
		val leftXDif = leftFootPosition.x - bufferHead.leftFootPosition.x
		val rightXDif = rightFootPosition.x - bufferHead.rightFootPosition.x
		val leftZDif = leftFootPosition.z - bufferHead.leftFootPosition.z
		val rightZDif = rightFootPosition.z - bufferHead.rightFootPosition.z
		// SlimeVR Mod: a kneeling knee is on the floor, don't drag it with the foot
		val leftKneeWeight = if (skeleton.modCorrections && isKneeling(leftKneePosition, leftFootPosition)) 0f else KNEE_LATERAL_WEIGHT
		val rightKneeWeight = if (skeleton.modCorrections && isKneeling(rightKneePosition, rightFootPosition)) 0f else KNEE_LATERAL_WEIGHT
		val leftX = leftKneePosition.x + leftXDif * leftKneeWeight
		val leftZ = leftKneePosition.z + leftZDif * leftKneeWeight
		val rightX = rightKneePosition.x + rightXDif * rightKneeWeight
		val rightZ = rightKneePosition.z + rightZDif * rightKneeWeight
		leftKneePosition = Vector3(leftX, leftKneePosition.y, leftZ)
		rightKneePosition = Vector3(rightX, rightKneePosition.y, rightZ)

		// calculate the bone distances
		val leftKneeHip = (bufferHead.leftKneePosition - leftHip).len()
		val rightKneeHip = (bufferHead.rightKneePosition - rightHip).len()
		val leftKneeHipNew = (leftKneePosition - leftHip).len()
		val rightKneeHipNew = (rightKneePosition - rightHip).len()
		val leftKneeOffset = leftKneeHipNew - leftKneeHip
		val rightKneeOffset = rightKneeHipNew - rightKneeHip

		// get the vector from the hip to the knee
		val leftKneeVector = (leftKneePosition - leftHip).unit() *
			(leftKneeOffset * KNEE_CORRECTION_WEIGHT)
		val rightKneeVector = (rightKneePosition - rightHip).unit() *
			(rightKneeOffset * KNEE_CORRECTION_WEIGHT)

		// correct the knees
		leftKneePosition -= leftKneeVector
		rightKneePosition -= rightKneeVector
	}

	private fun getFootOffset(footRotation: Quaternion): Float {
		val offset: Float = computeUnitVector(footRotation).y
		return FastMath.clamp(offset, 0f, DYNAMIC_DISPLACEMENT_CUTOFF)
	}

	// calculate the weight of foot correction
	private fun calculateCorrectionWeight(
		foot: Vector3,
		footCorrected: Vector3,
	): Float {
		var footDif = foot - footCorrected
		footDif = Vector3(footDif.x, 0f, footDif.z)
		if (footDif.len() < MIN_ACCEPTABLE_ERROR) {
			return CORRECTION_WEIGHT_MIN
		} else if (footDif.len() > MAX_ACCEPTABLE_ERROR) {
			return CORRECTION_WEIGHT_MAX
		}
		return (
			CORRECTION_WEIGHT_MIN +
				(footDif.len() - MIN_ACCEPTABLE_ERROR) /
				(MAX_ACCEPTABLE_ERROR - MIN_ACCEPTABLE_ERROR) *
				(CORRECTION_WEIGHT_MAX - CORRECTION_WEIGHT_MIN)
			)
	}

	// calculate the center of mass of the user for the current frame
	// returns a vector representing the center of mass position
	private fun computeCenterOfMass(): Vector3 {
		// check if arm data is available
		val armsAvailable = (
			skeleton.hasLeftArmTracker &&
				skeleton.hasRightArmTracker
			)
		var centerOfMass = Vector3(0f, 0f, 0f)

		// compute the center of mass of smaller body parts and then sum them up
		// with their respective weights
		val head = skeleton.headBone.getPosition()
		val thorax: Vector3 =
			getCenterOfJoint(skeleton.chestBone)
		val abdomen = skeleton.waistBone.getPosition()
		val pelvis = skeleton.hipBone.getPosition()
		val leftCalf: Vector3 =
			getCenterOfJoint(skeleton.leftLowerLegBone)
		val rightCalf: Vector3 =
			getCenterOfJoint(skeleton.rightLowerLegBone)
		val leftThigh: Vector3 =
			getCenterOfJoint(skeleton.leftUpperLegBone)
		val rightThigh: Vector3 =
			getCenterOfJoint(skeleton.rightUpperLegBone)
		centerOfMass += head * HEAD_MASS
		centerOfMass += thorax * THORAX_MASS
		centerOfMass += abdomen * ABDOMEN_MASS
		centerOfMass += pelvis * PELVIS_MASS
		centerOfMass += leftCalf * LEG_AND_FOOT_MASS
		centerOfMass += rightCalf * LEG_AND_FOOT_MASS
		centerOfMass += leftThigh * THIGH_MASS
		centerOfMass += rightThigh * THIGH_MASS

		if (armsAvailable) {
			val leftUpperArm: Vector3 = getCenterOfJoint(
				skeleton.leftUpperArmBone,
			)
			val rightUpperArm: Vector3 = getCenterOfJoint(
				skeleton.rightUpperArmBone,
			)
			val leftForearm: Vector3 = getCenterOfJoint(
				skeleton.leftLowerArmBone,
			)
			val rightForearm: Vector3 = getCenterOfJoint(
				skeleton.rightLowerArmBone,
			)
			centerOfMass += leftUpperArm * UPPER_ARM_MASS
			centerOfMass += rightUpperArm * UPPER_ARM_MASS
			centerOfMass += leftForearm * FOREARM_AND_HAND_MASS
			centerOfMass += rightForearm * FOREARM_AND_HAND_MASS
		} else {
			// if the arms are not available put them slightly in front
			// of the upper chest.
			val chestUnitVector: Vector3 = computeUnitVector(
				skeleton.upperChestBone.getGlobalRotation(),
			)
			val armLocation =
				abdomen + (chestUnitVector * DEFAULT_ARM_DISTANCE)
			centerOfMass += armLocation * (UPPER_ARM_MASS * 2.0f)
			centerOfMass += armLocation * (FOREARM_AND_HAND_MASS * 2.0f)
		}

		// finally translate in to tracker space
		centerOfMass = hipPosition +
			(centerOfMass - skeleton.hipTrackerBone.getPosition())
		return centerOfMass
	}

	// get the center of two joints
	private fun getCenterOfJoint(bone: Bone): Vector3 = (
		bone.getPosition() +
			bone.getTailPosition()
		) *
		0.5f

	// update counters for the lock state of the feet
	private fun updateLockStateCounters() {
		if (bufferHead.leftLegState == LegTweaksBuffer.LOCKED) {
			leftFramesUnlocked = 0
			leftFramesLocked++
		} else {
			leftFramesLocked = 0
			leftFramesUnlocked++
		}
		if (bufferHead.rightLegState == LegTweaksBuffer.LOCKED) {
			rightFramesUnlocked = 0
			rightFramesLocked++
		} else {
			rightFramesLocked = 0
			rightFramesUnlocked++
		}
	}

	// isolate the euler yaw component of a given quaternion
	private fun isolateYaw(quaternion: Quaternion): Quaternion = Quaternion.rotationAroundYAxis(
		quaternion.toEulerAngles(EulerOrder.YZX).y,
	)

	// return a quaternion that has been rotated by the new pitch amount
	private fun replacePitch(quaternion: Quaternion, newPitch: Float): Quaternion {
		val (_, _, y, z) = quaternion.toEulerAngles(EulerOrder.YZX)
		val newAngs = EulerAngles(
			EulerOrder.YZX,
			newPitch,
			y,
			z,
		)
		return newAngs.toQuaternion()
	}

	// check if correction overshot the true value
	// returns true if overshot
	private fun checkOverShoot(
		trueVal: Float,
		valBefore: Float,
		valAfter: Float,
	): Boolean = (trueVal - valBefore) * (trueVal - valAfter) < 0

	// get the unit vector of the given rotation
	private fun computeUnitVector(quaternion: Quaternion): Vector3 = quaternion.toMatrix().z.unit()
}
