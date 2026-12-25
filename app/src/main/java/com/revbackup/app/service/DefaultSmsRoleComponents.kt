package com.revbackup.app.service

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder

/**
 * Minimal components required by Android for an app to qualify for RoleManager.ROLE_SMS
 * during non-root SMS restore. RevBackup only requests the role temporarily and asks
 * the user to restore their normal messaging app immediately afterwards.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // Stub receiver required for ROLE_SMS eligibility.
    }
}

class WapPushDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // Stub receiver required for ROLE_SMS eligibility.
    }
}

class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}

class ComposeSmsActivity : Activity() {
    override fun onStart() {
        super.onStart()
        finish()
    }
}
