// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

internal enum class EnhanceIdentity {
    Current,
    Legacy,
    Other;

    companion object {
        private val versionPattern = Regex("""version=(yjn|syj)-\d+\.\d+\.\d+""")

        fun parse(response: String): EnhanceIdentity {
            if (!response.startsWith("AE_INFO 1\n")) return Other
            val version = response.lineSequence().singleOrNull { it.startsWith("version=") } ?: return Other
            return when (versionPattern.matchEntire(version)?.groupValues?.get(1)) {
                "yjn" -> Current
                "syj" -> Legacy
                else -> Other
            }
        }
    }
}
