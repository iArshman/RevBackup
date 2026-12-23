package com.revbackup.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShortcutsActivitySecurityTest {

    @Test
    fun shortcutsActivityIsNotExportedInMergedManifest() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(ctx, ShortcutsActivity::class.java)
        val info = ctx.packageManager.getActivityInfo(component, 0)
        assertFalse(
            "ShortcutsActivity must have android:exported=\"false\" so third-party apps cannot trigger restore/delete/schedule actions",
            info.exported
        )
    }

    @Test
    fun requestPinShortcutSubmitsPinnedShortcutTargetingShortcutsActivityOnApi26Plus() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val sm = ctx.getSystemService(ShortcutManager::class.java)
        assertNotNull(sm)
        shadowOf(sm).setIsRequestPinShortcutSupported(true)

        val pinned = ShortcutsActivity.requestPinShortcut(
            context = ctx,
            shortcutId = "sched_nightly",
            shortLabel = "Nightly Backup",
            kind = ShortcutsActivity.KIND_SCHEDULE,
            targetId = "sched_nightly"
        )
        assertTrue("Pinned shortcut request should succeed on API 26+", pinned)

        val pinnedList = sm.pinnedShortcuts
        val entry = pinnedList.firstOrNull { it.id == "rev_${ShortcutsActivity.KIND_SCHEDULE}_sched_nightly" }
        assertNotNull("ShortcutManager should record the pinned shortcut", entry)
        val launchIntent = entry!!.intent
        assertNotNull(launchIntent)
        assertEquals(Intent.ACTION_VIEW, launchIntent!!.action)
        assertEquals(ShortcutsActivity::class.java.name, launchIntent.component?.className)
        assertEquals(ShortcutsActivity.KIND_SCHEDULE, launchIntent.getStringExtra(ShortcutsActivity.EXTRA_KIND))
        assertEquals("sched_nightly", launchIntent.getStringExtra(ShortcutsActivity.EXTRA_TARGET_ID))
    }

    @Test
    fun cloudOnlyManifestEntriesRespectFlavorFlag() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val pkgInfo = ctx.packageManager.getPackageInfo(
            ctx.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue("INTERNET should remain present for AppUpdateManager", "android.permission.INTERNET" in perms)
        if (BuildConfig.ENABLE_CLOUD) {
            assertTrue(
                "Cloud flavor should declare ACCESS_LOCAL_NETWORK",
                "android.permission.ACCESS_LOCAL_NETWORK" in perms
            )
        } else {
            assertFalse(
                "Local flavor must NOT declare ACCESS_LOCAL_NETWORK",
                "android.permission.ACCESS_LOCAL_NETWORK" in perms
            )
        }
    }
}
