package com.freebrowser.app

import android.app.*
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.PowerManager
import org.mozilla.geckoview.MediaSession

class PlayService : Service() {
  companion object { var media: MediaSession? = null; var playing = false; var title = "Media" }
  private var lock: PowerManager.WakeLock? = null
  private lateinit var session: android.media.session.MediaSession
  override fun onBind(i: Intent?) = null

  override fun onCreate() {
    super.onCreate()
    session = android.media.session.MediaSession(this, "SutraWeb")
    session.setCallback(object : android.media.session.MediaSession.Callback() {
      override fun onPlay() { media?.play() }
      override fun onPause() { media?.pause() }
    })
    session.isActive = true
    getSystemService(NotificationManager::class.java)
      .createNotificationChannel(NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW))
    lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sutraweb:play")
  }

  override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
    if (i?.action == "toggle") { if (playing) media?.pause() else media?.play() }
    session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
      .putString(MediaMetadata.METADATA_KEY_ARTIST, "SutraWeb").build())
    session.setPlaybackState(PlaybackState.Builder()
      .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
      .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val toggle = PendingIntent.getService(this, 1, Intent(this, PlayService::class.java).setAction("toggle"), PendingIntent.FLAG_IMMUTABLE)
    val icon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
    try { startForeground(1, Notification.Builder(this, "play").setSmallIcon(R.drawable.ic_home)
      .setContentTitle(title).setContentText("SutraWeb").setContentIntent(open)
      .setVisibility(Notification.VISIBILITY_PUBLIC)
      .addAction(Notification.Action.Builder(Icon.createWithResource(this, icon), "Play/Pause", toggle).build())
      .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0)).build())
    } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
    if (playing && lock?.isHeld == false) lock?.acquire(6 * 60 * 60 * 1000L)
    if (!playing && lock?.isHeld == true) lock?.release()
    return START_NOT_STICKY
  }
  // Recents se hatate hi sab band
  override fun onTaskRemoved(root: Intent?) { stopSelf(); android.os.Process.killProcess(android.os.Process.myPid()) }
  override fun onDestroy() { if (lock?.isHeld == true) lock?.release(); session.release(); super.onDestroy() }
}
