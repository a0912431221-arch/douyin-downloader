# Android 0.1.2：修复页面根本不请求详情接口

用户提供 0.1.1 诊断日志，关键事实：

```
page-started / page-finished 正常
inject-started "hooked"       注入成功
snapshot videos=1 src=- w=0 h=0 scripts=9 signal=content
deadline details=0
```

说明：页面能打开、脚本也能注入，但 **详情接口一次都没被请求**，视频元素也没有拿到源，且没有安全验证页。问题不是验证拦截，而是页面脚本没有走到取数/播放那一步。

0.1.2 的对应改动：

- 用 `androidx.webkit` 的 **document-start 脚本注入**，在页面自己的脚本运行之前就装好 fetch/XHR 钩子，不再依靠 `onPageStarted` 的时机。
- 页面不再设成 `INVISIBLE`，而是放在应用内容层之后、alpha 0.01，保持"可见"的布局状态，避免被页面当成隐藏标签页而推迟取数。
- 2.5 秒和 6 秒各做一次轻推：`video.play()`、派发 `visibilitychange`/`resize`。
- 诊断信息新增资源列表（`aweme/detail`、`.mp4`、`m3u8`、`.mpd`）和 `document.visibilityState`，下次能直接判断页面到底请求了什么。

安装包：`douyin-downloader-android-0.1.2.apk`（3,226,803 字节，SHA256 `1BC71179B6792A3050E799F71797856C331BDC201B44370CE9273AF5104E12F8`，versionCode 3，可覆盖 0.1.0/0.1.1）。

自动化验证：17 项单元测试通过，lint 0 错误 8 警告。真机待验证；若仍失败，请再复制一次诊断信息。
