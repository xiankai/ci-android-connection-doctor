package io.github.xiankai.ciconnectiondoctor.guard

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.xiankai.ciconnectiondoctor.MainActivity
import io.github.xiankai.ciconnectiondoctor.asha.GuideStep
import io.github.xiankai.ciconnectiondoctor.guide.GuideStepActivity
import io.github.xiankai.ciconnectiondoctor.guide.SHOW_STEPS

object PausedStreamingNotice {

    private const val NOTIFICATION_ID = 3

    fun afterReboot(context: Context) = show(
        context,
        "Phone sound is off",
        "Start the helper app to switch it back on.",
        resumeSteps(context),
        SHOW_STEPS,
    )

    fun afterStop(context: Context) = show(
        context,
        "Phone sound may be off",
        "If you can't hear the phone, start the helper app.",
        resumeSteps(context),
        SHOW_STEPS,
    )

    fun afterGivingUp(context: Context) = show(
        context,
        "Phone sound didn't come back",
        "The helper restarted Nucleus Smart once, then stopped so it won't keep reopening it. Open the helper to try again.",
        Intent(context, MainActivity::class.java),
        "Open helper",
    )

    fun cancel(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)

    private fun resumeSteps(context: Context): Intent = GuideStepActivity.intent(context, GuideStep.ResumeStreaming)

    private fun show(context: Context, title: String, text: String, target: Intent, action: String) {
        AshaGuardService.createChannels(context)
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            target,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, AshaGuardService.GUIDE_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(NotificationCompat.Action(0, action, open))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }
}
