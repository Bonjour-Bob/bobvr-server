package dev.slimevr.websocketapi

import com.fasterxml.jackson.databind.ObjectMapper
import dev.slimevr.VRServer
import dev.slimevr.tracking.trackers.Tracker
import dev.slimevr.tracking.trackers.TrackerPosition
import io.eiren.util.logging.LogManager
import io.github.axisangles.ktmath.Quaternion
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Timer
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.scheduleAtFixedRate

/**
 * BOBvr: API for plugins, JSON text messages on ws://127.0.0.1:21120.
 *
 * Every 50 ms BOBvr sends the trackers on the body, with their rotation
 * before any plugin correction ([w, x, y, z], world frame):
 *   {"trackers": {"LEFT_UPPER_LEG": {"rotation": [w, x, y, z]}, ...}}
 *
 * A plugin sends rotations added on top of trackers (world frame,
 * [1, 0, 0, 0] = none). They change everything that uses the tracker
 * (skeleton, SteamVR, VRChat, 3D view):
 *   {"rotations": {"LEFT_UPPER_LEG": [w, x, y, z], ...}}
 *
 * A plugin's corrections are removed when it disconnects.
 */
class PluginAPI(private val server: VRServer) :
	WebSocketServer(InetSocketAddress(InetAddress.getLoopbackAddress(), PORT)) {
	private val mapper = ObjectMapper()
	private val plugins = ConcurrentHashMap<WebSocket, MutableSet<TrackerPosition>>()
	private val timer = Timer("PluginAPI", true)

	init {
		isReuseAddr = true
	}

	override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
		// Web pages can reach localhost too: only programs (no Origin) and
		// BOBvr's own interface (mods) may correct the trackers
		val origin = handshake.getFieldValue("Origin") ?: ""
		if (origin.isNotEmpty() && ALLOWED_ORIGINS.none { origin.startsWith(it) }) {
			conn.close(1008, "Origin not allowed")
			return
		}
		plugins[conn] = ConcurrentHashMap.newKeySet()
		LogManager.info("[PluginAPI] Plugin connected")
	}

	override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
		val positions = plugins.remove(conn) ?: return
		for (position in positions) {
			trackerAt(position)?.pluginCorrection = Quaternion.IDENTITY
		}
		LogManager.info("[PluginAPI] Plugin disconnected")
	}

	override fun onMessage(conn: WebSocket, message: String) {
		val positions = plugins[conn] ?: return
		val rotations = try {
			mapper.readTree(message)?.get("rotations")
		} catch (e: Exception) {
			null
		} ?: return
		val names = rotations.fieldNames()
		while (names.hasNext()) {
			val name = names.next()
			val position = TrackerPosition.values().firstOrNull { it.name == name } ?: continue
			val q = rotations.get(name)
			if (q == null || !q.isArray || q.size() != 4) continue
			val rot = Quaternion(
				q[0].asDouble().toFloat(),
				q[1].asDouble().toFloat(),
				q[2].asDouble().toFloat(),
				q[3].asDouble().toFloat(),
			)
			if (!rot.len().isFinite() || rot.len() < 0.5f) continue
			val tracker = trackerAt(position) ?: continue
			tracker.pluginCorrection = rot.unit()
			positions.add(position)
		}
	}

	override fun onError(conn: WebSocket?, ex: Exception) {
		LogManager.severe("[PluginAPI] Error", ex)
	}

	override fun onStart() {
		LogManager.info("[PluginAPI] Plugin API started on port $PORT")
		timer.scheduleAtFixedRate(0L, 50L) { sendTrackers() }
	}

	private fun sendTrackers() {
		if (plugins.isEmpty()) return
		try {
			val root = mapper.createObjectNode()
			val trackers = root.putObject("trackers")
			for (tracker in server.allTrackers) {
				val position = tracker.trackerPosition ?: continue
				if (tracker.isInternal || trackers.has(position.name)) continue
				val r = tracker.getRotationWithoutPlugins()
				trackers.putObject(position.name).putArray("rotation").add(r.w).add(r.x).add(r.y).add(r.z)
			}
			broadcast(mapper.writeValueAsString(root), plugins.keys)
		} catch (e: Exception) {
			LogManager.severe("[PluginAPI] Can't send the trackers", e)
		}
	}

	/** The tracker on this body part (not the skeleton's computed ones) */
	private fun trackerAt(position: TrackerPosition): Tracker? = server.allTrackers.firstOrNull { it.trackerPosition == position && !it.isInternal }

	companion object {
		const val PORT = 21120
		private val ALLOWED_ORIGINS = listOf("app://", "file://", "null", "http://localhost", "http://127.0.0.1")
	}
}
