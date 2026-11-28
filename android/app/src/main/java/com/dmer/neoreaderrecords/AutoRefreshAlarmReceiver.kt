package com.dmer.neoreaderrecords

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AutoRefreshAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        DailyRefreshScheduler.receive(context, intent) {
            AutoRefreshWorker.enqueue(context, "daily_alarm")
        }
    }
}
