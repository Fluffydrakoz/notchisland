package com.notchisland

import android.app.Notification
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifListener : NotificationListenerService() {

    private var msm: MediaSessionManager? = null
    private var current: MediaController? = null

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) { pull() }
        override fun onPlaybackStateChanged(state: PlaybackState?) { pull() }
        override fun onSessionDestroyed() { refreshSessions() }
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> choose(list ?: emptyList()) }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            msm = getSystemService(MediaSessionManager::class.java)
            val cn = ComponentName(this, NotifListener::class.java)
            msm?.addOnActiveSessionsChangedListener(sessionsListener, cn)
            refreshSessions()
        } catch (e: Exception) {
        }
    }

    override fun onListenerDisconnected() {
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (e: Exception) {}
        current?.unregisterCallback(cb)
        current = null
        Hub.hasMedia = false
        Hub.playing = false
        Hub.controller = null
        Hub.changed()
        super.onListenerDisconnected()
    }

    private fun refreshSessions() {
        try {
            val cn = ComponentName(this, NotifListener::class.java)
            choose(msm?.getActiveSessions(cn) ?: emptyList())
        } catch (e: Exception) {
        }
    }

    private fun choose(list: List<MediaController>) {
        val pick = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull()
        if (pick != null && current != null && pick.sessionToken == current?.sessionToken) {
            pull(); return
        }
        current?.unregisterCallback(cb)
        current = pick
        pick?.registerCallback(cb)
        pull()
    }

    private fun pull() {
        val c = current
        if (c == null) {
            Hub.hasMedia = false
            Hub.playing = false
            Hub.controller = null
            Hub.changed()
            return
        }
        val md = c.metadata
        val st = c.playbackState
        val title = md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val art = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        if (art !== Hub.art) Hub.accent = Hub.accentFrom(art)
        Hub.art = art
        Hub.title = title
        Hub.artist = artist
        Hub.durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        Hub.controller = c

        val playing = st?.state == PlaybackState.STATE_PLAYING
        Hub.playing = playing
        if (playing) Hub.lastPlaying = SystemClock.elapsedRealtime()
        Hub.posMs = st?.position ?: 0L
        Hub.posTime = st?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime()
        Hub.speed = st?.playbackSpeed ?: 1f
        Hub.hasMedia = title.isNotEmpty() && st != null &&
            st.state != PlaybackState.STATE_STOPPED && st.state != PlaybackState.STATE_NONE
        Hub.changed()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        if (sbn.packageName == packageName) return
        val isCall = n.category == Notification.CATEGORY_CALL
        if (!isCall && (n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        when (n.category) {
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM -> return
        }
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""

        var icon: android.graphics.Bitmap? = null
        try {
            val large = n.getLargeIcon()
            if (large != null) icon = large.loadDrawable(this)?.let { drawableToBitmap(it, 96) }
        } catch (e: Exception) {
        }
        if (icon == null) {
            try {
                icon = drawableToBitmap(packageManager.getApplicationIcon(sbn.packageName), 96)
            } catch (e: Exception) {
            }
        }
        val acts = ArrayList<NoticeAction>()
        if (isCall) {
            try {
                n.actions?.take(2)?.forEach { acts.add(NoticeAction(it.title?.toString() ?: "", it.actionIntent)) }
            } catch (e: Exception) {
            }
        }
        Hub.postNotice(
            Notice(title, text, icon, n.contentIntent, sbn.packageName, acts, isCall),
            if (isCall) 30000 else 4500
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val cur = Hub.notice
        if (cur != null && cur.isCall && cur.pkg == sbn.packageName) Hub.dismissNotice()
    }
}
