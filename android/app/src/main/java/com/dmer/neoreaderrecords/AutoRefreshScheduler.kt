package com.dmer.neoreaderrecords

import android.content.Context

object AutoRefreshScheduler {
    fun reschedule(context: Context) {
        cancelDaily(context)
        if (context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE).getString("source_mode", "") == "KOREADER") {
            com.dmer.neoreaderrecords.koreader.KOReaderDailyScheduler.reschedule(context)
            return
        }
        DailyRefreshScheduler.reschedule(context)
    }

    fun cancelDaily(context: Context) {
        com.dmer.neoreaderrecords.koreader.KOReaderDailyScheduler.cancel(context)
        DailyRefreshScheduler.cancel(context)
    }
}
