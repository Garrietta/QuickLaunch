package com.ahmedgeek.quicklaunch.index

import android.content.ComponentName
import com.ahmedgeek.quicklaunch.search.FrecencyEntry
import com.ahmedgeek.quicklaunch.search.TextNormalizer

/** One launchable activity. Immutable except for the frecency reference, which is attached after load. */
class AppEntry(
    @JvmField val userSerial: Long,
    @JvmField val component: ComponentName,
    @JvmField val label: String,
    @JvmField val isWork: Boolean,
    @JvmField val paused: Boolean,
) {
    @JvmField val key: String = "$userSerial|${component.flattenToShortString()}"
    @JvmField val normLabel: String = TextNormalizer.normalize(label)
    @JvmField val words: Array<String> = TextNormalizer.splitWords(label)
    @JvmField val initials: String = TextNormalizer.initials(words)

    /** Direct reference so ranking never does a map lookup. Mutated only via FrecencyStore. */
    @JvmField var frecency: FrecencyEntry? = null

    /** Device-wide usage score 0..1 from [UsageSource], 0 when unknown or not permitted. */
    @Volatile @JvmField var usage: Float = 0f

    /** How much it is used in each hour of the day, 0..255 with 255 the busiest app-hour; null when unknown. */
    @Volatile @JvmField var hours: ByteArray? = null

    /** 0..1: how much this app belongs to this time of day, easing from one hour into the next. */
    fun usageAt(minuteOfDay: Int): Float {
        val h = hours ?: return 0f
        if (minuteOfDay < 0 || h.size != 24) return 0f
        val at = (minuteOfDay + 1440 - 30) % 1440 // the middle of an hour counts fully for that hour
        val i = at / 60
        val mix = (at % 60) / 60f
        return ((h[i].toInt() and 0xFF) * (1 - mix) + (h[(i + 1) % 24].toInt() and 0xFF) * mix) / 255f
    }

    /** Position in the user's pinned order, or -1 when not pinned. Written only by PinStore.attach. */
    @Volatile @JvmField var pinOrder: Int = -1

    /** Identity used to detect index changes: same component, same label, same paused state. */
    fun signature(): String = "$key|$label|$paused"

    override fun toString(): String = "AppEntry($label, $key)"
}
