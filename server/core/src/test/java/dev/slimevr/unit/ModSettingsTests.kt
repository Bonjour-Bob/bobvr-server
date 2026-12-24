package dev.slimevr.unit

import dev.slimevr.config.StayAlignedConfig
import dev.slimevr.tracking.processor.stayaligned.poses.PlayerPose
import dev.slimevr.tracking.processor.stayaligned.poses.RelaxedPose
import dev.slimevr.tracking.trackers.udp.TrackersUDPServer.Companion.batteryCharge
import org.junit.jupiter.api.Test
import kotlin.math.abs

class ModSettingsTests {

	@Test
	fun batteryFollowsTheCurveOfALipoCell() {
		for ((voltage, charge) in listOf(2.5f to 0f, 3f to 0f, 3.5f to 0.05f, 3.65f to 0.15f, 3.8f to 0.45f, 4.2f to 1f, 4.5f to 1f)) {
			assert(abs(batteryCharge(voltage) - charge) < 0.001f) { "$voltage V: ${batteryCharge(voltage)}" }
		}
		val all = (30..43).map { batteryCharge(it / 10f) }
		assert(all == all.sorted()) { "The charge must only go up with the voltage: $all" }
	}

	/** OG mode uses the recorded poses as they are, like the official server */
	@Test
	fun ogModeKeepsTheRecordedPoses() {
		val config = StayAlignedConfig()
		for ((pose, foot) in listOf(config.standingRelaxedPose to 2f, config.flatRelaxedPose to 3f, config.lyingRelaxedPose to 4f)) {
			pose.enabled = true
			pose.footAngleInDeg = foot
		}
		fun foot(pose: PlayerPose, mod: Boolean) = RelaxedPose.forPose(pose, config, mod)!!.foot.toDeg()
		for ((pose, mod, expected) in listOf(
			Triple(PlayerPose.STANDING, false, 2f),
			Triple(PlayerPose.LYING_ON_BACK, false, 3f),
			Triple(PlayerPose.STANDING, true, 10f),
			Triple(PlayerPose.LYING_ON_BACK, true, 4f),
		)) {
			assert(abs(foot(pose, mod) - expected) < 0.01f) { "$pose, mod $mod: ${foot(pose, mod)}" }
		}
	}
}
