package com.penscribe

import android.app.Application
import android.content.Context
import android.os.Build
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Only job: on Boox tablets, open the hidden Android APIs the Onyx pen SDK uses, before any of
 * its classes load. It has to happen this early, or the SDK's classes fail for the rest of the
 * run. Other devices skip it.
 */
class PenscribeApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (FastInk.supported) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("")
            } catch (_: Throwable) {
                // Fast ink will fail to start and normal ink is used instead.
            }
        }
    }
}
