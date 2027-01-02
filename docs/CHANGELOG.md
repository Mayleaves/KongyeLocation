# Changelog

All notable changes to VirtualApp are documented in this file.

---

## 空叶定位 v1.0.31 — 2027-01-03

### 改进与修复

- **更快的 Shizuku 点击**：减少每次点击的额外等待，保留目标识别和遮挡检查；输入异常时停止，不补点或自动重新开始。
- **悬浮窗外观配色**：可在连点器设置中预览并保存跟随应用、浅色或深色样式，以及暖橙、湖蓝、薄荷绿、柔紫配色。
- **执行方式切换过渡**：无障碍与 Shizuku 切换时增加页面交接动画，避免界面突然跳变和过渡中重复操作。
- **实际点位参数更清楚**：区分全局默认和各点独立参数；可明确选择把参数应用到全部点，不再误以为全局修改已覆盖独立设置。
- **快速暂停与输入保护**：保持按下暂停立即停止后续调度；输入异常或超时不会自动重试，也不会与上一输入重叠。
- **发布流程**：新建发布草稿暂时不可见时自动等待重查，避免刚创建成功就过早报错。

### 安装与已知限制

- 已安装正式版时直接覆盖升级，不要先卸载，以免丢失分身数据；调试版仍独立安装。
- `1ms` 是配置值，不是固定点击频率。实际速度受手机、执行方式和目标应用影响；已有方案的独立点位参数保持不变。
- 部分 x86_64 模拟器的分身启动兼容问题仍未解决；本次不修改分身引擎或后台保活策略。

---

## 空叶定位 v1.0.30 — 2027-01-02

### 新功能

- **多点连点器**：在设置中启用后，可添加最多 32 个点击点并按编号循环点击；显示控制后仍需手动开始。
- **点位设置与方案**：在悬浮窗口分别设置按压时长、间隔和偏移，直接加载、保存、更新或另存方案。
- **可选 Shizuku**：支持切换执行方式；需启动 Shizuku、授权本应用并允许悬浮窗。
- **内置图标编辑**：支持图案、纯色、文字和数字图标，保留自选图片与恢复原图。

### 优化与修复

- **精简悬浮控制**：靠边入口改为完整圆角胶囊，面板改用窄竖向图标栏，不再显示点击计数。
- **点位与暂停操作**：收起面板后点位仍可见、可拖动，创建和删除带过渡；按下暂停立即停止后续调度，松手不再启动。
- **更短的默认间隔**：新配置默认按压和完成后间隔均为 1ms，可自行调慢；已有方案和点位参数保持不变。
- **悬浮恢复**：修复闪烁、点击无响应及键盘出现时控制消失的问题；关闭后从空叶定位重新打开目标即可恢复。
- **底部菜单与系统栏**：调整面板透明度、关闭过渡与贴边布局，改善键盘遮挡，并扩大主页三点菜单的触摸区域。
- **开屏与更新反馈**：品牌开屏默认开启，可在设置中关闭；完善启动、主题和更新提示的过渡，检查更新失败可重试。
- **权限操作提示**：区分未授权和已授权待连接，提供清楚的系统入口；收到桌面确认后才提示快捷方式添加成功。

### 安装与已知限制

- 已安装正式版时，可使用本页 APK 直接覆盖升级，保留已有分身和数据；不要先卸载正式版。调试版仍独立安装。
- 最短间隔不等于固定点击频率，实际速度受手机和目标应用影响；离开目标、锁屏或授权不可用时会暂停。
- 部分 x86_64 模拟器的分身启动兼容问题仍存在；本次未调整分身引擎或后台保活策略。

---

## 空叶定位 v1.0.29 — 2026-12-31

### 新功能

- **分身命名**：长按卡片可修改名称或恢复原名；分身编号默认隐藏，勾选后才显示。
- **自定义图标**：可选择图片并自动居中裁剪，也可恢复原图，不自动叠加分身编号。
- **手机桌面入口**：每个分身可单独添加快捷方式，改名或换图后会尝试更新已有入口。

### 改进

