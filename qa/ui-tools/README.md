# 界面细节与可选工具回归

## 本轮：多点、透明标记、面板过渡与 Shizuku 客户端／分身修正

本轮按实现和本地 Git 整理请求修改源码，未执行新的构建、模型检查、安装或设备操作；不能引用下方 `9d10f7e` 的运行结果证明本轮代码已通过。

- 面板展开／收起使用 180ms／140ms 透明度、缩放与位移交接；系统关闭动画立即应用最终状态，销毁取消旧回调，过渡期间不能启动或重复切换。
- 标记中心不填色、不绘制加号，仅显示细圆环与边角编号；保持 44dp 拖动触摸区域。运行／在途输入切换为不接收触摸，并等待自身标记窗口绘制就绪。
- 明确的“添加点击点”与“删除选中点”按钮；最多 32 点，顺序由完成计数选择，单次失败不跳到下一个点、不补点。当前配置与命名方案存储版本 2 保存全部点，版本 1 读取为单点；损坏的数据仍报错、不覆盖。
- 清单补充 `moe.shizuku.manager.permission.API_V23` 与 `moe.shizuku.client.V3_SUPPORT`，使管理器可识别客户端；结果监听只刷新状态，不主动重复申请。Shizuku 元数据版本 3 携带真实窗口 UID／Android 用户，用户服务版本 5 防止复用旧代码。
- Shizuku 可接受目标真实包名、宿主占位 Activity 或混合标题，但真实窗口 UID 必须是宿主；目标真实 Activity 或精确当前占位类还必须与 OS／虚拟任务、初始包、虚拟进程与分身用户一致。用户服务每次输入再次检查窗口所有者、组件、token、边界与遮挡，不能点击其他 UID 的应用。仅 Debug／`.lab` 的固定探针例外保留并限定为探针真实 UID。
- 失败诊断区分窗口所有者、任务、占位 Activity、进程、虚拟用户、边界和元数据读取，避免把“目标未核验”误导成“请再次授权”。没有降低默认无障碍路径的原有身份条件。

准备的回归源码：`ClickerMultiPointCheck`（顺序、独立编辑、容量、显示尺寸确认）、`ClickerShellWindowSnapshotCheck`（窗口所有者序列化与拒绝不匹配用户）、`ClickerStorageCheck`（旧方案迁移、多个点往返、损坏点不覆盖、客户端声明）。未来执行可使用：

```sh
bash ./gradlew :app:checkDebugClickerPoints :app:checkReleaseClickerPoints \
  :app:checkDebugClickerPolicy :app:checkReleaseClickerPolicy \
  :app:checkDebugClickerShellWindows :app:checkReleaseClickerShellWindows \
  :app:compileDebugJavaWithJavac :app:compileReleaseJavaWithJavac --console=plain
```

还需在独立 Lab 设备观察真实面板过渡、标记透明效果和 32 点状态，分别确认计数页与真实虚拟分身的 Shizuku 行为；本轮没有声明这些设备步骤通过，也没有操作用户手机。

## `9d10f7e`：悬浮闪烁、目标键盘与 Shizuku 连接修复（历史）

