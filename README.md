# 抖音下载器 · Windows 0.1.4 · Android 0.1.3

[公开源码](https://github.com/a0912431221-arch/douyin-downloader) · [全部发布](https://github.com/a0912431221-arch/douyin-downloader/releases)

同一套解析与画质选择规则的两个客户端：Windows 桌面版（Electron）和安卓 App（原生 Java）。粘贴抖音分享内容即可解析、选择最高可用画质并保存，不做二次压缩。

## 下载

- Windows：[douyin-downloader-windows-x64-0.1.4.zip](https://github.com/a0912431221-arch/douyin-downloader/releases/download/v0.1.4/douyin-downloader-windows-x64-0.1.4.zip)（解压后运行 `DouyinDownloader.exe`）
- Android：[douyin-downloader-android-0.1.3.apk](https://github.com/a0912431221-arch/douyin-downloader/releases/download/v0.1.7/douyin-downloader-android-0.1.3.apk)（调试证书签名，最低 Android 10，可覆盖 0.1.0/0.1.1）

安卓 0.1.3 改动：在 document-start 注入之外，新增“页面内重取签名详情 URL + CacheStorage 回退”和 Service Worker 拦截。上一版诊断显示详情请求来自 Service Worker，绕过了原有两条路径。



## Windows 版

双击 `start-downloader.cmd`，启动 `dist/fix-0.1.4/win-unpacked/DouyinDownloader.exe`（该目录的配套文件必须一起保留）。

- 一次可粘贴最多 20 条分享链接，按顺序逐条下载；重复链接自动跳过。
- 每条独立显示状态；失败的可以单独“重试”，等待中的可以“移除”，不用重新粘贴。
- “取消”停止当前下载并取消其余等待中的链接。
- “最近下载”记录已保存的文件，可直接打开所在文件夹。
- 默认“最高可用画质”：只采用与目标视频 ID 匹配、且带可识别分辨率的档位，同分辨率优先较高码率；无法确认时明确失败，不会静默降级。
- 兼容模式只保存当前播放版本；预览窗口默认隐藏，只有点击“预览 / 手动验证”才显示。

构建：`build.ps1`（可用 `-OutDir`、`-Archive` 指定输出），产物已含 Electron 运行环境，用户无需安装 Node.js。

## 安卓版

安装 `dist/douyin-downloader-android-0.1.3.apk`（调试证书签名，后续版本需用同一证书才能覆盖安装）。

1. 打开 App，粘贴抖音分享内容（每行一条，最多 20 条），或从抖音“分享”直接发送到本应用。
2. 选择“最高可用画质”或“当前播放画质”，点击“解析并下载”。
3. App 在后台加载目标视频页读取画质档位，随后由前台服务下载到 `下载/抖音下载`，通知栏显示进度。
4. 完成后可在“最近下载”里直接打开文件；失败条目可重试。

最低支持 Android 10（API 29），目标 API 35。应用不需要存储权限，视频通过 MediaStore 写入公共“下载”目录。

构建：`build-android.ps1`，加 `-Tests` 运行单元测试，加 `-Lint` 运行 lint。

## 共同限制

- 只支持公开单条视频；图集、直播、私密、付费内容不在范围。平台页面变化可能导致解析失败。
- “最高可用画质”指平台元数据提供且可识别的档位，不是作者上传前的原始文件；不承诺无水印。
- 需要登录或验证时，由用户自行完成，程序不代替验证。
- Windows 程序未做代码签名；安卓包使用调试证书，不能上架应用商店。
- 不调用第三方解析服务，不读取系统浏览器密码或 Cookie。

## 验证与开发

真实下载、构建成功和单元测试分别记录，互不替代。明细见 `validation/RESULTS.md` 与 `validation/*.json`。

- Windows 0.1.4：39 项自动化测试通过；打包后的 `app.asar` 与当前源码逐文件比对一致（`tools/verify-package.cjs`）。本次构建的 GUI 实际下载未验证；最新的真实窗口下载证据仍是 0.1.3。
- Android 0.1.3：17 项 JUnit 测试通过；lint 0 错误 9 警告；APK 通过 v2 签名校验。真机安装、实际下载与后台行为尚未验证（构建环境未连接安卓设备）；0.1.0 两个模式均超时，0.1.1 诊断显示页面未取到详情，0.1.2 定位到请求来自 Service Worker，0.1.3 增加页面内重取与 SW 拦截。
- 两个平台都建议先用一条短视频确认文件可播放，再批量使用。
