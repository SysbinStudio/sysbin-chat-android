package com.sysbin.chat;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationManagerCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 独立于 WebView 的后台消息轮询，保证网页暂停后仍能收到系统通知。 */
public class MessageSyncService extends Service {
    private static final String API_URL = "https://chat.sysbin.top/api.php";
    private static final long POLL_INTERVAL_MS = 15000L;
    private static final String PREFS = "sysbin_message_sync";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_UID = "uid";
    private static final String KEY_LAST_ID = "last_id";
    private static final String KEY_INITIALIZED = "initialized";
    private static final String KEY_VISIBLE = "visible";
    private static final String KEY_ACTIVE = "active";
    private static final String KEY_ACTIVE_NAME = "active_name";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean polling = false;
    private boolean running = true;
    private static boolean alive = false;

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            pollOnce();
        }
    };

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    static void saveSession(Context context, String token, String uid) {
        prefs(context).edit().putString(KEY_TOKEN, token).putString(KEY_UID, uid).apply();
    }

    static void setVisible(Context context, boolean visible) {
        prefs(context).edit().putBoolean(KEY_VISIBLE, visible).apply();
    }

    static void setActiveConversation(Context context, String conversation) {
        prefs(context).edit().putString(KEY_ACTIVE, conversation == null ? "" : conversation).apply();
        NotificationHelper.cancelConversation(context, conversation);
    }

    static void setActiveConversationName(Context context, String name) {
        prefs(context).edit().putString(KEY_ACTIVE_NAME, name == null ? "" : name).apply();
    }

    static boolean hasSession(Context context) {
        String token = prefs(context).getString(KEY_TOKEN, "");
        return token != null && !token.isEmpty();
    }

    static void start(Context context) {
        if (!hasSession(context) || alive) return;
        Intent intent = new Intent(context, MessageSyncService.class);
        androidx.core.content.ContextCompat.startForegroundService(context, intent);
    }

    static void stop(Context context) {
        if (!hasSession(context) && !alive) return;
        prefs(context).edit().clear().apply();
        context.stopService(new Intent(context, MessageSyncService.class));
        NotificationManagerCompat.from(context).cancelAll();
    }

    @Override public void onCreate() {
        super.onCreate();
        alive = true;
        NotificationHelper.createChannels(this);
        startForeground(NotificationHelper.SYNC_NOTIFICATION_ID,
                NotificationHelper.buildSyncNotification(this));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String token = prefs(this).getString(KEY_TOKEN, "");
        if (token == null || token.isEmpty()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        handler.removeCallbacks(pollTask);
        handler.post(pollTask);
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    private void pollOnce() {
        if (polling || !running) return;
        polling = true;
        executor.execute(() -> {
            try {
                syncMessages();
            } catch (AuthExpiredException e) {
                stop(this);
            } catch (Exception ignored) {
                // 网络短暂失败时保留进度，等待下一轮重试。
            } finally {
                polling = false;
                if (running) handler.postDelayed(pollTask, POLL_INTERVAL_MS);
            }
        });
    }

    private void syncMessages() throws Exception {
        SharedPreferences preferences = prefs(this);
        String token = preferences.getString(KEY_TOKEN, "");
        String uid = preferences.getString(KEY_UID, "");
        if (token.isEmpty() || uid.isEmpty()) return;

        boolean initialized = preferences.getBoolean(KEY_INITIALIZED, false);
        int after = initialized ? preferences.getInt(KEY_LAST_ID, 0) : 0;

        // 首次安装/登录只同步进度，不把历史消息当作新消息提醒。
        for (int batch = 0; batch < 20; batch++) {
            JSONObject request = new JSONObject();
            request.put("action", "poll");
            request.put("after", after);
            JSONObject response = requestApi(request, token);
            JSONArray messages = response.optJSONArray("messages");
            if (messages == null) break;

            ConversationInfo conversations = null;
            if (initialized && messages.length() > 0) {
                conversations = loadConversations(token);
            }
            int maxId = after;
            for (int i = 0; i < messages.length(); i++) {
                JSONObject message = messages.optJSONObject(i);
                if (message == null) continue;
                int id = message.optInt("id", 0);
                maxId = Math.max(maxId, id);
                if (initialized) {
                    maybeNotify(message, uid, conversations);
                }
            }
            after = maxId;
            preferences.edit().putInt(KEY_LAST_ID, maxId).apply();
            if (!initialized && messages.length() >= 200) continue;
            if (!initialized) preferences.edit().putBoolean(KEY_INITIALIZED, true).apply();
            break;
        }
    }

    private void maybeNotify(JSONObject message, String uid, ConversationInfo conversations) {
        if (message.optBoolean("mine") || uid.equals(message.optString("from"))) return;
        if (message.optBoolean("deleted") || message.optBoolean("recalled")) return;
        if ("system".equals(message.optString("type"))) return;

        String conversation = message.optString("conv");
        SharedPreferences preferences = prefs(this);
        boolean visible = preferences.getBoolean(KEY_VISIBLE, true);
        String active = preferences.getString(KEY_ACTIVE, "");
        if (visible && conversation.equals(active)) return;

        boolean mentioned = false;
        JSONArray mentions = message.optJSONArray("mentions");
        if (mentions != null) {
            for (int i = 0; i < mentions.length(); i++) {
                if (uid.equals(mentions.optString(i))) {
                    mentioned = true;
                    break;
                }
            }
        }
        String conversationName = "";
        boolean muted = false;
        if (conversations != null) {
            conversationName = conversations.names.containsKey(conversation)
                    ? conversations.names.get(conversation) : "";
            muted = conversations.muted.contains(conversation);
        }
        if (muted && !mentioned) return;

        String from = message.optString("fromName", "好友");
        String activeName = preferences.getString(KEY_ACTIVE_NAME, "");
        if (visible && !activeName.isEmpty()
                && (activeName.equals(conversationName) || activeName.equals(from))) return;
        String title = conversation.startsWith("g:") && !conversationName.isEmpty()
                ? conversationName + " · " + from : from;
        String text = preview(message);
        String targetName = conversationName.isEmpty() ? from : conversationName;
        NotificationHelper.showMessage(this, message.optInt("id"), conversation, targetName, title, text);
    }

    private ConversationInfo loadConversations(String token) {
        ConversationInfo result = new ConversationInfo();
        try {
            JSONObject response = requestApi(new JSONObject().put("action", "list_conversations"), token);
            JSONArray list = response.optJSONArray("conversations");
            if (list == null) return result;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id");
                result.names.put(id, item.optString("name"));
                if (item.optBoolean("muted")) result.muted.add(id);
            }
        } catch (Exception ignored) {
            // 会话名称/免打扰拉取失败不阻塞新消息通知。
        }
        return result;
    }

    private String preview(JSONObject message) {
        String type = message.optString("type", "text");
        switch (type) {
            case "image": return "[图片]";
            case "video": return "[视频]";
            case "voice": return "[语音]";
            case "file": {
                JSONObject meta = message.optJSONObject("meta");
                return "[文件] " + (meta == null ? "" : meta.optString("name"));
            }
            case "merged": return "[聊天记录]";
            default:
                String text = message.optString("text", "[消息]").replace('\n', ' ').trim();
                return text.isEmpty() ? "[消息]" : text;
        }
    }

    private JSONObject requestApi(JSONObject payload, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(API_URL).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            if (status == 401 || status == 403) throw new AuthExpiredException();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String text = readFully(stream);
            if (status < 200 || status >= 300) throw new Exception("HTTP " + status);
            JSONObject response = new JSONObject(text);
            if (!response.optBoolean("ok")) throw new Exception("API error");
            return response;
        } finally {
            connection.disconnect();
        }
    }

    private String readFully(InputStream stream) throws Exception {
        if (stream == null) return "";
        StringBuilder result = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            char[] buffer = new char[4096];
            int count;
            while ((count = reader.read(buffer)) != -1) result.append(buffer, 0, count);
        }
        return result.toString();
    }

    @Override public void onDestroy() {
        alive = false;
        running = false;
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        super.onDestroy();
    }

    private static final class ConversationInfo {
        final Map<String, String> names = new HashMap<>();
        final Set<String> muted = new HashSet<>();
    }

    private static final class AuthExpiredException extends Exception {}
}