- **快捷方式权限提示**：提供本应用的系统设置入口，收到桌面确认后才提示添加成功。
- **显示设置备份**：名称和编号选择随本地或 WebDAV 备份保存；自定义图片目前仅保存在本机。
- **调试版并存**：调试包与正式版独立安装和保存数据，不再要求覆盖或卸载正式版。

### 安装与已知限制

- 已安装正式版时，可使用本页 APK 直接覆盖升级，保留已有分身和数据；不要先卸载正式版。
- 部分手机需在本应用的「权限」或「其他权限」中允许桌面快捷方式；调试版与正式版分别授权。
- 本次未调整后台保活策略，也未修复部分 x86_64 模拟器的分身启动兼容问题。

---

## 空叶定位 v1.0.28 — 2026-12-22

本次发布汇总 v1.0.13 至 v1.0.28 的改动。

- 修复部分设备上企业微信分身因日志目录不可写而启动闪退的问题。启动超时会显示提示，选择企业时优先留在当前分身。
- 长按企业微信卡片可管理麦克风、相机和悬浮窗权限，也可选择开启会议画中画。在系统权限列表中查找「#空叶定位」。
- 静音与解除静音操作增加等待提示。若 3 秒后会议按钮仍未更新，提示检查会议状态。
- 修复 Android 17 上共享授权和切换窗口时的闪退。单应用共享切到所选应用时，提前向后台会议传递授权结果，避免返回会议后重复处理。整屏共享沿用系统回调。
- 共享授权后暂停当前会议页面的自动画中画，减少透明浮窗。前台结束独立会议时，尝试返回仍在运行的原分身页面。
- 开启「后台常驻防掉线」后自动复查系统电池优化设置，更新「已保活」状态。

---

## 空叶定位 v1.0.12 — 2026-12-20

- 启动准备移到后台，移除固定等待及重复的进程查询。启动失败时退出加载页并显示提示。
- 连续打开图片、文档或分享时保留新的页面参数，减少页面切换时重复查询最近任务。
- 为同名附件各自分配临时副本，写入完成后再提供只读预览，避免读到其他文件或写入不完整的内容。
- 修正音频焦点与麦克风调用中的包名参数位置，保留系统权限判断和用户静音设置。
- 在一加 Android 16 手机上，用户确认企业微信同事头像、聊天图片放大和原有 ZIP 附件预览恢复正常。会议共享画面与解除静音仍待会中验证。

---

## 空叶定位 v1.0.11 — 2026-12-20

- 发布图片到相册时核对媒体库更新结果，重试不复用未发布的旧记录。
- 首次拒绝通知后不再在冷启动或请求定位时重复提示，保留设置页手动入口。
- 检查更新失败时也可打开更新历史，补齐设置列表的分隔线。
- 首页失去焦点和启动动画播放期间暂停背景动画，减少重复绘制。

## 空叶定位 v1.0.10 — 2026-12-18

- 在喜鹊儿卡片菜单中加入「课前定位检查」。使用虚拟位置冷启动时也会提醒。
- 在前台检查手机新定位并显示估算精度，忽略旧位置。用户确认后仅将当前喜鹊儿切回真实位置并重新打开。
- 可在进课堂前开启本机诊断。真实模式不再记录之前的选点。检查不发起签到，不改变学校的签到规则。

## 空叶定位 v1.0.9 — 2026-12-15

- 修复显式保存图片后仍留在私有虚拟 DCIM、无法被系统相册访问的问题：只对主动扫描的 DCIM/Pictures/Movies 中图片和视频创建系统 MediaStore 副本，保留原文件，扫描回调返回可访问的媒体 URI。
- 保留原生非媒体、缓存、隐藏目录及其他路径的扫描行为；重复扫描同一版本文件复用媒体记录，失败时清理未发布记录。
- 兼容 Android 16 的双参数服务解绑回执以及后续 binding-token 形式，不再无条件读取已移除的 doRebind 参数。
- 修复企业微信点击已下载的 ZIP 后预览页立即关闭的问题。仅将企业微信已声明可分享的外部文件目录对应到当前空间，保留原文件及系统只读授权。
- 分享接收自检只接受指定组件的测试请求。旧版自检组件也不再接管普通文件的打开和分享。
- 已在一加上验证原 ZIP 可用系统文件管理预览。内嵌会议共享画面和麦克风按钮仍待会中验证。

