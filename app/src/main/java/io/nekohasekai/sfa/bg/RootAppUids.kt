// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.bg

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import io.nekohasekai.sfa.R
import kotlinx.coroutines.CancellationException

/**
 * One lookup scope per Root configuration. Package visibility can differ between
 * the app picker and the service. Never persist UIDs across installs or users.
 */
internal class RootAppUids(
    private val ownPackage: String,
    private val ownUid: Int,
    private val direct: (String) -> Int?,
    private val installed: suspend () -> Map<String, Int>,
    private val queryError: String,
    private val emptyWhitelist: String,
) {
    private val resolved = mutableMapOf<String, Int?>()
    private var snapshot: Map<String, Int>? = null
    val missingCount: Int get() = resolved.values.count { it == null }
    var recovered = false
        private set

    private fun sameUser(uid: Int) = uid >= 0 && uid / 100000 == ownUid / 100000

    suspend fun resolve(name: String): Int? {
        if (name in resolved) return resolved[name]
        val uid = direct(name)?.takeIf(::sameUser) ?: fromRoot(name)
        resolved[name] = uid
        return uid
    }

    private suspend fun fromRoot(name: String): Int? {
        // A failed or incomplete package query is not evidence of an uninstall.
        val packages = snapshot ?: try {
            installed().also {
                require(it[ownPackage] == ownUid)
                snapshot = it
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException(queryError, e)
        }
        val uid = packages[name] ?: return null
        require(sameUser(uid)) { queryError }
        recovered = true
        return uid
    }

    suspend fun capture(names: Set<String>, whitelist: Boolean): List<Int> {
        val uids = names.mapNotNull { resolve(it) }
            .filter { !whitelist || (it != ownUid && it != 0) }
            .distinct().sorted()
        // An empty include_uid would capture every application.
        require(!whitelist || uids.isNotEmpty()) { emptyWhitelist }
        return uids
    }

    companion object {
        @Suppress("DEPRECATION")
        fun forContext(context: Context) = RootAppUids(
            ownPackage = context.packageName,
            ownUid = Process.myUid(),
            direct = { name ->
                try {
                    val app = context.packageManager.getApplicationInfo(name, 0)
                    app.uid.takeIf { app.flags and ApplicationInfo.FLAG_INSTALLED != 0 }
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            },
            installed = {
                // RootClient requests only the calling Android user. Exclude
                // retained data and packages installed solely for other users.
                RootClient.getInstalledPackages(0).mapNotNull { pkg ->
                    val app = pkg.applicationInfo ?: return@mapNotNull null
                    if (app.flags and ApplicationInfo.FLAG_INSTALLED == 0) return@mapNotNull null
                    pkg.packageName to app.uid
                }.toMap()
            },
            queryError = context.getString(R.string.yj_root_package_query_error),
            emptyWhitelist = context.getString(R.string.yj_root_whitelist_empty),
        )
    }
}
