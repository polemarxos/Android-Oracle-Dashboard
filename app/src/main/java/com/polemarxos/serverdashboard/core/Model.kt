package com.polemarxos.serverdashboard.core

import org.json.JSONArray
import org.json.JSONObject

/** One server the user watches. Keys and passwords are not in here, they are encrypted apart (data/Store). */
data class Server(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 22,
    val user: String = "ubuntu",
    val withKey: Boolean = true,
    /** Name of the key file, only to show it. */
    val keyName: String = "",
    /** "algorithm SHA256" of the server's own key, accepted by the user on the first connection. */
    val hostKey: String = "",
    val cpuLimit: Int = 90,
    val ramLimit: Int = 90,
    val diskLimit: Int = 90,
    val alertOffline: Boolean = true,
    val alertFailed: Boolean = true,
    /** Services that must always be running. */
    val watched: Set<String> = emptySet(),
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("host", host).put("port", port).put("user", user)
        .put("withKey", withKey).put("keyName", keyName).put("hostKey", hostKey).put("cpu", cpuLimit).put("ram", ramLimit).put("disk", diskLimit)
        .put("offline", alertOffline).put("failed", alertFailed).put("watched", JSONArray(watched.sorted()))

    companion object {
        fun of(o: JSONObject) = Server(
            o.getString("id"), o.getString("name"), o.getString("host"), o.optInt("port", 22), o.optString("user", "ubuntu"),
            o.optBoolean("withKey", true), o.optString("keyName"), o.optString("hostKey"), o.optInt("cpu", 90), o.optInt("ram", 90), o.optInt("disk", 90),
            o.optBoolean("offline", true), o.optBoolean("failed", true), o.optJSONArray("watched").strings().toSet(),
        )
    }
}

fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else List(length()) { getString(it) }

data class Disk(val mount: String, val device: String, val size: Long, val used: Long, val free: Long) {
    val percent: Double get() = if (used + free <= 0) 0.0 else used * 100.0 / (used + free)
}

/** A watched service in one check. */
data class Watch(val active: String, val sub: String, val restarts: Int) {
    val running get() = active == "active" || active == "reloading"
}

/** Raw values of one check. */
data class Snapshot(
    val cpuTotal: Long = 0, val cpuIdle: Long = 0, val cores: Int = 0,
    val memTotal: Long = 0, val memFree: Long = 0, val swapTotal: Long = 0, val swapFree: Long = 0,
    val uptime: Double = 0.0, val load: List<Double> = emptyList(),
    val disks: List<Disk> = emptyList(), val rx: Long = 0, val tx: Long = 0,
    val hostname: String = "", val kernel: String = "", val os: String = "", val bootId: String = "",
    val failed: List<String> = emptyList(), val watch: Map<String, Watch> = emptyMap(),
) {
    val ram: Double get() = if (memTotal <= 0) 0.0 else (memTotal - memFree) * 100.0 / memTotal
    val swap: Double get() = if (swapTotal <= 0) 0.0 else (swapTotal - swapFree) * 100.0 / swapTotal
    val fullest: Disk? get() = disks.maxByOrNull { it.percent }
}

/** Values that need two checks. */
data class Rates(val cpu: Double, val rx: Double, val tx: Double)

data class Unit_(val name: String, val load: String, val active: String, val sub: String, val text: String) {
    val short get() = name.removeSuffix(".service")
    val failed get() = active == "failed"
    val running get() = active == "active" || active == "reloading"
}
