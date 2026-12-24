package dev.slimevr.config

class LegTweaksConfig {
	// SlimeVR Mod: light skating correction by default (1:1 tracking)
	var correctionStrength = 0.2f
	var alwaysUseFloorclip = false

	// SlimeVR Mod: bend added to the left thigh and taken from the right one
	// (rad), learned while sitting, see HumanSkeleton.learnKneeLevel
	var kneeLevel = 0f
}
