# 2026-12-06 当前验证结果

- 最新源码有 8 项核心行为测试通过。新增短链解析与 modal_id 优先级行为有先红后绿记录，防止下载切换后的推荐视频。
- 生产 `resolveVideo` 通过真实网络将用户短链 `https://v.douyin.com/MTDzuLeelE0/` 解析为 PC 视频页 `https://www.douyin.com/video/7708004713992434027`，见 `resolver-result.json`。
- 主任务通过浏览器已下载该视频 MP4，14,551,467 字节，SHA256 `4627ec24c6effd48923a8e0fce3a6498ffa7438b98dce499042502c571dd9b11`，见 `user-link-result.json`。这是浏览器下载，不能等同 Windows 软件联调成功。
- 将上述真实 MP4 经本地 HTTP 回放，通过生产 `saveVideo` 保存后字节数和 SHA256 完全一致，见 `replay-save-result.json`。此项仅验证生产保存路径，不是重新解析抖音或 GUI E2E。
- 最新 Windows x64 目录构建成功，已更新 ZIP。明确指定工作区 `--user-data-dir`、应用日志及 Chromium 日志后，原生进程依然立即以 `0x80000003` 退出，所有日志与成功窗口报告均未生成，见 `native-smoke/result.json`。说明退出发生在可观察的应用 JS 日志前；原生环境初始化限制仍只是待确认推断。
- Windows 界面的真实点击、预览与下载全流程尚未通过。生产代码保留沙箱与上下文隔离。当前只支持可见视频元素的 HTTPS 地址，不支持 `blob:` 媒体流。未承诺无水印。

## 首次尝试的历史记录（以下不是最新验证状态）

- 源码：`node --check app/main.cjs`、`node --check app/core.cjs` 通过。
- 核心行为：`node --test tests/core.test.cjs` 共 5 项通过，覆盖完整分享内容识别、伪装域名拒绝、完整 MP4 写入、HTML/206 错误拒绝、取消及临时文件清理、既有临时文件保护。前 4 项在首次实现后建立；第 5 项先失败，修复了 `.part` 名称冲突可能删除已有文件的问题后通过。
- 构建：Electron 45.6.1 / electron-builder 26.18.0 Windows x64 目录打包成功，生成 `dist/win-unpacked/DouyinDownloader.exe` 及配套运行库。已压缩为 `dist/douyin-downloader-windows-x64.zip`。
- 单文件打包：NSIS `makensis.exe` 启动报 `spawn UNKNOWN`，单文件 EXE 未生成。当前提供 ZIP 目录版。
- 原生启动：执行环境中窗口进程立即退出。父任务记录了 `0x80000003` 退出码；使用原始 Electron 进行网络探测（含仅用于诊断的 `--no-sandbox`）亦未生成探测结果。生产代码未禁用沙箱。
- 真实网络：`curl -I -L https://v.douyin.com/V4tUf6FJHhs/` 可解析为视频 ID `7708565670058129913`。iPhone UA 获取对应 `iesdouyin.com/share/video/…` 页面成功，返回 `_ROUTER_DATA`，但仅含页面上下文和 itemId，无可下载的 `play_addr`。响应保存在 `mobile-page.html`，请求头结果保存在 `network-headers.txt`。
- 真实视频下载：尚未完成；没有已验证从抖音下载成功的 MP4。下一步必须在可正常启动原生 Electron 的 Windows 桌面验证，并处理页面使用 `blob:` 媒体流时的识别策略。目前仅从实际可见 video 元素读取明确的 HTTPS 地址，避免自动下载网络中首个可能为推荐或广告的视频。

未调用第三方解析服务。未承诺无水印。

## 启动重试补充（2026-12-06）

本次再次复现下载器启动前退出（0x80000003）。对照启动原始 Electron 与此前的局域听桌面客户端，均得到同一退出码；Electron 的 Node 模式可运行并报告 v24.23.0。禁用 GPU 的诊断启动仍失败，stderr 无输出。桌面控制接口报告 `Managed execution requires a usable CODEX_CLI_PATH`，未取得桌面窗口。证据：`retry-smoke/result.json`。

