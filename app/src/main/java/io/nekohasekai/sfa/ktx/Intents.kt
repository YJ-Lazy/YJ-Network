package io.nekohasekai.sfa.ktx

import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.os.Build
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.getSystemService
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sfa.R

internal fun Activity.setTaskHiddenFromRecents(hidden: Boolean): Boolean {
    try {
        val currentId = taskId
        if (currentId < 0) return false
        val manager = getSystemService<ActivityManager>() ?: return false
        // Share and shortcut tasks have their own exclusion flags. Only update this task.
        for (task in manager.appTasks) {
            val info = try {
                task.taskInfo ?: continue
            } catch (_: IllegalArgumentException) {
                continue // The task was removed after getAppTasks().
            }
            @Suppress("DEPRECATION")
            val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.taskId else info.id
            if (id == currentId) {
                task.setExcludeFromRecents(hidden)
                return true
            }
        }
    } catch (e: RuntimeException) {
        Log.w("Recents", "Cannot update task visibility", e)
    }
    return false
}

fun Activity.startFilesForResult(launcher: ActivityResultLauncher<String>, input: String) {
    try {
        return launcher.launch(input)
    } catch (_: ActivityNotFoundException) {
    } catch (_: SecurityException) {
    }
    val builder = MaterialAlertDialogBuilder(this)
    builder.setPositiveButton(resources.getString(android.R.string.ok), null)
    builder.setMessage(R.string.file_manager_missing)
    builder.show()
}
