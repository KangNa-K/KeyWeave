package com.knj.keyweave.tourbox

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import com.knj.keyweave.MainActivity
import com.knj.keyweave.MapperApplication
import com.knj.keyweave.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TourBoxConnectionService : Service() {
    private val scope = MainScope()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "TourBox 连接", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mapper_monochrome)
            .setContentTitle("TourBox 已连接")
            .setContentText("点按管理设备连接和按键映射")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (failure: SecurityException) {
            denied(failure, startId)
            return START_NOT_STICKY
        } catch (failure: IllegalStateException) {
            denied(failure, startId)
            return START_NOT_STICKY
        }
        scope.launch(Dispatchers.Main.immediate) {
            (application as MapperApplication).runtime.tourBox.status.first { !it.connected }
            requested = false
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun denied(failure: RuntimeException, startId: Int) {
        Log.w(TAG, "Cannot promote TourBox connection", failure)
        requested = false
        stopSelf(startId)
    }

    override fun onDestroy() {
        scope.cancel()
        requested = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "tourbox_connection"
        private const val TAG = "TourBoxConnection"
        private var requested = false

        internal fun start(context: Context) {
            if (requested) return
            try {
                requested = context.startForegroundService(Intent(context, TourBoxConnectionService::class.java)) != null
            } catch (failure: SecurityException) {
                Log.w(TAG, "Cannot start TourBox connection service", failure)
            } catch (failure: IllegalStateException) {
                Log.w(TAG, "Cannot start TourBox connection service", failure)
            }
        }
    }
}
