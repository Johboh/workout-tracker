package dev.johboh.workouttracker.domain.rower

/** A monitor a scan has seen. [rssi]: its signal in dBm, evened out over its messages; nearer to 0 is stronger. */
data class FoundMonitor(val address: String, val name: String, val rssi: Int) {
    enum class Signal { Strong, Good, Weak }

    val signal: Signal get() = if (rssi >= -65) Signal.Strong else if (rssi >= -80) Signal.Good else Signal.Weak
}

/** What a scan has found so far, and which monitor to take of it. */
object FoundMonitors {
    /** The name of a monitor that did not say its own. */
    const val NAMELESS = "PM5"

    /**
     * [found] with one more message heard. A monitor is known by its address, and by its name too
     * (the serial number is in it), so one heard twice is never two to choose from. The order
     * stays, so a list on screen does not jump.
     */
    fun heard(found: List<FoundMonitor>, address: String, name: String?, rssi: Int): List<FoundMonitor> {
        val i = found.indexOfFirst { it.address == address || (name != null && name != NAMELESS && it.name == name) }
        if (i < 0) return found + FoundMonitor(address, name ?: NAMELESS, rssi)
        val old = found[i]
        return found.toMutableList().also { it[i] = FoundMonitor(address, name ?: old.name, (old.rssi * 3 + rssi) / 4) }
    }

    /**
     * The one to connect to without asking: the only one, or the one the connection was lost to
     * ([wanted], its name or address) even among others. null: ask. The wanted one missing is also
     * a reason to ask, as the one that is there is somebody else's.
     */
    fun pick(found: List<FoundMonitor>, wanted: FoundMonitor?): FoundMonitor? =
        if (wanted == null) found.singleOrNull() else found.firstOrNull { it.isSame(wanted) }

    /** For the user to pick from: the one used last ([last]) first, then the strongest signal. */
    fun toPick(found: List<FoundMonitor>, last: FoundMonitor?): List<FoundMonitor> =
        found.sortedWith(compareByDescending<FoundMonitor> { last != null && it.isSame(last) }.thenByDescending { it.rssi })

    fun FoundMonitor.isSame(o: FoundMonitor): Boolean = address == o.address || (name != NAMELESS && name == o.name)
}
