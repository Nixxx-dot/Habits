package com.nikita.habits

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object VoiceRequest {
    var approved=false
    var pending by mutableStateOf(false)

    fun check(intent: Intent?) {
        if (approved && intent?.getBooleanExtra("voice", false) == true) {
            approved=false
            intent.removeExtra("voice")
            pending = true
        }
    }

    fun intent(ctx: Context): Intent = Intent(ctx, VoiceGate::class.java)
        .putExtra("voice", true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun pendingIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 77, intent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}

class JarvisTile : TileService() {
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    override fun onClick() {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(VoiceRequest.pendingIntent(this))
        else startActivityAndCollapse(VoiceRequest.intent(this))
    }
}

object AddRequest {
    private const val ACTION = "com.nikita.habits.action.WIDGET_ADD"
    var pending by mutableStateOf(false)

    fun check(intent: Intent?) {
        if (intent != null && intent.action == ACTION) {
            intent.action = null
            pending = true
        }
    }

    fun pendingIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 78, Intent(ctx, MainActivity::class.java)
            .setAction(ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}
class VoiceGate:android.app.Activity(){
    override fun onCreate(state:android.os.Bundle?){
        super.onCreate(state)
        VoiceRequest.approved=true
        startActivity(Intent(this,MainActivity::class.java).putExtra("voice",true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
