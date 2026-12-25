package com.revbackup.core.installer

import android.content.pm.PackageInstaller

/**
 * Maps Android [PackageInstaller] status codes and `EXTRA_STATUS_MESSAGE` strings
 * into clear, human-readable error descriptions.
 */
object PackageInstallerErrorMapper {
    fun map(status: Int, statusMessage: String?): String {
        val raw = statusMessage.orEmpty().trim()
        val upper = raw.uppercase()
        val detail = when {
            upper.contains("INSTALL_FAILED_MISSING_SPLIT") || upper.contains("MISSING_SPLIT") ->
                "Missing split APK (base + all split APKs must be installed together)"
            upper.contains("INSTALL_FAILED_NO_MATCHING_ABIS") || upper.contains("NO_MATCHING_ABIS") ->
                "No matching CPU ABI for this device"
            upper.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || upper.contains("SIGNATURES DO NOT MATCH") || upper.contains("INCONSISTENT_CERTIFICATES") ->
                "Signature mismatch with the currently installed version (uninstall existing app first)"
            upper.contains("INSTALL_FAILED_VERSION_DOWNGRADE") || upper.contains("DOWNGRADE") ->
                "Cannot downgrade over a newer installed version"
            upper.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE") ->
                "Not enough storage space to install APK"
            upper.contains("INSTALL_FAILED_TEST_ONLY") ->
                "APK is marked testOnly and cannot be installed normally"
            upper.contains("INSTALL_FAILED_OLDER_SDK") || upper.contains("INSTALL_FAILED_NEWER_SDK") ->
                "APK Android SDK level is incompatible with this device"
            upper.contains("INSTALL_FAILED_USER_RESTRICTED") ->
                "Installation restricted by user/device policy"
            upper.contains("INSTALL_PARSE_FAILED") ->
                "APK archive could not be parsed (corrupt or unsupported)"
            else -> null
        }
        if (detail != null) {
            return if (raw.isNotBlank() && !raw.equals(detail, ignoreCase = true)) {
                "$detail [$raw]"
            } else {
                detail
            }
        }
        return when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                raw.ifBlank { "Install cancelled" }
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                raw.ifBlank { "Conflicting version or signature already installed" }
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                raw.ifBlank { "APK is incompatible with this device" }
            PackageInstaller.STATUS_FAILURE_INVALID ->
                raw.ifBlank { "Invalid APK archive" }
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                raw.ifBlank { "Not enough storage space" }
            else -> raw.ifBlank { "Install failed (status=$status)" }
        }
    }
}
