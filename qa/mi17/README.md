# 小米 17 企业微信分身启动回归

仅独立测试包 com.kongye.sandbox.lab 使用此构建。在 Windows 的 Android 构建环境中进入项目根目录后运行以下命令。若项目路径含空格，可通过 `-Pkongye.nativeRoot` 指定项目目录的短路径。

```bat
gradlew.bat :app:assembleDebug :lib:testDebugUnitTest -I qa/mi17/lab.init.gradle -Pkongye.labBuild=true --console=plain
```

输出在 build/qa-mi17/app/outputs/apk/debug/app-debug.apk。仅包含 ARM64 库，避免在转译模拟器中混入 x86_64 分身库。没有修复 x86_64 的独立原生崩溃。

从 1.0.13 起，正式版和测试版共用 beforeApplicationCreate 中的 WeComStorage。Android 11 及以上的企业微信分身在 Application 创建前使用既有用户隔离目录。校验路径、写权限，拒绝目录逃逸，保留原有 FileProvider 和授权范围。依赖 ContextWrapper.mBase 的反射访问。若平台不支持，记录失败并保留原行为。

验收时检查分身进程日志 WeComStorage、测试包私有目录 virtual/storage/private/0/com.tencent.wework/files/src_log/java/qqmail 是否存在、前台任务是否属于测试包，以及退出记录。仅验证空白手机号页。测试 APK 为调试签名版本，不用于正式分发。

## 独立手机号测试版 1.0.12-mi17.2

在上述构建命令中补充 -Pkongye.phoneLab=true，安装包在 build/qa-mi17/phone/outputs/apk/debug/app-debug.apk。包名 com.kongye.sandbox.phonelab。使用当前代码构建时，两个实验变体均预检 src_log/java/qqmail。主路径缺失则按层创建，路径不可用时改试同一虚拟用户企业微信私有数据目录下的 kongye-private-external。两处都失败时保留应用原行为。首次测试的 mi17.1 归档 APK 没有这项新增逻辑。

在同一构建命令行中执行目录回归检查。

```bat
javac --release 8 -d build\qa-mi17\checks app\src\main\java\io\virtualapp\delegate\GuestDirs.java qa\mi17\GuestDirsCheck.java
java -cp build\qa-mi17\checks io.virtualapp.delegate.GuestDirsCheck build\qa-mi17
```


## 会议与相机测试版

使用同一构建命令，增加 -Pkongye.meetingLab=true，不能同时传入 -Pkongye.phoneLab=true。包名 com.kongye.sandbox.meetinglab，输出 build/qa-mi17/meeting/outputs/apk/debug/app-debug.apk。正式版也支持可选的系统画中画。通过权限面板选择开启后，空叶只对企业微信 InMeetingActivity 配置回桌面自动进入系统画中画。

```bat
javac --release 8 -d build\qa-mi17\meeting-checks lib\src\main\java\com\lody\virtual\client\hook\proxies\appops\MeetingAppOps.java qa\mi17\MeetingAppOpsCheck.java
java -cp build\qa-mi17\meeting-checks com.lody.virtual.client.hook.proxies.appops.MeetingAppOpsCheck
```

系统设置必须选择「空叶定位（会议测试）」。主界面长按企业微信卡片可再次进入会议权限面板。先检查左右入口是否分别出现系统麦克风、相机授权，再区分测试会议内小窗按钮与按 Home 进入系统画中画。测试间可关闭备用画中画，避免混淆原生小窗。只在本人愿意且会议场景允许时打开音视频。

## 正式版 1.0.21 会议回归

在工程目录执行以下纯 Java 检查，不需要安装额外的应用。

```bat
javac -encoding UTF-8 --release 8 -d build\qa-mi17\meeting-checks app\src\main\java\io\virtualapp\MeetingMicTiming.java qa\mi17\MeetingFeedbackCheck.java
java -cp build\qa-mi17\meeting-checks io.virtualapp.MeetingFeedbackCheck
```

- 静音和解除静音分别单击一次，观察会议原有按钮。1.0.22 起，按钮状态未变时应立即出现等待提示。按钮变化或离开页面时提示消失，超过 3 秒提示未确认。期间仍能使用原按钮。KongyeMeeting 仅记录按钮文字是否变化和耗时，不能据此判定远端是否收到音频。
- 系统共享选择页取消后，会议应仍在原任务内，刚取消的请求不应触发前台服务。由用户本人确认共享时，KongyeShare 应分别记录会议端收到服务句柄和授权页交还结果。两个进程的日志顺序可能不同。检查会议进程是否保持原 PID，以及是否能返回会议。不要输出授权 Intent、聊天内容或屏幕画面。
- 旧版本曾在共享授权成功后由会议进程反序列化 MeetingShareService 的匿名子类，抛出 BadParcelableException。新版本的服务消息只使用 Binder 和 Message.replyTo，不在 Bundle 中存放自定义回调类型。

## 正式版 1.0.26 单应用共享

在工程目录的 Android 构建环境中执行以下检查。用小米 17 的两组回调顺序测试分支，不采集屏幕内容。

```bat
javac -encoding UTF-8 --release 8 -d build\qa-mi17\meeting-checks lib\src\main\java\com\lody\virtual\client\stub\MeetingShareFlow.java qa\mi17\MeetingShareCheck.java
java -cp build\qa-mi17\meeting-checks com.lody.virtual.client.stub.MeetingShareCheck
```

- 先取消一次，确保本次没有启动共享。整屏授权应沿用原来的系统回调，不应出现 `Picker returned behind selected task`。
- 用户本人选择一个不含敏感内容的应用，停留在该应用内，不先回会议。分别核实后台回调日志、系统单任务投屏、控制条和成员端实际画面。仅服务就绪或虚拟显示开启都不能证明已收到画面。
- 返回会议时应只消费原来的延迟副本，不再次启动共享。回到所选应用后再次核实画面，停止后再测一次整屏。

## 正式版 1.0.22 窗口切换

在 Android 构建环境中完成 Release 构建后，从工程根目录运行 `python qa/mi17/MeetingWindowCheck.py`。它对照编译后的方法描述符，检查系统配置变更、画中画、页面重建等 10 个回调是否转发给正确的系统方法。

1. 先核对应用版本和会议进程。上个版本在切换窗口时曾抛出 `handleActivityConfigurationChanged` 的 `AbstractMethodError`。只分析本次启动后的日志。
2. 由测试者在无其他成员的会议中操作。观察单次静音和解除静音后的等待提示，分别核对 `dispatchMs`（抬手到原回调返回）和 `elapsedMs`（抬手到检测到按钮变化或超时）。1.0.21 每 80 毫秒轮询一次，新版在绘制前检查，两版检测时间不能直接当作实际音频延迟对比。
3. 由测试者在系统选择页确认共享非敏感画面。离开会议页、切到桌面、再返回，核对是否仍在同一场会议、原共享进程是否存活、悬浮控制条能否使用及系统共享状态。若共享已结束，不应留下可操作的共享控件。
4. 测试者正常结束会议后复查录音轨道和共享服务。覆盖安装会结束进程，若权限状态与录音轨道不一致，应分开记录，不得依据单项 AppOps 数据推定录音仍在进行。