- 在未修改的 `415302a` Lab 包中真实复现了悬浮入口无法点按展开：`build/qa/clicker-flicker-baseline-test.log`。根因是把 `AccessibilityWindowInfo` 的窗口类别 `4` 与 `WindowManager.LayoutParams` 的窗口类型 `2032` 直接比较，自己的控制窗被当成外部窗口，触发暂停、拆窗与重新获取循环。两套整数枚举现在独立转换，并有模型回归。
- 目标 IME 不再被当成另一个应用；它仍阻止输入。两种执行方式都保留已有入口／面板，宽底部键盘临时缩小控制安全区；隐藏后重新避开点击点、恢复用户锚点，不覆盖保存位置、不自动续点。Shizuku 的透明全屏 IME 使用已核实的 `mGivenContentInsets` 辅助放置控制，不据此豁免输入遮挡。
- 执行方式卡片提供明确的「切换执行方式 →」按钮。实际 Manager／悬浮窗均授权后仍不连接的 SDK 错误为 `process name suffix must not be null`；用户服务绑定增加固定进程后缀并更新版本，不改变权限机制。
- Debug／Release 纯 Java 回归分别通过：连点策略 `611`、授权与启动状态 `81`、交互模型 `33`、Shell 窗口解析 `334` 条断言；读取真实 Android 9 窗口转储（含键盘）和 Android 15 完整转储各通过 `335` 条。Android Java 编译与 Lab 打包成功，窗口适配日志 `build/qa/clicker-api35-window-lab-build.log`。原有卡片源码检查 `19` 项通过。
- Android 9 独立模拟器：真实无障碍检查通过 `94` 条，日志 `build/qa/clicker-final-api28-accessibility-test.log`；真实 Shizuku 检查通过 `94` 条，日志 `build/qa/clicker-final-api28-shizuku-test.log`。实际送达 3 次输入后停止，连续 6 次关闭／重新打开、拖动底部关闭、左右靠边、手动收起、真实键盘显示／隐藏、控制窗口不反复创建、暂停状态和原位置恢复均通过；宿主／目标 PID 不变，既有授权保留。
- 已逐张查看两种方式的键盘与恢复截图。证据目录 `build/qa/clicker-final-api28-accessibility-evidence/`、`build/qa/clicker-final-api28-shizuku-evidence/`。首次加严 Shizuku 键盘检查在展开控制处失败；测试器现等待异步元数据和布局到位，使用最新控制边界后复测通过。失败日志 `build/qa/clicker-keyboard-restored-shizuku-test.log` 保留，未计作通过，也没有放宽暂停或窗口稳定断言。
- Android 15 的窗口子集不含全局焦点，非 verbose 完整输出又缺少窗口帧。用户服务现固定执行一次有界的 `dumpsys window -a`，同时核对焦点和帧；只忽略格式已知的动画器索引记录，不把它当成窗口证明。真实约 91KiB 转储通过生产解析器检查，仍保留每条命令 1500ms／256KiB 上限。
- Android 15 的真实 Shizuku 检查也通过 `94` 条：`build/qa/clicker-api35-shizuku-button-test.log`。已查看 `build/qa/clicker-api35-shizuku-button-evidence/` 中的收起前面板、键盘控制和隐藏后位置恢复；实际点开了执行方式按钮与选择面板。首次两轮在收起检查处失败，测试器现等待自身控件布局稳定并使用自身按钮的真实边界，再完整复测通过；旧日志 `build/qa/clicker-api35-shizuku-test.log`、`build/qa/clicker-api35-shizuku-ready-test.log` 保留。模拟器也曾达到运行时限退出，已重新启动，授权保留；失败与中断未计作通过。该系统本轮仅实测 Shizuku，不声称已运行无障碍方式。
- Shizuku 使用官方 Manager `13.6.0` 的实际服务与可见授权页，不以授权通过代替功能测试。仅在无个人数据的模拟器操作 `.lab` 包和固定原生计数目标；DEBUG／`.lab`／固定探针的测试例外不进入普通 Debug 或 Release。没有操作用户手机、清空正式版数据、修改无障碍 Secure 设置或绕过系统确认。
- 最终普通 Debug 构建成功，Debug／Release 的命名 `60`、开屏与更新 `47` 及上述四组连点检查全部通过；日志 `build/qa/clicker-stability-final-debug-build.log`。安装包 `build/qa/KongyeLocation-clicker-stability-debug.apk`，包名 `com.kongye.sandbox.debug`，版本 `1.0.29`／`74`，包含 `arm64-v8a` 与 `x86_64`，签名与 SHA-256 校验通过；同目录保留 `.sha256`。正式包名及其分身数据不改变。
- 此原生探针结果不等于验证全部虚拟分身、ARM 真机或厂商系统。生产的宿主 stub、任务、虚拟进程与用户证明仍保留；原生虚拟化引擎启动不在这些输入断言的验证范围内。

## `415302a`：Shizuku、悬浮入口与卡片代码检查（历史）

该提交没有启动模拟器、安装 APK 或执行设备交互，按当时用户要求只做代码检查和编译。Shizuku 在设置中由用户主动选择，SDK/Provider 固定为 `13.1.5`；默认仍是无障碍方式。SDK 的普通注解传递依赖不进入 Runtime，保留现有 Support UI，不迁移 AndroidX。

```sh
python3 -I app/src/uiCheck/check_card_states.py "$PWD"
bash ./gradlew :app:checkDebugClickerPolicy :app:checkReleaseClickerPolicy \
  :app:checkDebugClickerLifecycle :app:checkReleaseClickerLifecycle \
  :app:checkDebugClickerInteraction :app:checkReleaseClickerInteraction \
  :app:checkDebugClickerShellWindows :app:checkReleaseClickerShellWindows \
  :app:compileReleaseJavaWithJavac :app:assembleDebug --console=plain
```