---

## 空叶定位 v1.0.8 — 2026-12-11

- 首次进入主页、关闭首次使用提示后请求照片与视频访问，随后才显示通知授权；Android 13 及以上使用分项媒体权限，Android 14 及以上支持选定照片，旧版使用存储读取权限。
- 已获任一媒体访问范围则保留原选择、不重复询问；拒绝仍可继续使用，后续启动不自动重复请求。
- 设置新增“照片和视频”，实时读取全部、部分或未允许状态，支持重新授权与打开系统权限设置。
- 一加用户确认系统授予空叶照片和视频权限后，企业微信相册恢复；无需更改媒体读取或改写系统拒绝结果。

---

## 空叶定位 v1.0.7 — 2026-12-10

- 设置新增“喜鹊定位诊断”，默认关闭，手动开启后本地记录 24 小时，支持问题时间标记、TXT 导出与清空，最多保留约 2 MB。
- 记录本机权限、页面类名、选定坐标、教师页面坐标及 SDK 回调状态；不记录学生名单、聊天、账号令牌或签到请求，不自动启动定位或签到。
- 多进程日志加锁写入，异步有界队列，停止后保留已有记录，清空同时停止记录。
- 教师端只读核验：当前页面百度坐标与选点转换后的结果相差约 0.7 米；未验证服务器采用的签到中心、距离门槛及学生定位，不能据此认定距离提示已解决。

---

## 空叶定位 v1.0.6 — 2026-12-10

- 补齐宿主 NEARBY_WIFI_DEVICES 声明。喜鹊的定位前置检查还包含此权限，缺失时会统一提示“请开启定位权限”，v1.0.5 的独立 SDK 成功未覆盖这一步。
- Android 13 及以上，启动声明该权限的空间应用时按需请求系统“附近设备”授权；未声明的应用不增加此请求。
- 拒绝授权仍可进入应用，并提示相关定位功能可能不可用；不把未授权状态伪装为已授权。
- 不自动发起定位或签到。
- 一加实机已验证系统授权弹窗；授权前附近 Wi-Fi 权限为拒绝，授权后喜鹊自身三项权限及组合检查通过。未点击签到或修改学生记录。

---

## 空叶定位 v1.0.5 — 2026-12-10

- 补齐 Activity 直接持有的百度 LocationClient 回调适配，修复喜鹊在选定虚拟位置时 SDK 持续返回定位依据不足的问题。
- 对已有选定坐标、SDK 返回 62 且城市信息缺失的情况，支持仅坐标结果；保留未知坐标系、权限不足及其他 SDK 错误，真实定位模式不改写结果。
- 页面适配只处理后续回调，不启动定位，也不重放缓存到签到逻辑。
- 补齐 GET_PERMISSIONS 返回的 requestedPermissionsFlags，依据宿主真实权限状态生成，未授权权限保持未授权。
- 一加实测独立 SDK 回调由 62 变为 161，选定坐标匹配与权限负例检查通过；未发起签到，未修改学生签到记录。

---

## 空叶定位 v1.0.4 — 2026-12-05

- 优化桌面图标跟随明暗主题的切换：Android 13 及以上使用一次批量更新，在应用前台完成替换，避免新旧入口分步启停。
- 桌面入口转交稳定的主页面任务，切换图标时不再关闭当前页面；保留旧入口名称并迁移旧版主任务，减少重复最近任务。
- 图标更新失败时保留待同步标记，后台兜底更新可在重新进入应用时取消。
- 小米真机实测正常切换后返回桌面不再出现新图标移入覆盖；极快返回时仍可能出现系统桌面自身的替换动画，保留图标跟随主题的行为。

---

## 空叶定位 v1.0.3 — 2026-12-04

- 修复新版 Android 中系统已授权，但空间内应用的兼容权限检查仍返回拒绝的问题；一加实测喜鹊的系统权限和兼容权限检查均通过。
- 适配 AppOps 的 AttributionSource/AttributionSourceState 身份链、设备相关权限查询及缓存服务绑定，将当前空间内应用的身份映射至宿主，并保留系统的真实返回类型和权限决定。
- 限定身份转换范围，无效包名、错误 UID 以及未授权权限继续由系统拒绝。
- 增加无界面的权限回归自检，不获取定位坐标或操作业务记录。
- 喜鹊页面和菜单经用户复测正常；未发起签到，未要求学生重新签到。