这些结果指向当前执行环境的原生 GUI 启动链路，但尚未确认根因，不代表已修复软件。核心行为 8/8 测试再次通过，`node --check app/main.cjs` 通过。本次没有修改应用代码或重新构建旧安装包。

可从正常 Windows 桌面双击项目目录的 `diagnose-startup.cmd`。该脚本只进行窗口加载检查，最多等待 20 秒，把结果写入独立的 `validation/manual-startup/<时间>/result.json`；不会下载视频，也不会结束其他程序。窗口加载成功后测试程序会自动退出，之后可双击 `dist/win-unpacked/DouyinDownloader.exe` 正常使用。只有实际下载得到完整文件后才能确认下载全流程。

正常桌面启动已通过：用户双击诊断入口后，validation/manual-startup/20261206-211829-391/result.json 显示 loaded=true、exitCode=0，startup.jsonl 确认 packaged=true 与 main-window-loaded。检查完成自动退出属于预期行为。此前崩溃仅在受管执行环境复现；真实 GUI 视频下载仍待验证。

## 0.1.1 解析等待修复

用户报告一直停在“正在解析分享链接”，没有预览窗口。新版改为优先 Node 请求，失败再使用 Electron 会话请求；每条解析路径最多 8 秒，以显式 Promise 超时结算，防止底层忽略 AbortSignal 时无限等待。取消立即结算，迟到响应不能创建预览或覆盖新任务状态。新增安全阶段日志及版本标记，预览创建异常会恢复界面。

新增回归先红后绿，当前 13/13 通过。生产新版解析器经真实网络解析两个已有短链，用时 233 ms / 257 ms，见 resolver-fix-0.1.1.json。这不等同于已验证打包界面的视频下载流程。

新版打包目录为 dist/fix-0.1.1/win-unpacked；正常桌面运行项目根目录 start-downloader.cmd。旧版保留，不能继续从旧的 dist/win-unpacked 启动验证本次修复。

## 用户确认及 0.1.2 变更范围

用户已确认 0.1.1 能成功下载视频，该结果与此前仅源码/接口验证区分记录。

0.1.2 的目标：下载默认后台加载，只有用户点击预览才显示窗口；需要验证时只在主窗口提示，不自动抢焦点。默认从目标 ID 匹配的结构化视频元数据中，按可识别分辨率与同分辨率码率选择最高可用档位，直接保存，不做二次压缩。不能把网页当前流或平台播放版本称作作者上传前的原始文件。保留用户明确选择的当前播放兼容模式，不静默降级。

页面研究发现示例当前播放元素为 540×960，SSR 的 videoDetail 可能为空，因此要同时监听目标详情接口元数据。此研究不证明最高画质接口已经在新版桌面实测通过。

0.1.2 最终源码验证：22 项测试通过，覆盖原有短链解析/保存以及最高分辨率与码率选择、目标 ID 隔离、camel/snake 数据格式、URI/RSC 数据、隐藏预览/手动显示/关闭隐藏、详情元数据迟到清理和取消初始化。所有新增主进程模块语法检查通过。界面画质选项到 IPC 参数传递及 DOM ID 契约已检查。打包使用 dist/fix-0.1.2/win-unpacked；start-downloader.cmd 已更新。新版实际最高画质下载与窗口不抢焦点仍需正常桌面实测，不能把这些自动化验证视作全流程成功。

## 0.1.2 实际回归报告

用户报告仍停在识别画质，截图主状态还显示正在解析分享链接。实际 startup.jsonl 显示短链已在 167 ms 完成解析，随后进入 preview-opening，2 秒后 metadata-observer-unavailable；未记录正常页面加载阶段。这表明 0.1.2 的元数据监听初始化在实际环境回归，之前的单元测试没有证明该桌面链路可用。