已执行的结果：卡片源码检查 `19` 项通过；Debug／Release 分别通过连点策略 `611`、授权与启动状态 `81`、交互模型 `24`、Shell 窗口元数据解析 `293` 条断言。命名 `60`、开屏与更新 `47` 条旧检查也分别通过。两个构建的 Android Java 编译以及普通 Debug 打包成功。日志：本机 `build/qa/clicker-shizuku-final-build.log`。首次编译曾因 AIDL 仅给 destroy 编号而失败，已给所有方法显式编号并重编成功；未把失败记作通过。

代码检查覆盖：直接拖动而非移动取消长按、取消触摸不误点击、完整 48dp 触摸窗与半图标、短暂窗口缺失只暂停不立即拆窗、关闭后不复活；Shell 前台组件／token／显示／边界／可见性／遮挡与自有随机 Overlay prefix 的严格解析；当前 AppImportActivity 的 HostAppAdapter、旧列表、图标编辑与外观预览的无描边选择动画、重绑、回收、隐藏和销毁。源码检查不等于验证了设备上动画效果或 Shizuku 实际输入。

可选 Shizuku 用户服务只接受已核实宿主 UID，tap 限制为宿主窗口；执行固定 dumpsys/input 参数数组，每条命令有输出和时间上限。不写入 Secure、不提供永久授权开关、不移除系统 10 秒确认。宿主同时核实 opaque stub、OS／虚拟任务、虚拟进程及用户；无有效元数据、第三方遮挡、权限失效或焦点变化时不发后续点击。dumpsys 与 input 并非原子目标投递，前台切换仍受系统调度影响。用户手机上的 Manager 授权、后台限制、窗口格式、悬浮触摸和实际点击均尚未验证，需用户安装测试；不兼容时可切回无障碍。

该提交的旧 Debug 包为 `build/qa/KongyeLocation-shizuku-clicker-debug.apk`，不是本轮稳定性修复包。包名 `com.kongye.sandbox.debug`，当时签名与 SHA-256 校验通过；不会覆盖正式版。以下旧结果仅供历史记录和以后回归。

下面保留可重复运行的检查命令，实际结果按改动阶段分别记录。提交 `b2ee0ca` 增加工具时尚未执行这些检查，不能把旧的启动／更新记录或其他阶段的结果当作本次新增行为已经通过。

提交 `415302a` 时按用户要求只做源码／纯 Java 检查和编译。以下保留的旧设备结果单独标注，不能当作该提交或后续修复已通过；最新实测记录另列。

只使用没有个人数据的可丢弃模拟器和独立 Lab 包，不能指向日常使用的手机或正式包。

## 开关、顶部栏与底部面板

```sh
bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  -Pkongye.labBuild=true -Pkongye.uiControlsTests=true --console=plain
adb -s emulator-5580 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install --no-streaming -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r \
  com.kongye.sandbox.lab.test/io.virtualapp.ui.UiControlsFeatureCheck
```

必须同时看到 `PASS UiControlsFeatureCheck` 与 `INSTRUMENTATION_CODE: -1`。检查会在两种主题中绘制真正的原生开关，分别采样开启／关闭时滑块另一侧的轨道，不把看见白色滑块当作整个控件可见；同时检查选项文字对比和滚动时顶部栏的位置。还会在全新测试图标路径中检查图案／纯色／Unicode 文字的 PNG 元数据往返、Android 实际解码、透明像素与分身间隔离，结束后删除自己的测试图标。

人工观察：

- 在正常亮度下确认开关的完整轨道与滑块都清楚，开启和关闭可区分。
- 设置内容滚动后，顶部栏不移动，底边与渐隐出现；回到顶部后效果减弱但仍有边界。
- 点击分身菜单：只有面板表面轻微透明，选项文字与卡片不透明；从状态栏到主页背景没有额外的横向色带。
- 长标题、长说明、小屏幕及键盘出现时，主要按钮仍完整可见，说明可以滚动。
- 关闭开屏并冷启动：加载状态在结果到达后过渡到卡片，不增加固定等待；系统动画关闭时直接呈现结果。

## 真正的 Bottom Sheet 与系统 Insets

```sh
bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  -Pkongye.labBuild=true -Pkongye.sheetTests=true --console=plain
adb -s emulator-5580 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install --no-streaming -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r -e navigation gesture \
  com.kongye.sandbox.lab.test/io.virtualapp.ui.BottomSheetFeatureCheck
```

