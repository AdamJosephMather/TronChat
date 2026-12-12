package com.tron.chat;

import android.app.*;
import android.content.*;
import android.os.Build;

final class Notifications {
    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("tron_messages", "Tron messages", NotificationManager.IMPORTANCE_HIGH));
        nm.cancel(1); nm.deleteNotificationChannel("tron_connection");
    }
    static Notification.Builder builder(Context c, String channel) {
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_notification).setContentTitle("Tron")
            .setColor(0xffb6e5fa).setContentIntent(open).setAutoCancel(true);
    }
    static synchronized void message(Context c, long id, String text) {
        long last = Store.prefs(c).getLong("notified", 0);
        if (id <= last) { android.util.Log.d("TronPush", "Duplicate notification suppressed"); return; }
        Store.prefs(c).edit().putLong("notified", id).apply();
        if (MainActivity.visible) { android.util.Log.d("TronPush", "Notification suppressed while chat is visible"); return; }
        try { c.getSystemService(NotificationManager.class).notify("tron_messages", 0,
            builder(c, "tron_messages").setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).build());
            android.util.Log.i("TronPush", "Message notification posted");
        } catch (SecurityException ignored) { android.util.Log.w("TronPush", "Notification permission is missing"); }
    }
}
