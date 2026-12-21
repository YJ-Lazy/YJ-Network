// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

internal enum class EnhanceIdentity {
    Current,
    Legacy,
    Other;

    companion object {
        private val versionPattern = Regex("""version=(yjn|syj)-(\d+)\.(\d+)\.\d+""")

        fun parse(response: String): EnhanceIdentity {
            if (!response.startsWith("AE_INFO 1\n")) return Other
            val version = response.lineSequence().singleOrNull { it.startsWith("version=") } ?: return Other
            val (brand, major, minor) = versionPattern.matchEntire(version)?.destructured ?: return Other
            if (brand == "syj") return Legacy
            // yjn-1.6.0 moved to a_yj_network. Earlier DNS sessions remain usable.
            val majorNumber = major.toIntOrNull() ?: return Other
            val minorNumber = minor.toIntOrNull() ?: return Other
            return if (majorNumber > 1 || (majorNumber == 1 && minorNumber >= 6)) Current else Legacy
        }
    }
}
