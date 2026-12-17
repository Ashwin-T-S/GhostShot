package com.ghostshot.app.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

data class PermissionStatus(
    val hasFolderAccess: Boolean,
    val folderDisplay: String?,
    val isBatteryUnrestricted: Boolean,
    val hasOverlayPermission: Boolean,
    val hasNotificationAccess: Boolean,
    val hasReadMediaPermission: Boolean,
    val hasPostNotifications: Boolean
) {
    val allCoreGranted: Boolean
        get() = hasFolderAccess &&
            isBatteryUnrestricted &&
            hasOverlayPermission &&
            hasNotificationAccess &&
            hasReadMediaPermission &&
            hasPostNotifications
}

object PermissionManager {

    fun checkStatus(context: Context, savedFolderUri: String?, savedFolderDisplay: String?): PermissionStatus {
        val hasFolder = hasPersistedTreePermission(context, savedFolderUri)
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryUnrestricted = powerManager.isIgnoringBatteryOptimizations(context.packageName)
        val overlayGranted = Settings.canDrawOverlays(context)
        val notificationAccess = NotificationManagerCompat
            .getEnabledListenerPackages(context)
            .contains(context.packageName)

        val readMediaPermission = readMediaPermissionName()
        val hasReadMedia = ContextCompat.checkSelfPermission(
            context,
            readMediaPermission
        ) == PackageManager.PERMISSION_GRANTED

        val hasPostNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return PermissionStatus(
            hasFolderAccess = hasFolder,
            folderDisplay = if (hasFolder) savedFolderDisplay else null,
            isBatteryUnrestricted = batteryUnrestricted,
            hasOverlayPermission = overlayGranted,
            hasNotificationAccess = notificationAccess,
            hasReadMediaPermission = hasReadMedia,
            hasPostNotifications = hasPostNotifications
        )
    }

    fun readMediaPermissionName(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    fun persistFolderUri(context: Context, uri: Uri): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
        return runCatching {
            DocumentsContract.getTreeDocumentId(uri)
        }.getOrNull() ?: uri.lastPathSegment ?: uri.toString()
    }

    private fun hasPersistedTreePermission(context: Context, uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        val targetUri = Uri.parse(uriString)
        return context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri == targetUri && perm.isReadPermission && perm.isWritePermission
        }
    }

    fun batteryOptimizationIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
    }

    fun batterySettingsFallbackIntent(): Intent {
        return Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    }

    fun overlaySettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
    }

    fun notificationAccessIntent(): Intent {
        return Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
}