在可丢弃模拟器里分别选择手势和三键导航后运行；截图写入 Lab 包外部私有目录 `files/bottom_sheet_qa/`。必须看到 `PASS BottomSheetFeatureCheck` 与 `INSTRUMENTATION_CODE: -1`。

检查会实际打开宿主首页的三点菜单，再进入重命名输入页和系统软键盘，不启动原生分身进程。检查真实 `BottomSheetDialog` / `BottomSheetBehavior`、仅顶部圆角、横向无边距与物理屏幕贴底、无选项描边、状态栏前后像素不变、透明导航栏、输入时主按钮完整可见，以及设置页滚到底部后内容不被系统栏遮挡。开关逐像素检查白色滑块的上下及端部内边距；两种主题、开启和关闭分别截图。

Android 30+ 通过 typed `WindowInsets` 与 `WindowInsetsAnimation.Callback` 应用键盘中间帧；较旧系统采用 `adjustResize` 与可见窗口检测，不把已经缩小的窗口再加一遍键盘高度。界面背景延伸到系统栏下，交互内容保留真实安全区。面板遮罩从状态栏以下开始，系统状态栏不暗化；底部背景延伸到导航区域，不另画色带或分割线。

底部布局修复（`3e06a1e`）实际结果：

- Android 35、手势导航：`PASS BottomSheetFeatureCheck: 111 assertions`，`INSTRUMENTATION_CODE: -1`。这一版检查覆盖面板类型、贴底、无描边、状态栏像素、开关、软键盘及设置底部安全区。
- Android 9、真实三键导航：扩展真实下滑关闭后通过 `143 assertions`，`INSTRUMENTATION_CODE: -1`，同时检查系统栏和旧系统键盘适配。测试仅临时关闭 Activity 窗口／任务转场以排除截图时机干扰，控件动画保持开启；结束后恢复原设置。旧模拟器使用真实屏幕尺寸，避免强制缩放后的截图坐标混淆。
- 两种主题的菜单、键盘、开关开启／关闭及设置滚到底部的截图均已查看。证据在本机 `build/qa/bottom-sheet-evidence-gesture/` 和 `build/qa/bottom-sheet-evidence-api28-stable/`。
- Android 35 的三键那一轮两次因模拟器图形进程退出而中断，未记作通过；三键验证改在 Android 9 完成。没有在用户真机安装或测试，也不验证原生分身启动或连点器的实际点击。
- 原有桌面功能回归：`PASS DesktopFeatureCheck: 154 assertions`，`INSTRUMENTATION_CODE: -1`。命名、可选编号、独立快捷方式、自定义图片保存／恢复、系统实际选图与取消、主题和移除快捷方式均通过；`uiOnly=true` 明确跳过原生分身启动。
- 旧系统测试器曾在返回窗口、保存名称后的节点读取和系统文件行点击处失败。现在显式创建新的首页测试任务并等待焦点，刷新辅助功能节点；输入窗口关闭后重连首页，文件行使用真实点按，并继续检查实际保存的图标像素。没有将失败的旧运行当作通过，也没有放宽名称、权限或图片结果断言。
- 最终独立 Debug 构建成功，APK 签名验证成功，包名仍为 `com.kongye.sandbox.debug`。


## Bottom Sheet 关闭过渡

```sh
bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  -Pkongye.labBuild=true -Pkongye.sheetExitTests=true --console=plain
adb -s emulator-5580 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install --no-streaming -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r \
  com.kongye.sandbox.lab.test/io.virtualapp.ui.SheetExitFeatureCheck
```

检查真实面板的退出中间帧、遮罩淡出，以及下一项操作只在旧窗口移除后执行一次。系统控件动画必须保持开启。必须同时看到 `PASS SheetExitFeatureCheck` 与 `INSTRUMENTATION_CODE: -1`，不能只看 shell 的退出码。

本轮已运行：`PASS SheetExitFeatureCheck: 7 assertions; 9 intermediate positions`，`INSTRUMENTATION_CODE: -1`。日志在本机 `build/qa/clicker-sheet-exit-test.log`。此检查只测模态面板，不用同一宿主的 Instrumentation 验证真实无障碍服务。

## 内置图标

