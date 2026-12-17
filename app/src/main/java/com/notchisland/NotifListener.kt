package com.notchisland

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Optional: lets the island show incoming notifications and now-playing music. */
class NotifListener : NotificationListenerService() {

    private var lastKey = ""
    private var lastAt = 0L

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!IslandService.running) return
        val n = sbn.notification ?: return
        if (sbn.packageName == packageName) return
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))
            ?.toString()?.trim().orEmpty()

        var icon: android.graphics.Bitmap? = null
        var mono = false
        try {
            val large = n.getLargeIcon()?.loadDrawable(this)
            if (large != null) icon = large.toBmp(96)
            else n.smallIcon?.loadDrawable(this)?.let { icon = it.toBmp(96); mono = true }
        } catch (e: Exception) { }

        if (n.category == Notification.CATEGORY_TRANSPORT) {
            if (!Prefs.bool(this, "media", true) || title.isEmpty()) return
            Hub.post(Notice(title, text, icon, Notice.Kind.MEDIA, mono, intent = n.contentIntent))
            return
        }

        if (!Prefs.bool(this, "notifs", true)) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (title.isEmpty() && text.isEmpty()) return

        val key = sbn.key + title + text
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastAt < 2500) return
        lastKey = key; lastAt = now

        Hub.post(Notice(title.ifEmpty { text }, if (title.isEmpty()) "" else text, icon,
            Notice.Kind.NOTIF, mono, intent = n.contentIntent))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.notification?.category == Notification.CATEGORY_TRANSPORT) Hub.clear(Notice.Kind.MEDIA)
    }
}
