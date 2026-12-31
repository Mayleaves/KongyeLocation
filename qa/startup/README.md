# 开屏设置、启动检查和更新反馈

## 功能范围

- 设置 → 外观 →「开屏动画」默认开启。关闭只跳过应用内任意门动画，不跳过虚拟引擎、权限检查或分身初始化；Android 必要的启动背景仍由系统显示。
- 开关保存在本机，也导出为备份中的可选 Boolean `splashEnabled`。旧备份没有此字段时保留当前选择，错误类型在修改数据前被拒绝。
- 设置 → 关于与更新 →「检查更新」立即请求 GitHub Releases，显示检查中、发现新版、已是最新版、本地版本较新或失败状态。失败可以重试或查看历史；重复点击不会创建第二个检查弹窗。
-「更新公告」显示当前安装版本的说明。最近成功获取的当前版本记录优先，否则使用内置当前版本说明并标明来源。记录已读版本后，同一版本不会自动重复弹出；首次安装不额外弹公告，后续版本变化才提示一次。
- 自动提示只在首页就绪、前台且拥有窗口焦点时显示，不在任意门动画、权限请求或其他应用前台时弹出。
- Debug/Lab 仍与正式版隔离。调试包可查看正式版信息，但不在应用内下载或调起正式版安装，避免影响已有正式版数据。

## 安全的启动改动

关闭开屏后取消旧的 180 ms 固定等待；仍通过首页消息队列执行原权限及更新处理。进入设置只读取已知更新状态，不重复首页的静默请求。静默成功缓存仍为 6 小时；失败或最近请求后的自动检查等待 15 分钟，手动检查不受此限制。

更新检查使用独立的两线程队列，与下载/历史任务分开。单次 HTTP 调用最多 20 秒，整个检查最多 30 秒（包括排队与原有限流回退）。关闭页面或弹窗清除检查回调、取消网络调用，迟到的响应不会重开窗口。公告和更新说明的滚动区在测量时限制高度，不在首帧后突然缩短。

没有改动 `LoadingActivity` 的分身准备、权限分支、系统任务复用、原生引擎或分身保活。这些步骤是否构成真实瓶颈需要目标应用的复现与时间数据，本次不依据静态可能性改变其行为。

## 纯 Java 回归

```sh
bash ./gradlew :app:checkDebugStartupUpdates :app:checkReleaseStartupUpdates
```

两个变体均检查生产 `StartupPolicy` 与 `UpdatePolicy`：默认开屏、用户关闭与恢复、重建/一次性跳过、版本比较、有效正式标签、静默请求间隔、时钟变化、首次安装与版本公告状态。Debug 单元测试任务也会执行对应检查。

## Android 界面检查

只在无个人数据的可丢弃模拟器上运行，不指向日常使用的手机。保留默认桌面功能检查器，通过参数选择此检查器：

```sh
bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  :app:testDebugUnitTest :lib:testDebugUnitTest \
  -Pkongye.labBuild=true -Pkongye.startupTests=true --console=plain
adb -s emulator-5580 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r \
  com.kongye.sandbox.lab.test/io.virtualapp.update.StartupUpdateFeatureCheck
```

测试器拒绝操作正式包。测试包括设置开关、Activity 重开、备份兼容、真实动画结束、GitHub 正常 JSON/草稿/预发布/错误数据解析、所有更新弹窗状态、取消和超时的单次回调，以及真实断网请求后的设置失败反馈。成功状态使用确定性响应，不依赖 GitHub 在测试时恰好有新版；未执行安装或改变分身数据。

必须看到 `PASS StartupUpdateFeatureCheck` 和 `INSTRUMENTATION_CODE: -1`，不能仅凭 adb 退出码判定成功。截图在测试包外部私有目录，包含暗色失败/新版和亮色当前版本状态。

## 保活方案和限制

设置中的「后台运行设置」只判断系统电池优化豁免，不再称为「已保活」。

1. **系统允许的设置**：电池优化豁免、手机提供的自启动或最近任务锁定可以降低回收概率，不能防低内存、崩溃或强行停止。
2. **正确恢复已有任务**：若进程仍在而页面重新建立，可在取得进程代次、任务 ID 和退出原因后修复；不能凭再次出现启动画面认定进程被杀，本次未修改任务引擎。
3. **用户可选前台服务**：需要真实常驻通知和适当服务类型、权限，可能耗电，且不能保证所有分身永久存活。当前没有启用或模拟此方案。

不使用自动重拉进程、隐藏前台通知或强制后台保活。此前 x86_64 模拟器分身原生兼容限制仍存在；本检查仅验证宿主设置与更新，不声称分身启动性能已经改善。
