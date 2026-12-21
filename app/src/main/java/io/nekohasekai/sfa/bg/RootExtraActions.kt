// Based on AsteriskBOX service.d and AsteriskEnhance installer contracts.
// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.content.Context
import com.topjohnwu.superuser.Shell
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.database.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal object RootExtraActions {
    private const val MODULE_ID = "a_yj_network"
    private const val PREVIOUS_ID = "zygisk-next-yj-network-enhance"
    private const val LEGACY_ID = "zygisk-next-singbox-yj-enhance"
    private const val ORIGINAL_ID = "zygisk-next-asterisk-enhance"
    private const val BOOT = "/data/adb/service.d/singbox_yj_start.sh"
    private const val MARKER = "# Managed by SingBox_YJ"
    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun execute(command: String): List<String> {
        val result = Shell.cmd(command).exec()
        check(result.isSuccess) { (result.err + result.out).joinToString("\n").takeLast(2000).ifBlank { "Root command failed" } }
        return result.out
    }

    suspend fun setBoot(context: Context, enabled: Boolean) = withContext(Dispatchers.IO) {
        check(android.os.Process.myUid() / 100000 == 0) { "Root boot currently supports Android owner user only" }
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val guard = "if [ -L $BOOT ]; then exit 1; fi; if [ -e $BOOT ]; then grep -Fxq " + quote(MARKER) + " $BOOT || exit 1; fi"
        if (enabled) {
            val component = context.packageName + "/io.nekohasekai.sfa.bg.RootDaemonService"
            val script = """
                #!/system/bin/sh
                $MARKER
                # Wait for credential-encrypted app data. Never change sys.boot_completed.
                (
                  n=0
                  while [ "${'$'}(getprop sys.boot_completed)" != 1 ] || ! am get-started-user-state 0 2>/dev/null | grep -q RUNNING_UNLOCKED; do
                    n=${'$'}((n+1))
                    [ "${'$'}n" -lt 300 ] || exit 0
                    sleep 2
                  done
                  am start-foreground-service --user 0 -n ${quote(component)} --ez syj_boot true >/dev/null 2>&1
                ) &
            """.trimIndent() + "\n"
            execute("set -eu; mkdir -p /data/adb/service.d; $guard; umask 077; " +
                "tmp=\$(mktemp /data/adb/service.d/.syj-XXXXXX); trap 'rm -f \"\$tmp\"' EXIT; " +
                "printf '%s' " + quote(script) + " > \"\$tmp\"; chmod 700 \"\$tmp\"; mv -f \"\$tmp\" $BOOT")
        } else {
            execute("set -eu; $guard; rm -f $BOOT")
        }
        Settings.rootBootEnabled = enabled
        Settings.dataStore.flush()
    }

    suspend fun keepAlivePolicy(context: Context): KeepAlivePolicy? = withContext(Dispatchers.IO) {
        if (context.packageName != KeepAlivePolicy.PACKAGE || !RootClient.checkRootAvailable()) return@withContext null
        val result = Shell.cmd(
            "id=$MODULE_ID; [ -e /data/adb/modules/\$id ] || id=$PREVIOUS_ID; " +
                "cd /data/adb/modules/\$id && [ ! -e disable ] && [ ! -e remove ] && " +
                "grep -Fxq \"id=\$id\" module.prop && head -c 512 keepalive.prop",
        ).exec()
        if (result.isSuccess) KeepAlivePolicy.parse(result.out) else null
    }

    private suspend fun readEnhancement(context: Context): String? = withContext(Dispatchers.IO) {
        check(RootClient.checkRootAvailable()) { "Root permission unavailable" }
        val daemon = File(context.applicationInfo.nativeLibraryDir, "libasteriskd.so")
        val output = execute("/system/bin/toybox timeout -s TERM -k 2 5 " + quote(daemon.absolutePath) + " enhancement-info").joinToString("\n")
        if (output == "AE_UNAVAILABLE") return@withContext null
        check(output.startsWith("AE_INFO 1\n") && output.length <= 512) { "Unexpected DNS module response" }
        output
    }

    suspend fun inspectEnhancement(context: Context): String {
        val output = readEnhancement(context) ?: return context.getString(R.string.yj_module_unavailable)
        return when (EnhanceIdentity.parse(output)) {
            EnhanceIdentity.Current -> "YJ-Network Enhance\n$output"
            EnhanceIdentity.Legacy -> context.getString(R.string.yj_module_migration) + "\n\n" + output
            EnhanceIdentity.Other -> context.getString(R.string.yj_module_migration)
        }
    }

    suspend fun requireOwnEnhancement(context: Context) {
        val output = checkNotNull(readEnhancement(context)) { context.getString(R.string.yj_module_unavailable) }
        // Existing installations can continue using DNS until the user migrates.
        check(EnhanceIdentity.parse(output) != EnhanceIdentity.Other) { context.getString(R.string.yj_module_migration) }
    }

    suspend fun installEnhancement(context: Context) = withContext(Dispatchers.IO) {
        val running = readEnhancement(context)
        val conflict = context.getString(R.string.yj_module_migration)
        check(running == null || EnhanceIdentity.parse(running) == EnhanceIdentity.Current) { conflict }
        val compatible = Shell.cmd(
            "for base in /data/adb/modules /data/adb/modules_update; do " +
                "[ ! -e \"\$base/$ORIGINAL_ID\" ] && [ ! -e \"\$base/$LEGACY_ID\" ] && " +
                "[ ! -e \"\$base/$PREVIOUS_ID\" ] || { echo conflict; break; }; done",
        ).exec()
        check(compatible.isSuccess && compatible.out.isEmpty()) { conflict }
        val archive = File.createTempFile("yj-network-enhance-", ".zip", context.cacheDir)
        try {
            context.assets.open("enhance/yj-network-enhance.zip").use { input ->
                archive.outputStream().use { input.copyTo(it) }
            }
            val manager = execute("if [ -x /data/adb/apd ]; then echo apatch; " +
                "elif [ -x /data/adb/ksud ]; then echo ksu; elif command -v magisk >/dev/null 2>&1 && magisk -V >/dev/null 2>&1; then echo magisk; else echo unsupported; fi").joinToString("").trim()
            val cli = when (manager) {
                "apatch" -> "/data/adb/apd module install"
                "ksu" -> "/data/adb/ksud module install"
                "magisk" -> "magisk --install-module"
                else -> error("Unsupported root manager")
            }
            // The installer itself checks Zygisk Next and ABI. Never install
            // Zygisk Next, enable another module or reboot automatically.
            execute("set -e; [ -d /data/adb/modules/zygisksu ]; /system/bin/toybox timeout -s TERM -k 5 120 $cli " + quote(archive.absolutePath))
        } finally {
            archive.delete()
        }
    }
}
