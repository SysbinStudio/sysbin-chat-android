# Sysbin 轻聊 · Android 版

基于 WebView 的安卓客户端，直接加载线上聊天室 <https://chat.sysbin.top>，复用 Web 版全部功能（好友、群聊、私聊、头像、文件、@、撤回、收藏等）。

## 下载安装

1. 打开本仓库的 **Actions** 标签页
2. 点击任意一次成功的构建（绿色 ✅）
3. 拉到页面底部 **Artifacts** 区域，下载 `SysbinChat-APK`
4. 下载后在手机上打开 APK 安装（需允许「安装未知来源应用」）

> 触发新构建：在 **Actions** 页选择 **Build Android APK** → **Run workflow**。

## 功能特性

- 全屏 WebView，沉浸式状态栏，适配刘海屏
- 支持 `<input type="file">` 文件上传（头像、图片、视频、任意文件）
- 支持相机拍照上传
- 语音消息录音权限
- 返回键回退网页历史
- 外部链接自动跳转系统浏览器
- 桌面版 viewport，界面与 PC 端一致

## 本地编译

需要 JDK 17 + Android SDK（API 35）：

```bash
./gradlew assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

## 技术栈

- Kotlin/Java + AndroidX
- Gradle 8.9 + Android Gradle Plugin 8.6.1
- compileSdk 35 / minSdk 21（Android 5.0+）

后端依然是 PHP + JSON，仓库见 SysbinStudio 的其他项目。
