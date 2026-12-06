package com.sysbin.chat;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;

import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

/** 系统通知渠道与消息通知。 */
final class NotificationHelper {
    static final String CHANNEL_MESSAGES = "chat_messages";
    static final String CHANNEL_SYNC = "message_sync";
    static final int SYNC_NOTIFICATION_ID = 1000;

    private NotificationHelper() {}

    static void createChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;

        NotificationChannel messages = new NotificationChannel(
                CHANNEL_MESSAGES, "聊天消息", NotificationManager.IMPORTANCE_HIGH);
        messages.setDescription("新私聊、群聊和 @ 提醒");
        messages.enableVibration(true);
        messages.setShowBadge(true);

        NotificationChannel sync = new NotificationChannel(
                CHANNEL_SYNC, "消息接收服务", NotificationManager.IMPORTANCE_LOW);
        sync.setDescription("保持后台接收消息；可在系统设置中隐藏此常驻通知");
        sync.setShowBadge(false);
        sync.setSound(null, null);
        sync.enableVibration(false);

        manager.createNotificationChannel(messages);
        manager.createNotificationChannel(sync);
    }

    static android.app.Notification buildSyncNotification(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(context, CHANNEL_SYNC)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText("消息接收服务运行中")
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    static void showMessage(Context context, int messageId, String conversationId,
                            String conversationName, String title, String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        Intent intent = new Intent(context, MainActivity.class);
        intent.setAction("com.sysbin.chat.OPEN_CONVERSATION");
        intent.putExtra("conversation", conversationId);
        intent.putExtra("conversationName", conversationName);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(context, conversationId.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(Color.rgb(108, 92, 231))
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL);

        // 同一会话使用固定通知 ID，新消息替换旧通知，避免通知栏刷屏。
        NotificationManagerCompat.from(context).notify(conversationId.hashCode(), builder.build());
    }

    static void cancelConversation(Context context, String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) return;
        NotificationManagerCompat.from(context).cancel(conversationId.hashCode());
    }
}
