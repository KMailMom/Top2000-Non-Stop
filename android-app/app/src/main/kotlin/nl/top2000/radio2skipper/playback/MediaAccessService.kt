package nl.top2000.radio2skipper.playback

import android.service.notification.NotificationListenerService

/**
 * Deliberately empty. Android only lets an app control another app's media session when it has an enabled
 * notification listener. We never read notifications: no callback is overridden.
 */
class MediaAccessService : NotificationListenerService()
