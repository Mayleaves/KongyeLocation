# 分身命名与桌面快捷方式回归

## 不依赖 Android 的名称检查

在项目根目录执行：

```sh
mkdir -p build/desktop-checks
javac -encoding UTF-8 --release 8 -d build/desktop-checks \
  app/src/main/java/io/virtualapp/home/CloneNameStore.java \
  app/src/desktopCheck/java/io/virtualapp/home/CloneNamesCheck.java
java -cp build/desktop-checks io.virtualapp.home.CloneNamesCheck
```

这些检查使用生产代码，覆盖同一应用的不同分身、不同应用共用同一虚拟用户、重启后读取、恢复原名、中文和 Emoji、空白及超长输入、无效备份的原子拒绝、并发写入和完整快照读取。`testDebugUnitTest` 和 `testReleaseUnitTest` 也会执行对应检查。

## Android 实际界面与桌面检查

只在无个人数据的独立模拟器中运行。测试会创建虚拟用户、导入项目内置探针、创建桌面图标、修改测试包配置，并操作系统添加快捷方式弹窗。不要指向日常使用的手机。检查器会拒绝在正式包 `com.kongye.sandbox` 中运行。

```sh
bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
  :app:testDebugUnitTest :lib:testDebugUnitTest -Pkongye.labBuild=true --console=plain
adb -s emulator-5580 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r \
  com.kongye.sandbox.lab.test/io.virtualapp.home.DesktopFeatureCheck
```

严格检查应看到 `PASS DesktopFeatureCheck` 和 `INSTRUMENTATION_CODE: -1`，不能只以 adb 命令退出码为成功依据。检查器无 AndroidX/JUnit 依赖，使用平台 Instrumentation 和 UiAutomation。

如果测试设备的 x86_64 原生引擎不能启动分身，可单独验证宿主界面、名称备份和桌面图标契约：

```sh
adb -s emulator-5580 shell am instrument -w -r -e uiOnly true \
  com.kongye.sandbox.lab.test/io.virtualapp.home.DesktopFeatureCheck
```

此模式明确输出 `SKIP native guest startup`，不验证分身页面已经打开。严格模式必须在看到探针的「空叶定位自检」页面后才算启动通过。

本次 Android 15 x86_64 模拟器观察到原生 `libva++.so` 的 `new_faccessat` 处 SIGSEGV。原生实现未修改；已有 `qa/mi17/README.md` 也记录了 x86_64 原生崩溃限制。进程已登记不能作为分身页面成功打开的证明，ARM64 手机的实际启动需另行验证。

覆盖两分身独立持久化名称、备份导出及兼容恢复、真实桌面确认、同分身重复添加不新增图标、重命名界面的空输入与保存、已有桌面名称更新、日夜图标切换、两个手机桌面入口分别启动自己的空间。截图保存在测试包的外部私有目录 `desktop-home.png`。

## 本次验证结果

- Debug 和 Release 的名称回归各通过 60 项断言，包含编号默认关闭、每分身独立设置、保存与兼容备份恢复；原生库提取与共享文件检查通过。
- Android 15 的 `uiOnly=true` 检查通过 137 项断言，覆盖命名、编号勾选及关闭、备份、系统添加确认与取消、权限/重试提示、长按添加、重复添加、主题和移除处理；验证不加图标编号、自定义图片的大小限制、无效输入保留旧图、恢复原图、实际系统选图和取消选图。
- 严格的分身页面启动检查未通过：x86_64 分身进程在既有 `new_faccessat` 原生拦截中崩溃。本次未连接 ARM64 手机，不能宣称实际手机启动已验证。
- 桌面名称刷新由 Launcher 处理。观察到模拟器的 Launcher 在名称元数据更新后仍短暂使用旧文字；检查器允许按旧图标文字找到同一入口，不将元数据更新等同于立即重绘。

## 实现约定

- 名称按 `userId:packageName` 保存，不使用跨应用共享的虚拟用户名称。
- 宿主写入 `files/kongye_app_names.properties`，先完成 UTF-8 临时文件和同步写入，再原子替换。分身进程只读，避免依赖跨进程 SharedPreferences 缓存。
- 首页刷新、应用管理、分享选择和通知更新每次读取一个名称快照。没有额外轮询、常驻服务或静态 Activity 引用。
- 桌面快捷方式 ID 为 `kongye.clone:<userId>:<packageName>`。只发布固定到桌面的快捷方式，不占用动态快捷方式数量配额。
- 桌面入口只接收经过校验的包名与分身编号，再进入既有 LoadingActivity；不执行调用者传入的任意 Intent。
- `requestPinShortcut` 被接受不代表用户确认。只有系统确认发送的不可变 PendingIntent 到达未导出的接收器后，才记录确认并提示成功。接收器发送仅限当前宿主的状态通知；晚到的确认不能关闭另一个分身的面板。
- 添加前提供本应用的系统设置入口，说明部分手机需要「桌面快捷方式」权限。没有可移植的厂商权限查询时，不把接口支持情况当作权限已允许。未确认请求只提示等待、取消或权限限制的可能性，每次请求最多自动提示一次，不轮询。
- 名称编号默认关闭；重命名面板的「显示分身编号」按包名和虚拟用户独立保存。首页、加载、最近任务、分享、通知和桌面名称使用同一显示设置。旧版本没有显式设置时不自动显示编号。
- 桌面图标使用原图或用户选择的图片，不绘制分身编号。渲染为 192×192 位图，恢复原 Drawable 边界；自定义图片最多读取 16 MB，缩小后居中裁成 256×256 PNG，原子保存到私有目录。系统选图不要求全部照片权限，取消选图与无效图片不改变已有图标。
- 重命名更新已有图标，系统限制更新时提示用户重试；移除分身时清除该名称并禁用对应桌面入口。
- 备份中的 `appNames` 与 `appNumbered` 分别保存名称和显式编号选择。字段缺失时保留当前相应设置，空的编号数组明确关闭全部编号；无效记录在写入前拒绝。恢复不会自动添加桌面图标。自定义图标图片单独保存在宿主私有目录，目前不写入定位备份。

## 尚未改动的后台存活问题

本次没有添加前台服务、常驻通知、自动重拉进程或更改虚拟任务管理。不限制电量不是进程永不退出的保证。要区分进程死亡与页面重新建立，需要在同一分身切换前后核对进程启动代次、任务编号和系统退出原因；没有目标手机的复现数据不能确认根因。
