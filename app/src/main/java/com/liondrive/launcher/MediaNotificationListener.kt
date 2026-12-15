package com.liondrive.launcher

import android.service.notification.NotificationListenerService

/**
 * Optional NotificationListenerService allowing MediaSessionManager to read active
 * track metadata and playback state when Notification Access is granted.
 */
class MediaNotificationListener : NotificationListenerService()
