package com.freebrowser.app

import android.app.*
import android.content.Intent
import android.os.PowerManager

class PlayService : Service() {
  private var lock: PowerManager.WakeLock? = null
  override fun onBind(i: Intent?) = null
  override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
    getSystemService(NotificationManager::class.java)
      .createNotificationChannel(NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW))
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    startForeground(1, Notification.Builder(this, "play").setSmallIcon(R.drawable.ic_home)
      .setContentTitle("SutraWeb").setContentText("Media chal raha hai").setContentIntent(open).build())
    if (lock == null) lock = getSystemService(PowerManager::class.java)
      .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sutraweb:play").apply { acquire(6 * 60 * 60 * 1000L) }
    return START_NOT_STICKY
  }
  // Recents se hatate hi sab band
  override fun onTaskRemoved(root: Intent?) { stopSelf(); android.os.Process.killProcess(android.os.Process.myPid()) }
  override fun onDestroy() { lock?.takeIf { it.isHeld }?.release(); super.onDestroy() }
}
