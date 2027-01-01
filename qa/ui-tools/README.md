# 界面细节与可选工具回归

这里的命令与人工步骤是待运行检查，不代表已通过。本轮没有执行构建、安装、无障碍授权或设备输入；之前启动／更新检查的通过记录不覆盖新增工具。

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