- 取消编辑不改变原图；显式保存后只改变选定分身。
- 分别保存图案、纯色、文字、数字与非 ASCII 字符；检查预览与主页、桌面快捷方式一致。
- 修改背景／前景颜色，检查非法颜色、空文字与过长文字的错误提示；不能自动把 userId 填成图标编号。
- 图片选择和恢复原图仍然可用；没有新的全相册读取权限。
- 返回／销毁编辑页、后台保存失败或分身已移除时，不能显示假成功或重新弹出面板。

## 连点器

纯 Java 策略检查（无设备、无手势）：

```sh
bash ./gradlew :app:checkDebugClickerPolicy :app:checkReleaseClickerPolicy \
  :app:checkDebugClickerLifecycle :app:checkReleaseClickerLifecycle --console=plain
```

`testDebugUnitTest` 也会执行 Debug 策略检查。Release 可直接使用上面的独立检查任务，不依赖签名打包。不要把模型中的窗口授权测试当作已验证真机窗口信息。

独立持久化／清单检查（只写测试 APK 的唯一偏好文件，不授权或点击目标）：

```sh
bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  -Pkongye.labBuild=true -Pkongye.clickerStorageTests=true --console=plain
adb -s emulator-5580 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install --no-streaming -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r \
  com.kongye.sandbox.lab.test/io.virtualapp.clicker.ClickerStorageCheck
```

必须同时看到 `PASS ClickerStorageCheck` 与 `INSTRUMENTATION_CODE: -1`。此独立持久化检查本轮尚未运行；不要与已完成的纯 Java 策略检查或下面的实际服务交互混淆。

设备交互检查重点：

- 新安装默认关闭；仅打开设置不授权无障碍、不开始点击。
- 启用但未授权时，首屏提供系统入口和准确的正式／调试／测试服务名称；已授权待连接不等于未授权。系统允许时直达详情，受保护时回到公开列表；不反复申请，不用 Shizuku 绕过。撤销授权立即不可运行。
- 从宿主打开目标应用后显示控制，不自动开始；其他应用与宿主主页／设置不允许点击。
- 默认半隐藏箭头靠边，整个 48dp 入口可点按／拖动；点击展开、手动收起，不再闲置自动收起。长按拖动时底部关闭目标出现，松手关闭本次会话。
- 关闭按钮和拖动关闭后，再从宿主打开目标可恢复悬浮球，不要求回设置、卸载或重启；恢复后仍需手动开始。
- 最小整数间隔、有限次数、无限模式和偏移半径都可配置；实际点击必须串行等待系统回调，不承诺配置值等于实际频率。
- 保存多个方案，重开软件后参数仍在但运行状态不恢复；可以选择、重命名、删除方案。
- 点击点不能落到控制条、状态栏／导航栏和系统对话框。锁屏、关屏、旋转、进入其他应用、权限设置或服务断开时停止后续调度。
- 配置与运行不发网络请求，不记录目标页面文本、账号内容或屏幕截图，不修改虚拟引擎。

### 真实无障碍服务与悬浮入口

不要用同一个宿主包的 Instrumentation 测服务连接和目标显示：Instrumentation 会替换宿主主进程，UiAutomation 也可能抑制已启用服务。本轮混合测试出现过「已授权、未连接」并失败，未记作真实服务通过。面板关闭检查与实际服务交互因此分开运行。先完成所有 Instrumentation，再运行真实服务脚本；必要时重启可丢弃模拟器的系统会话，保留其已保存授权，不通过 shell 授权。

本轮还发现：系统 `enabled_accessibility_services` 已包含 Lab 服务、全局开关为 1，但旧公共列表检测仍返回未授权。现改为只读检测系统保存的选择，并单独检查连接；同一状态下新代码返回 `granted=true, connected=false`，避免误导反复开关。受限制的系统无法读取时才使用公共 API 回退。

```sh
bash ./gradlew :app:assembleDebug -Pkongye.labBuild=true --console=plain
adb -s emulator-5580 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install --no-streaming -r probe/build/outputs/apk/debug/probe-debug.apk
# 先在模拟器的系统无障碍页手动开启「空叶定位（测试） · 连点器」。
# 不通过 shell 写入无障碍 Secure 设置，也不自动确认授权。
python3 -I qa/ui-tools/check_clicker_overlay.py \
  --adb /path/to/android-sdk/platform-tools/adb \
  --serial emulator-5580 --backend accessibility --keyboard \
  --output build/qa/clicker-native-overlay-evidence
# Shizuku 还需先在 Manager 启动服务、通过可见授权页允许 Lab，并在系统允许 Lab 悬浮窗。
python3 -I qa/ui-tools/check_clicker_overlay.py \
  --adb /path/to/android-sdk/platform-tools/adb \
  --serial emulator-5580 --backend shizuku --keyboard \
  --output build/qa/clicker-shizuku-overlay-evidence
```