0.1.3 将移除 CDP 依赖的初始化等待，采用预览页面预加载脚本读取允许的目标详情响应；保留沙箱、隔离与用户手动预览。画质读取使用独立截止时间并显示真实阶段，不静默降级。该更改仍需实际桌面验证。

0.1.3 源码回归：24/24 通过。移除生产代码所有 CDP/debugger 调用；沙箱预加载观察详情 fetch/XHR，主进程校验发送窗口、主 frame 与当前目标 ID。修复导航等待初始化，页面读取最多 4 秒、画质获取最多 20 秒，及时更新状态且不静默降级。真实桌面新包待测。

## 0.1.3 真实 Windows 下载已通过

通过正常桌面启动新版并在实际主窗口粘贴用户短链 MTDzuLeelE0，点击“解析并下载”。主状态正常从解析切换为后台读取，预览未自动显示。约 16 秒后主窗口显示下载完成、100%，画质显示 1080×1920 · 5.95 Mbps。

实际保存文件 14,551,467 字节，SHA256 4627ec24c6effd48923a8e0fce3a6498ffa7438b98dce499042502c571dd9b11；读取 MP4 tkhd 视频轨确认 1080×1920（另一个音轨尺寸为0）。打包源码与当前 app 逐文件一致。证据：gui-download-0.1.3.json。此结果验证本条视频的真实后台最高已识别档位下载，不是仅接口回放；不代表每条视频都能获取作者上传前原文件。

## 0.1.4 批量队列与安卓版 0.1.0（2026-12-07）

Windows 0.1.4 新增批量队列、逐条失败/取消状态、失败重试、移除等待项、持久化下载历史。

- 自动化测试 39/39 通过（新增多链接解析、队列状态机、历史持久化、主进程队列接线与渲染层队列行）。
- 打包输出 `dist/fix-0.1.4/win-unpacked`，`app.asar` 与当前 `app/` 逐文件一致；ZIP `dist/douyin-downloader-windows-x64-0.1.4.zip`，SHA256 `1D3E2FEB6C821AB59FA406E82133980BF97EF5D14E5601A680E4D029EA0EB9E1`。
- 打包程序在本受管 shell 中仍提前退出（退出码 9），未取得窗口，因此本版 GUI 真实下载未验证；0.1.3 的真实窗口下载记录仍是最近一次 GUI 证据。需要正常桌面复核：多条按顺序下载、失败重试、取消清空队列、最近下载可打开。

安卓版 0.1.0 为新建原生 Java 工程（AGP 8.7.3、compileSdk 35、minSdk 29），不依赖第三方解析服务。

- JUnit 15/15 通过（链接解析、画质选择与目标 ID 隔离、历史持久化、队列顺序/失败隔离/重试/取消、文件名与 MP4 头校验）。
- lint 0 错误 4 警告；APK 通过 v2 签名校验，`dist/douyin-downloader-android-0.1.0.apk`，SHA256 `D78F9334AD3C6B68B00BB2FEEF25540BA9FBC912EFD816737385A416A53D24A8`。
- 构建环境 `adb devices` 无连接设备：真机安装、真实下载、前台服务与后台行为均未验证。
- 画质元数据通过隐藏 WebView 的 fetch/XHR 钩子获取，再在 Java 侧按目标 ID 过滤；WebView 现在插入到应用内容层之后，不会截获触摸。这仍是本版最大的未验证风险点。


## Android 0.1.2 诊断与 0.1.3 修复（2026-12-07）

0.1.2 诊断显示 `resources 1 .../aweme/v1/web/aweme/detail/?device_platform=webapp&aid=6383...`，但 `details=0`：页面发出了详情请求，`shouldInterceptRequest` 与 window 钩子都没看到，说明请求由 Service Worker 发出。

0.1.3 增加两条路径（尚未真机验证）：

