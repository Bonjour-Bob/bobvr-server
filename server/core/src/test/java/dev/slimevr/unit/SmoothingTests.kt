package dev.slimevr.unit

import dev.slimevr.filtering.QuaternionMovingAverage
import dev.slimevr.filtering.TrackerFilters
import io.github.axisangles.ktmath.Quaternion
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

/** The smoothing of the mod: how late it is while turning, and how it stops */
class SmoothingTests {

	@AfterEach
	fun modFilteringBackOn() {
		QuaternionMovingAverage.modFiltering = true
	}

	/** Delay (ms) after turning for 0.5 s, and what is left (rad) 0.4 s after a sudden stop */
	private fun turnThenStop(amount: Float): Pair<Float, Float> {
		val filter = QuaternionMovingAverage(TrackerFilters.SMOOTHING, amount)
		val speed = 3f // rad/s
		val at = { time: Float -> Quaternion.rotationAroundYAxis(speed * time.coerceAtMost(0.5f)) }
		val start = System.nanoTime()
		var packets = 0
		var delay = 0f
		while (true) {
			val time = (System.nanoTime() - start) / 1e9f
			if (time >= packets * 0.01f) {
				filter.addQuaternion(at(time))
				packets++
			}
			filter.fpsTimer.update()
			filter.update()
			if (time < 0.5f) delay = filter.filteredQuaternion.angleToR(at(time)) / speed * 1000f
			if (time > 0.9f) return delay to filter.filteredQuaternion.angleToR(at(time))
			Thread.sleep(1)
		}
	}

	/** Best of 3: a hiccup of the computer running the tests looks like a Wi-Fi one */
	private fun delay(amount: Float) = (1..3).minOf { turnThenStop(amount).first }

	@Test
	fun theSmoothingMakesUpForItsDelay() {
		val dance = delay(0.1f)
		val normal = delay(0.5f)
		QuaternionMovingAverage.modFiltering = false
		val official = delay(0.5f)
		val delays = "dance $dance ms, normal $normal ms, official $official ms"
		println("Smoothing: $delays")
		assert(dance < 10f) { delays }
		assert(normal > dance && normal < 25f) { delays }
		assert(official > normal + 5f) { delays }
	}

	@Test
	fun itSettlesAfterASuddenStop() {
		for (amount in listOf(0.1f, 0.5f)) {
			val left = turnThenStop(amount).second
			assert(left < 0.01f) { "Still $left rad away 0.4 s after the stop (amount $amount)" }
		}
	}
}