测试桥仅参与 Debug 编译，调用受 `android.permission.DUMP` 限制，且运行时只接受 `.lab` 包；普通 Debug 拒绝操作，Release 不含此桥。目标固定为无账号、无网络的原生计数页面，不接受任意目标参数。脚本拒绝非模拟器，不安装／卸载软件、不授予权限、不通过 shell 写 Secure 或启动 Shizuku。选择 `--backend shizuku` 时使用已由用户授权的真实 SDK／用户服务执行输入。它通过真实 `adb input` 操作悬浮窗，计数页只向自身测试结果文件写入次数和 PID；`--keyboard` 实际点按 EditText 显示键盘并返回隐藏，检查控制窗不反复创建、输入禁用、布局和手动开始状态恢复。

检查已经在前台、没有新的窗口事件的目标仍能获得半隐藏入口；点击展开、手动开始并实际送达 3 次手势；关闭后连续 6 次新启动请求可恢复，不重启宿主／目标，不重复授权，也不自动点击。还检查长按底部关闭、左侧吸附、手动收起，以及宿主设置和系统无障碍页的真实窗口焦点。截图必须在页面获得焦点后采集，不能把 `startActivity` 返回当作页面已绘制。

### `6d79cc2` 验证范围（历史，不代表当前新增方式）

- Debug／Release 纯 Java 检查分别通过：命名 `60`、启动与更新 `47`、连点策略 `611`、授权与启动／窗口获取状态 `81` 条断言。后者新增只读授权解析检查，不依赖是否已经绑定服务。日志：`build/qa/clicker-shared-regression-build.log`、`build/qa/clicker-consent-lab-build.log`。
- 新关闭动画检查通过 `7` 条断言，采样到 `9` 个中间位置；共享面板回归通过 `143` 条断言，均有 `INSTRUMENTATION_CODE: -1`。后者覆盖明暗主题、系统栏、键盘、真实菜单及下滑关闭；最新截图已查看，位于 `build/qa/clicker-shared-sheet-evidence/`。
- 桌面功能回归通过 `158` 条断言，`INSTRUMENTATION_CODE: -1`。命名、可选编号、快捷方式、自定义图标、系统实际选图与取消、主题及删除分身入口均通过；`uiOnly=true` 明确跳过原生分身启动。日志：`build/qa/clicker-desktop-final-test.log`。
- 桌面回归此前分别在文件行点击、旧测试分身遮挡目标卡片及同名 Downloads 标题处失败。测试器现等待列表切换完成、刷新文件行，仅查找可点击目录，清理本检查命名的 Lab 虚拟用户，并避开启动器保留的旧快捷方式身份；不清空宿主数据或触碰正式版。仍然要求真实选图后的像素保存正确，没有放宽结果断言，旧失败日志均保留。
- 最终实际服务检查通过 `52` 条断言：`PASS real ClickerOverlay: 52 assertions; host/target PIDs preserved; no repeated grant`。实际送达 3 次点击，连续 6 次关闭／恢复、长按底部关闭、左右靠边、暂停闲置收起、正确的服务名称及设置页面焦点均通过。日志：`build/qa/clicker-dock-verified-native-test.log`；六张最新截图已逐张查看，位于 `build/qa/clicker-dock-verified-native-evidence/`。初版 `43` 条通过的日志仍保留。
- Instrumentation 后真实脚本的一次前置授权检测失败，未运行点击，不算通过；系统保存的授权实际仍在。这次失败促成授权与绑定检测分离。最终真实交互在模拟器系统会话重启后执行，保存的授权保留、服务已连接，没有重装或重复授权；交互检查过程中宿主／目标 PID 不变。
- 最终普通 Debug 构建成功，APK 已通过签名校验，包名为 `com.kongye.sandbox.debug`，包含 `arm64-v8a` 和 `x86_64`。本机安装包：`build/qa/KongyeLocation-clicker-dock-verified-debug.apk`，同目录保留 `.sha256` 校验文件；不与正式版共用包名或数据。
- 以上真实输入使用 Android 9 原生计数目标，不等于验证了全部虚拟应用、ARM 真机或不同厂商系统。虚拟身份限制未放宽，原生分身兼容性和引擎启动不在本轮验证范围内；用户手机未被操作。