- 从 `performance` 取页面自己发出的带签名详情 URL，在页面上下文用 `fetch(url,{credentials:'include'})` 重取，经 JS 桥返回；失败时从 CacheStorage 匹配同一 URL。
- 通过 `ServiceWorkerControllerCompat` 为 Service Worker 的详情请求注册拦截器，能读到就自行重取解析。
- 资源 URL 日志放宽到 400 字。

构建验证：17 项 JUnit 测试通过；lint 0 错误 9 警告；APK v2 签名，3,229,523 字节，SHA256 `4A12D7FE0A4DAF75AB32C4009A49E78A488B80F1BC8F0B54CFC6E16CEA7D3593`。

参考软件：微信收到的「龙猫工具大师」6.2.0（com.appdream.android.douyina）为 React Native 应用，把短链交给自有服务器 `api-tool.xiaoxiaobite.com` 解析，属服务端方案，本地 App 无法照搬。

## Android 0.1.1 真机诊断与 0.1.2 修复（2026-12-07）

用户提供 0.1.1 诊断日志：页面开始/结束正常，注入结果为 hooked，快照 `videos=1 src=- w=0 h=0 scripts=9 signal=content`，25 秒后 `details=0`。结论：页面能打开、脚本能注入，但详情接口从未被请求，视频元素也没有源，且不是安全验证页——页面脚本没有走到取数/播放阶段。

0.1.2 的改动（尚未真机验证）：

- 引入 `androidx.webkit` 的 document-start 脚本注入，在页面脚本之前安装 fetch/XHR 钩子（原方案依赖 onPageStarted 时机）。
- 页面改为放在内容层之后、alpha 0.01 的“可见”布局状态，避免被当成隐藏标签页而推迟取数；2.5s/6s 各做一次播放与 visibility 轻推。
- 诊断新增资源列表（aweme/detail、mp4、m3u8、mpd）与 document.visibilityState。

构建验证：17 项 JUnit 测试通过；lint 0 错误 8 警告；APK v2 签名，3,226,803 字节，SHA256 `1BC71179B6792A3050E799F71797856C331BDC201B44370CE9273AF5104E12F8`。真机待验证。

## Android 0.1.0 真机失败与 0.1.1 修复（2026-12-07）

用户在手机上安装 0.1.0 后，两种模式均失败：最高画质提示“20 秒内未获取到带分辨率的画质档位”，兼容模式提示“20 秒内未识别到可下载视频”。同一短链在 Windows 端正常，说明链接与解析逻辑本身没问题，问题在安卓端获取页面数据的路径。

0.1.1 的改动（尚未真机验证）：

- 在 `shouldInterceptRequest` 中拦截 `/aweme/detail` 请求，复制页面自身的请求头与 Cookie 重新获取响应，交给 Java 侧画质选择器，同时把响应回给页面；不再依赖注入脚本的时机。
- 启用 CookieManager（含第三方 Cookie），继续使用与 Windows 一致的桌面 Chrome UA。
- 页面保持不可见挂载；点击“预览页面”可全屏显示以手动完成验证或确认播放，预览期间截止时间延长。
- 诊断信息记录页面开始/结束、注入结果、详情接口命中、快照摘要与验证信号，可一键复制。
- 兼容模式不再要求先拿到分辨率，只要有 https 视频地址即可下载并标注“分辨率未知”。

构建验证：17 项 JUnit 测试通过；lint 0 错误 6 警告；APK v2 签名，187,266 字节，SHA256 `CF2518AAD55527C48A36A8CDA31069A4BB99DD71A14F5E064047352FF3A6BC6F`。真机待验证。


## 后续待验证

1. Windows 正常桌面：一次粘贴 2–3 条链接，确认按顺序下载、失败项重试、取消清空队列、最近下载可打开文件所在文件夹。
2. 安卓手机（用户一加 / ColorOS / Android 16）：安装 0.1.1，粘贴同一示例短链，确认“最高可用画质”能取到带分辨率的档位并保存到 `下载/抖音下载`；再测兼容模式与锁屏/切后台后的前台服务表现。若仍失败，复制“诊断信息”日志反馈。
