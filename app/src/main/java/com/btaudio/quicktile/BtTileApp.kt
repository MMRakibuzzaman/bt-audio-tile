package com.btaudio.quicktile

import android.app.Application
import android.content.Context
import android.os.Build
import com.google.android.material.color.DynamicColors
import com.topjohnwu.superuser.Shell
import com.btaudio.quicktile.root.BtAudioController
import org.lsposed.hiddenapibypass.HiddenApiBypass

class BtTileApp : Application() {
    override fun onCreate() {
        super.onCreate()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HiddenApiBypass.addHiddenApiExemptions("")
        }

        DynamicColors.applyToActivitiesIfAvailable(this)

        Shell.enableVerboseLogging = BuildConfig.DEBUG
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setContext(this)
                .setTimeout(10)
        )
    }

    companion object {
        @Volatile
        private var sharedController: BtAudioController? = null

        fun getController(context: Context): BtAudioController {
            return sharedController ?: synchronized(this) {
                sharedController ?: BtAudioController(context.applicationContext).also {
                    sharedController = it
                }
            }
        }
    }
}