---

## 空叶定位 v1.0.2 — 2026-12-03

- 修复更新弹窗和更新历史直接显示 Markdown 标题、加粗标记的问题，统一说明排版并支持滚动查看长说明。
- 本机版本高于线上发行版时，显示本机版本对应的说明和日期。
- 分享及重新打开应用时优先复用同一空间内的已有主任务，减少最近任务中的重复卡片。
- 统一主界面与空间内应用的最近任务图标样式，并在任务标题中标明应用来源。
- 修复企业微信分享确认等透明窗口显示黑色背景的问题。
- 已在 Android 16、17 真机验证相关窗口、最近任务和更新说明；新增独立的透明窗口与分享任务自检场景。

---

## [Unreleased] — Android 11-16 (API 30-36) Comprehensive Compatibility

### Summary

Major compatibility overhaul addressing Android 11 through 16. Fixes critical crashes (EditText/IME ANR, directory creation failure), adds comprehensive Android 12-16 manifest attributes, foreground service compliance, broadcast receiver safety, and improved GMS/32-bit support.

### Added

- **Android 16 `ClientTransactionHandler` support** — Reflection-based delegation for `handleLaunchActivity`, `handleResumeActivity`, `handlePauseActivity`, `handleStartActivity`, `handleStopActivity`, `handleDestroyActivity` with Android 16's new parameter signatures
- **Android 16 `HCallbackStub` EXECUTE_TRANSACTION** — Handles both `getCallbacks()` (pre-16) and `getTransactionItems()` (Android 16) for `ClientTransaction` processing
- **Android 16 `HiddenApiBypass`** — 3-tier approach with LSPosed `hiddenapibypass:6.1` (Unsafe), meta-reflection, and VMRuntime fallback with caching
- **`BuildCompat` version helpers** — Added `isSv2()` (API 32), `isT()` (API 33), `isU()` (API 34), `isV()` (API 35), `isW()` (API 36) for version-gated compatibility checks
- **`POST_NOTIFICATIONS` permission** — Required for Android 13+ notification runtime permission
- **Foreground service type permissions** — `FOREGROUND_SERVICE_CAMERA`, `FOREGROUND_SERVICE_LOCATION`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `FOREGROUND_SERVICE_PHONE_CALL`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION` for Android 14+ per-type requirements
- **`CmdReceiver` `gms` command** — Install Google Mobile Services from host device via ADB: `am broadcast -n ... --es cmd gms`
- **x86_64 ABI support** — Native libraries now built for `arm64-v8a`, `armeabi-v7a`, and `x86_64` (emulator support)

### Changed

- **`AutoFillManagerStub`** — Complete rewrite using `SafeAutofillSessionProxy`:
  - Intercepts `startSession`/`updateOrRestartSession` without calling through to system_server
  - Finds `IResultReceiver` argument and signals `NO_SESSION` (Integer.MIN_VALUE) to prevent 5-second `SyncResultReceiver` timeout
  - Returns safe default values for different method return types
  - **Root cause:** System_server rejects autofill sessions because host UID doesn't match virtual app's `ComponentName` → `SecurityException` → `IResultReceiver` never called → `SyncResultReceiver.getIntResult()` blocks main thread 5 seconds → ANR
- **`VEnvironment.getVirtualPrivateStorageDir()`** — 3-tier fallback for scoped storage:
  1. Traditional path: `/storage/emulated/0/Android/data/<host>/virtual/<userId>` 
  2. Fallback: `getExternalFilesDir(null)` → `/storage/emulated/0/Android/data/<host>/files/virtual/<userId>`
  3. Last resort: `getFilesDir()` → internal storage
- **`DaemonService.startup()`** — Uses `startForegroundService()` on Android 8+ (was `startService()` which fails on Android 12+ background start restrictions)
- **`BroadcastSystem.registerReceiverCompat()`** — Uses `RECEIVER_NOT_EXPORTED` flag (0x4) on Android 13+ to prevent `SecurityException` from unspecified receiver export flags
- **`Application.mk`** — APP_PLATFORM updated from `android-14` to `android-21` matching minSdkVersion; builds all three ABIs
- **`CmdReceiver` docs** — Updated with explicit component targeting requirement for Android 14+, added `gms` command

### Fixed

- **EditText/IME crash (ANR)** — Twitter, Facebook, and other apps no longer freeze when typing in text fields. Fixed the AutofillManager UID mismatch that caused a 5-second main-thread timeout.
- **`Unable to create the directory` error** — `VEnvironment.getVirtualPrivateStorageDir()` now gracefully falls back when scoped storage prevents `mkdirs()` under `/storage/emulated/0/Android/data/`
- **`android:exported` missing** — Added explicit `exported` attributes to:
  - `EmptyActivity` in app-ext and app-plugin manifests (`exported="true"` — has intent-filters)
  - `DaemonService`, `DaemonService$InnerService` (`exported="false"`)
  - `StubPendingActivity`, `StubPendingService`, `StubPendingReceiver` (`exported="false"`)
  - `StubJob` (`exported="true"` — needed for system JobScheduler)
- **Background service crash on Android 12+** — `DaemonService` now uses `startForegroundService()` instead of `startService()` from background
- **`SecurityException` on receiver registration** — `BroadcastSystem` now specifies `RECEIVER_NOT_EXPORTED` on API 33+

---

## [Previous] — Android 14 (API 34) Compatibility Port

### Summary

Comprehensive port to make VirtualApp fully functional on Android 14. Prior to these changes, the app could not install or launch any cloned apps on API 34 devices. After all patches, cloned apps install persistently and launch successfully.

### Added

- **ABI split APKs** — Builds separate APKs per ABI (`arm64-v8a`, `armeabi-v7a`) plus a universal APK, named `VirtualApp-<version>-<abi>.apk`
- **32-bit device support** — `armeabi-v7a` ABI added; 32-bit blocking check removed from `ListAppFragment`
- **`IOUniformer.cpp` 32-bit fix** — Conditional `__NR_fstatat64` (32-bit) vs `__NR_newfstatat` (64-bit) syscall numbers
- **`PackageParserCompat34.java`** — New pure-reflection fallback class for Android 14+ package parsing when mirror stubs are broken
- **Android 14 `ClientTransactionHandler` methods:**
  - `handleResumeActivity(ActivityClientRecord, boolean, boolean, boolean, String)` — new `shouldSendCompatFakeFocus` parameter
  - `handlePauseActivity(ActivityClientRecord, boolean, boolean, int, boolean, PendingTransactionActions, String)` — new `autoEnteringPip` parameter
  - `handleLaunchActivity(ActivityClientRecord, PendingTransactionActions, int, Intent)` — new `deviceId` parameter
  - `handleStartActivity(ActivityClientRecord, PendingTransactionActions, int, ActivityOptions)` — new `deviceId` parameter
  - `getPackageInfoNoCheck(ApplicationInfo)` — single-param overload
- **Xposed auto-disable** on API 34+ with Settings toggle to re-enable
- **IPCThreadState resolution for ART** — `dlsym` now runs unconditionally (was Dalvik-only)
- **Diagnostic logging** in `measureNativeOffset`, `replaceGetCallingUid`, `hookAndroidVM`
- **Clone app search** — Search/filter by app name or package name in the clone app list
- **Redesigned home screen** — Clean Material Design with white background, blue toolbar, larger icons
- **Redesigned splash screen** — Branded splash with app icon, name, tagline on primary color background
- **App renamed** — From "VirtualXposed" to "VirtualApp"
- **Product flavors removed** — Single `main` source set (no more `aosp`/`fdroid`)
- **compileSdk upgraded** to 34 (from 30)
- **`docs/` directory** with comprehensive project documentation

### Changed

- **`And64InlineHook.cpp`** — ARM64 BTI (Branch Target Identification) fix:
  - `A64_MAX_INSTRUCTIONS` increased from 5 to 6
  - All long-range hooks now prepend `BTI jc` (`0xd50324df`) as a landing pad
  - Added trampoline cache flush after hook installation
  - Alignment check corrected for new instruction layout

- **`VMPatch.cpp`** — `@CriticalNative` compatibility:
  - `getCallingUid` changed from fbjni `alias_ref<jclass>` to raw `(JNIEnv*, jclass)` — never dereferences potentially-garbage params
  - Triple fallback: ArtMethod swap → IPCThreadState direct call → `getuid()`
  - `replaceGetCallingUid` uses `ToReflectedMethod` + `Executable.artMethod` on API 30+
  - Falls back to `RegisterNatives` if ArtMethod swap fails
  - `measureNativeOffset` search range increased from 100 to 200 bytes

- **`PackageParserCompat.java`** — Auto-detection of broken mirrors via `sUseFallback34` flag; routes to `PackageParserCompat34` when mirrors are incompatible

- **`PackageParserEx.java`**:
  - Certificate collection wrapped in try/catch with fake signature fallback
  - `protectedBroadcasts` accessed as raw `Object` to handle both `ArrayList` and `ArraySet`
  - `SigningInfo` constructor fallback via reflection iteration

- **`VAppManagerService.java`** — Invalid package cache triggers APK re-parse instead of app deletion

- **`SpecialComponentList.java`** — `IntentFilter.mActions` handling for `ArraySet` (Android 14 type change)

- **`MethodProxies.java` (mount)** — `getVolumeList` passes userId (not uid) on API 33+; `SecurityException` catch with `StorageManager.getStorageVolumes()` fallback

- **`NativeMethods.java`** — DexFile method lookup failure is non-fatal on API 34+

- **`NativeEngine.java`** — `launchEngine()` wrapped in try/catch for resilience

- **`VClientImpl.java`** — Xposed initialization wrapped in try/catch

- **`XApp.java`** — Creates `.disable_xposed` on first API 34+ launch

- **`SettingsActivity.java`** — Shows Xposed instability warning on API 34+

- **`NewHomeActivity.java`** — Complete rewrite:
  - Removed wallpaper system, donate dialogs, meizu alerts, xposed installer auto-install, update checker
  - Clean Material Design with white background, blue toolbar, 56dp app icons
  - Simplified FAB and toolbar menu (Clone / Reboot / Settings)

- **`ListAppActivity.java`** — Rewritten with search `EditText` and `TextWatcher` for real-time app filtering

- **`CloneAppListAdapter.java`** — Added `filter()` method for case-insensitive search by app name or package name

- **`SplashActivity.java`** — Redesigned: branded splash with centered app icon, name, and tagline; fade transition to home

- **`activity_home.xml`** — White background, blue Material toolbar with elevation, 12dp padding grid, 96dp empty state icon

- **`activity_clone_app.xml`** — Added rounded pill-shape search field with search icon

- **`colors.xml`** — Updated to Material blue palette: `#1976D2` primary, `#0D47A1` dark, `#2196F3` accent

