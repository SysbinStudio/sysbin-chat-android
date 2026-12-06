package com.sysbin.chat;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;

public class MainActivity extends AppCompatActivity {

    private static final String TAG = "SysbinChat";
    /** 线上聊天室地址 */
    private static final String CHAT_URL = "https://chat.sysbin.top/";

    private WebView webView;
    private ProgressBar progressBar;
    private String pendingConversation = "";
    private String pendingConversationName = "";
    private final Handler sessionHandler = new Handler(Looper.getMainLooper());
    private final Runnable sessionProbe = new Runnable() {
        @Override public void run() {
            probeWebSession();
            sessionHandler.postDelayed(this, 8000);
        }
    };

    /** 文件选择器回调（Web 端 <input type="file"> 触发） */
    private ValueCallback<Uri[]> filePathCallback;
    private Uri cameraImageUri;
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_CAMERA = 1002;
    private static final int REQ_PERMISSIONS = 1003;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 沉浸式状态栏：内容延伸到状态栏下方，背景透明
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }

        setContentView(R.layout.activity_main);

        NotificationHelper.createChannels(this);
        pendingConversation = getIntent().getStringExtra("conversation");
        if (pendingConversation == null) pendingConversation = "";
        pendingConversationName = getIntent().getStringExtra("conversationName");
        if (pendingConversationName == null) pendingConversationName = "";

        webView = findViewById(R.id.webview);
        progressBar = findViewById(R.id.progress);

        configureWebView();
        requestRuntimePermissions();
        webView.loadUrl(CHAT_URL);
        sessionHandler.postDelayed(sessionProbe, 2000);
    }

    /** 兼容尚未更新的线上网页：直接从 WebView 同步登录状态，8 秒探测一次。 */
    private void probeWebSession() {
        if (webView == null) return;
        String script = "(function(){"
                + "try{var app=document.getElementById('app'),heading=document.getElementById('chatName');"
                + "var open=!!(app&&app.classList.contains('chat-open'));"
                + "SysbinAndroid.setActiveConversationName(open&&heading?heading.textContent:'');}"
                + "catch(e){}"
                + "try{var t=localStorage.getItem('chat-token');"
                + "if(!t){SysbinAndroid.stopMessageSync();return;}"
                + "fetch('api.php',{method:'POST',headers:{'Content-Type':'application/json',"
                + "'Authorization':'Bearer '+t},body:'{\"action\":\"me\"}'})"
                + ".then(function(r){return r.json();}).then(function(d){"
                + "if(d.ok){SysbinAndroid.startMessageSync(t,d.user.id);}}).catch(function(){});}"
                + "catch(e){}})();";
        webView.evaluateJavascript(script, null);
    }

    private void configureWebView() {
        WebSettings settings = webView.getSettings();

        // 核心：启用 JavaScript、本地存储（登录 token 存在 localStorage）
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);

        // 桌面版 viewport，保证 Web 界面按桌面布局渲染
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);

        // 缓存策略
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);

        // 媒体播放需要用户手势？允许自动播放语音消息
        settings.setMediaPlaybackRequiresUserGesture(false);

        // User-Agent 加上标识，方便后端识别（不影响功能）
        String ua = settings.getUserAgentString();
        settings.setUserAgentString(ua + " SysbinChatAndroid/1.1");

        // 深色模式：让 WebView 跟随系统主题（Web 端支持明暗切换）
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(settings, WebSettingsCompat.FORCE_DARK_OFF);
        }

        webView.addJavascriptInterface(new NativeBridge(), "SysbinAndroid");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if (scheme == null) return false;
                // 站内页面继续在 WebView 内打开
                if (scheme.equals("http") || scheme.equals("https")) {
                    String host = uri.getHost();
                    if (host != null && (host.equals("chat.sysbin.top") || host.endsWith(".sysbin.top"))) {
                        return false;
                    }
                }
                // 外部链接（tel/mailto/其他网站）交给系统浏览器
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                    startActivity(intent);
                } catch (Exception e) {
                    Log.w(TAG, "无法打开外部链接: " + uri);
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progressBar.setVisibility(View.GONE);
                probeWebSession();
                dispatchPendingConversation();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress < 100) {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                } else {
                    progressBar.setVisibility(View.GONE);
                }
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage msg) {
                Log.d(TAG, "console: " + msg.message());
                return true;
            }

            // 处理 <input type="file"> 文件选择（上传图片、视频、文件、头像）
            @Override
            public boolean onShowFileChooser(WebView webView,
                                             ValueCallback<Uri[]> filePathCallback,
                                             FileChooserParams fileChooserParams) {
                MainActivity.this.filePathCallback = filePathCallback;
                Intent chooser = createFileChooserIntent(fileChooserParams);
                try {
                    startActivityForResult(chooser, REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    MainActivity.this.filePathCallback = null;
                    Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }
        });

        // 允许调试（release 包建议关闭，这里保留方便排查线上 WebView 问题）
        WebView.setWebContentsDebuggingEnabled(true);
    }

    private Intent createFileChooserIntent(WebChromeClient.FileChooserParams params) {
        boolean multiple = (params.getMode() & WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) != 0;
        String[] accept = params.getAcceptTypes();

        Intent cameraIntent = null;
        if (hasCameraPermission() && getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            cameraIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            try {
                cameraImageUri = FileProvider.getUriForFile(this,
                        getPackageName() + ".fileprovider", createTempImageFile());
                cameraIntent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
                cameraIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception e) {
                cameraIntent = null;
            }
        }

        Intent contentIntent = new Intent(Intent.ACTION_GET_CONTENT);
        contentIntent.setType("*/*");
        contentIntent.addCategory(Intent.CATEGORY_OPENABLE);
        if (accept != null && accept.length > 0 && !accept[0].isEmpty()) {
            contentIntent.setType(accept[0]);
        }
        if (multiple) {
            contentIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }

        List<Intent> intents = new ArrayList<>();
        if (cameraIntent != null) intents.add(cameraIntent);
        intents.add(contentIntent);

        Intent chooser = Intent.createChooser(intents.isEmpty() ? contentIntent : intents.get(0), "选择文件");
        if (intents.size() > 1) {
            Intent[] rest = intents.subList(1, intents.size()).toArray(new Intent[0]);
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, rest);
        }
        return chooser;
    }

    private File createTempImageFile() {
        File dir = new File(getCacheDir(), "camera");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "capture_" + System.currentTimeMillis() + ".jpg");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER) {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK) {
                if (data != null && data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data != null && data.getData() != null) {
                    results = new Uri[]{data.getData()};
                } else if (cameraImageUri != null) {
                    results = new Uri[]{cameraImageUri};
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
            cameraImageUri = null;
        }
    }

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
            needed.add(Manifest.permission.READ_MEDIA_IMAGES);
            needed.add(Manifest.permission.READ_MEDIA_VIDEO);
            needed.add(Manifest.permission.READ_MEDIA_AUDIO);
        } else {
            needed.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        needed.add(Manifest.permission.CAMERA);
        needed.add(Manifest.permission.RECORD_AUDIO);

        List<String> toRequest = new ArrayList<>();
        for (String p : needed) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                toRequest.add(p);
            }
        }
        if (!toRequest.isEmpty()) {
            ActivityCompat.requestPermissions(this,
                    toRequest.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        // 权限结果不影响 WebView 加载；用户可在系统设置里后续授权
    }

    /** 网页只在登录成功、退出登录和切换会话时调用，不在 JS 中执行网络请求。 */
    private final class NativeBridge {
        @JavascriptInterface
        public void startMessageSync(String token, String userId) {
            if (token == null || token.isEmpty() || userId == null || userId.isEmpty()) return;
            MessageSyncService.saveSession(MainActivity.this, token, userId);
            MessageSyncService.start(MainActivity.this);
        }

        @JavascriptInterface
        public void stopMessageSync() {
            MessageSyncService.stop(MainActivity.this);
        }

        @JavascriptInterface
        public void setActiveConversationName(String name) {
            MessageSyncService.setActiveConversationName(MainActivity.this, name);
        }

        @JavascriptInterface
        public void setActiveConversation(String conversation) {
            MessageSyncService.setActiveConversation(MainActivity.this, conversation);
        }
    }

    private void dispatchPendingConversation() {
        if (pendingConversation.isEmpty() || webView == null) return;
        String conversation = pendingConversation;
        String conversationName = pendingConversationName;
        pendingConversation = "";
        pendingConversationName = "";
        String script = "window.dispatchEvent(new CustomEvent('sysbin-open-conversation',{detail:"
                + JSONObject.quote(conversation) + "}));";
        webView.evaluateJavascript(script, null);
        // 旧版线上网页没有事件监听时，按会话名称点击列表项作为回退。
        sessionHandler.postDelayed(() -> openConversationFallback(conversationName, 0), 500);
    }

    private void openConversationFallback(String name, int attempt) {
        if (name == null || name.isEmpty() || webView == null) return;
        String script = "(function(){var target=" + JSONObject.quote(name) + ";"
                + "var app=document.getElementById('app'),heading=document.getElementById('chatName');"
                + "if(!app||!heading)return false;"
                + "if(app.classList.contains('chat-open')&&heading.textContent===target)return true;"
                + "if(app.classList.contains('chat-open'))document.getElementById('backBtn').click();"
                + "var tab=document.querySelector('.rail-btn[data-view=\"chats\"]');if(tab)tab.click();"
                + "var search=document.getElementById('listSearch');"
                + "if(search&&search.value){search.value='';search.dispatchEvent(new Event('input',{bubbles:true}));}"
                + "var items=document.querySelectorAll('#convList .list-item');"
                + "for(var i=0;i<items.length;i++){var n=items[i].querySelector('.item-name');"
                + "if(n&&(n.textContent===target||n.textContent.indexOf(target+' (')===0)){items[i].click();return true;}}"
                + "return false;})();";
        webView.evaluateJavascript(script, result -> {
            if (!"true".equals(result) && attempt < 20) {
                sessionHandler.postDelayed(() -> openConversationFallback(name, attempt + 1), 500);
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String conversation = intent.getStringExtra("conversation");
        if (conversation != null && !conversation.isEmpty()) {
            pendingConversation = conversation;
            pendingConversationName = intent.getStringExtra("conversationName");
            if (pendingConversationName == null) pendingConversationName = "";
            dispatchPendingConversation();
        }
    }

    // 返回键：先让 WebView 回退历史，到底部再退出
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && webView.canGoBack()) {
            webView.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onPause() {
        MessageSyncService.setVisible(this, false);
        super.onPause();
        webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        MessageSyncService.setVisible(this, true);
        MessageSyncService.start(this);
        webView.onResume();
        dispatchPendingConversation();
    }

    @Override
    protected void onDestroy() {
        sessionHandler.removeCallbacksAndMessages(null);
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}
