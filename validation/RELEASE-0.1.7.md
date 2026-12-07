# Android 0.1.3：拿到 Service Worker 里那份详情数据

0.1.2 诊断的关键一行：

```
resources 1 https://www.douyin.com/aweme/v1/web/aweme/detail/?device_platform=webapp&aid=6383&channel=channel_pc_web&aweme_id=770800…
deadline details=0
```

页面确实请求了详情接口，但 `shouldInterceptRequest` 与 window 钩子都没看到它——请求来自 **Service Worker**，这两条路径都会绕过。

0.1.3 增加两条专门对付这种情况的路径：

1. **从页面内重取同一 URL**：从 `performance` 里拿到页面自己发出的、带签名的详情地址，在页面上下文用 `fetch(url, {credentials:'include'})` 再取一次；成功则把响应文本通过 JS 桥交给画质选择器。若失败再从 CacheStorage 里找同一 URL 的响应。
2. **ServiceWorkerControllerCompat 拦截**：为 Service Worker 发出的详情请求也注册拦截器，能读到就自己重取并解析。

另外把资源 URL 的日志长度从 120 字放宽到 400 字，便于确认完整参数。

安装包：`douyin-downloader-android-0.1.3.apk`（3,229,523 字节，SHA256 `4A12D7FE0A4DAF75AB32C4009A49E78A488B80F1BC8F0B54CFC6E16CEA7D3593`，versionCode 4，可覆盖安装）。

参考软件说明：你发来的「龙猫工具大师」6.2.0 是把短链发给自己的服务器 `api-tool.xiaoxiaobite.com` 解析，属于服务端方案；我们做的是本地 App，无法照搬，只能继续在 WebView 里把数据取出来。

自动化验证：17 项单元测试通过，lint 0 错误 9 警告。真机待验证。
