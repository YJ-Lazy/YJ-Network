// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

/** A module may set a cooldown, never supply an executable or choose another app. */
internal data class KeepAlivePolicy(val cooldownMillis: Long) {
    companion object {
        const val PACKAGE = "com.yjlazy.singbox"

        fun parse(lines: List<String>): KeepAlivePolicy? {
            val values = lines.associate { it.substringBefore('=') to it.substringAfter('=', "") }
            if (lines.size != 3 || values["protocol"] != "1" || values["package"] != PACKAGE) return null
            val seconds = values["rearmSeconds"]?.toLongOrNull() ?: return null
            if (seconds !in 30L..3600L) return null
            return KeepAlivePolicy(seconds * 1000L)
        }

        fun canResume(
            enabled: Boolean,
            service: String,
            previous: String?,
            eligibleAt: Long,
            now: Long,
        ): Boolean = enabled && service == previous && eligibleAt in 0L..now
    }
}
