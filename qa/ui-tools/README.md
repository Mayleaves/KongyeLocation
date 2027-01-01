# 界面细节与可选工具回归

下面保留可重复运行的检查命令。提交 `b2ee0ca` 增加工具时尚未执行这些检查；后续 Bottom Sheet 修复的实际运行结果单独记录，不能把旧的启动／更新记录当作新增工具已经通过。

只使用没有个人数据的可丢弃模拟器和独立 Lab 包，不能指向日常使用的手机或正式包。

## 开关、顶部栏与底部面板

```sh
bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  -Pkongye.labBuild=true -Pkongye.uiControlsTests=true --console=plain
adb -s emulator-5580 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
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
adb -s emulator-5580 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r -e navigation gesture \
  com.kongye.sandbox.lab.test/io.virtualapp.ui.BottomSheetFeatureCheck
```

在可丢弃模拟器里分别选择手势和三键导航后运行；截图写入 Lab 包外部私有目录 `files/bottom_sheet_qa/`。必须看到 `PASS BottomSheetFeatureCheck` 与 `INSTRUMENTATION_CODE: -1`。

检查会实际打开宿主首页的三点菜单，再进入重命名输入页和系统软键盘，不启动原生分身进程。检查真实 `BottomSheetDialog` / `BottomSheetBehavior`、仅顶部圆角、横向无边距与物理屏幕贴底、无选项描边、状态栏前后像素不变、透明导航栏、输入时主按钮完整可见，以及设置页滚到底部后内容不被系统栏遮挡。开关逐像素检查白色滑块的上下及端部内边距；两种主题、开启和关闭分别截图。

Android 30+ 通过 typed `WindowInsets` 与 `WindowInsetsAnimation.Callback` 应用键盘中间帧；较旧系统采用 `adjustResize` 与可见窗口检测，不把已经缩小的窗口再加一遍键盘高度。界面背景延伸到系统栏下，交互内容保留真实安全区。面板遮罩从状态栏以下开始，系统状态栏不暗化；底部背景延伸到导航区域，不另画色带或分割线。

本轮实际结果：

- Android 35、手势导航：`PASS BottomSheetFeatureCheck: 111 assertions`，`INSTRUMENTATION_CODE: -1`。这一版检查覆盖面板类型、贴底、无描边、状态栏像素、开关、软键盘及设置底部安全区。
- Android 9、真实三键导航：扩展真实下滑关闭后通过 `143 assertions`，`INSTRUMENTATION_CODE: -1`，同时检查系统栏和旧系统键盘适配。测试仅临时关闭 Activity 窗口／任务转场以排除截图时机干扰，控件动画保持开启；结束后恢复原设置。旧模拟器使用真实屏幕尺寸，避免强制缩放后的截图坐标混淆。
- 两种主题的菜单、键盘、开关开启／关闭及设置滚到底部的截图均已查看。证据在本机 `build/qa/bottom-sheet-evidence-gesture/` 和 `build/qa/bottom-sheet-evidence-api28-stable/`。
- Android 35 的三键那一轮两次因模拟器图形进程退出而中断，未记作通过；三键验证改在 Android 9 完成。没有在用户真机安装或测试，也不验证原生分身启动或连点器的实际点击。
- 原有桌面功能回归：`PASS DesktopFeatureCheck: 154 assertions`，`INSTRUMENTATION_CODE: -1`。命名、可选编号、独立快捷方式、自定义图片保存／恢复、系统实际选图与取消、主题和移除快捷方式均通过；`uiOnly=true` 明确跳过原生分身启动。
- 旧系统测试器曾在返回窗口、保存名称后的节点读取和系统文件行点击处失败。现在显式创建新的首页测试任务并等待焦点，刷新辅助功能节点；输入窗口关闭后重连首页，文件行使用真实点按，并继续检查实际保存的图标像素。没有将失败的旧运行当作通过，也没有放宽名称、权限或图片结果断言。
- 最终独立 Debug 构建成功，APK 签名验证成功，包名仍为 `com.kongye.sandbox.debug`。


## 内置图标

- 取消编辑不改变原图；显式保存后只改变选定分身。
- 分别保存图案、纯色、文字、数字与非 ASCII 字符；检查预览与主页、桌面快捷方式一致。
- 修改背景／前景颜色，检查非法颜色、空文字与过长文字的错误提示；不能自动把 userId 填成图标编号。
- 图片选择和恢复原图仍然可用；没有新的全相册读取权限。
- 返回／销毁编辑页、后台保存失败或分身已移除时，不能显示假成功或重新弹出面板。

## 连点器

纯 Java 策略检查（无设备、无手势）：

```sh
bash ./gradlew :app:checkDebugClickerPolicy :app:checkReleaseClickerPolicy --console=plain
```

`testDebugUnitTest` 也会执行 Debug 策略检查。Release 可直接使用上面的独立检查任务，不依赖签名打包。不要把模型中的窗口授权测试当作已验证真机窗口信息。

独立持久化／清单检查（只写测试 APK 的唯一偏好文件，不授权或点击目标）：

```sh
bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  -Pkongye.labBuild=true -Pkongye.clickerStorageTests=true --console=plain
adb -s emulator-5580 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r \
  com.kongye.sandbox.lab.test/io.virtualapp.clicker.ClickerStorageCheck
```

必须同时看到 `PASS ClickerStorageCheck` 与 `INSTRUMENTATION_CODE: -1`。上述步骤目前都未运行。

设备交互检查重点：

- 新安装默认关闭；仅打开设置不授权无障碍、不开始点击。
- 启用但未授权时提供明确的系统入口和用途说明；撤销授权立即不可运行。
- 从宿主打开目标应用后显示控制，不自动开始；其他应用与宿主主页／设置不允许点击。
- 手动开始后可暂停、配置、隐藏与关闭。隐藏会停止点击，回设置可以恢复控制；重新打开目标仍需手动开始。
- 最小整数间隔、有限次数、无限模式和偏移半径都可配置；实际点击必须串行等待系统回调，不承诺配置值等于实际频率。
- 保存多个方案，重开软件后参数仍在但运行状态不恢复；可以选择、重命名、删除方案。
- 点击点不能落到控制条、状态栏／导航栏和系统对话框。锁屏、关屏、旋转、进入其他应用、权限设置或服务断开时停止后续调度。
- 配置与运行不发网络请求，不记录目标页面文本、账号内容或屏幕截图，不修改虚拟引擎。
