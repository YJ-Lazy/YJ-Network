// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

private val interfaceSeparators = Regex("[,\\s]+")

// Match the exact-name subset shared by sing-box and asteriskd. xtables
// treats a trailing '+' as a prefix, so never accept it for hotspot capture.
internal fun parseRootHotspotInterfaces(input: String): List<String>? {
    val names = input.split(interfaceSeparators).filter { it.isNotEmpty() }.distinct()
    return names.takeIf {
        names.size <= 64 && names.all { name ->
            name != "lo" && name != "." && name != ".." && !name.endsWith('+') &&
                name.encodeToByteArray().size in 1..15 &&
                name.none { it <= ' ' || it == '\u007f' || it in "/*\"'\\" }
        }
    }
}