- **`styles.xml`** — Changed to `Theme.AppCompat.Light.NoActionBar` with white window background

### Fixed

- **SIGILL crash** when launching any cloned app (BTI landing pad missing)
- **SIGSEGV null pointer** in `getCallingUid` (`@CriticalNative` passes no JNIEnv/jclass)
- **AbstractMethodError** on `handleResumeActivity` and `handlePauseActivity` (missing Android 14 overloads)
- **ClassCastException** on `ArraySet` vs `ArrayList` for `IntentFilter.mActions` and `Package.protectedBroadcasts`
- **SecurityException** in `getVolumeList` (userId vs uid on API 33+)
- **Cloned apps disappearing** after restart (cache corruption → re-parse)
- **Package parsing returning null** on Android 14 ROMs (mirror breakage → reflection fallback)
- **32-bit ARM build failure** — `__NR_newfstatat` doesn't exist on 32-bit ARM; conditionally uses `__NR_fstatat64`
- **32-bit apps rejected** — Removed `isApk64()` check that blocked 32-bit APK installation

### Technical Details

See [docs/FIXES.md](FIXES.md) for in-depth analysis of each fix with root cause, diagnosis, and code changes.

---

## [1.0.0] — Baseline

Original VirtualApp codebase supporting Android 5.0–13.0. This version was the starting point for the Android 14 port.
