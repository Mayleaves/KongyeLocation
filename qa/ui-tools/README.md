# 界面细节与可选工具回归

## v1.0.31：输入提速、悬浮配色与执行方式切换

### 实现与验证边界

- 慢点击的主要额外开销来自逐次启动输入／窗口命令，以及重复读取完整窗口。Shizuku 现由宿主每次重新核对虚拟任务、进程和用户，再由用户服务取得一次新的完整窗口证明，检查全部点位、控制栏和遮挡后发送一个 DOWN／UP；支持时窗口元数据通过有界 Binder 管道取得，不再为每次点击启动 `dumpsys` 或 `input` 进程。
- 直接输入等待系统处理完成，独立单线程看门计时保留原操作上限；失败不重试、不补点、不在可能已发送 DOWN 后切换传输。Android 14+ 支持三参数输入时按 UID 投递；更旧系统只称窗口核验输入，不能把方法存在当作原子 UID 保护。Android 10 及以下在 UP 后等待 `16ms`，避免下一次 DOWN 取消目标尚待执行的点击回调，配置的按压时间不变。
- 无障碍仍只发送一个手势：先构建内存中的路径，再立即取得一次完整的新窗口／任务／用户证明，去掉之前等价的第一份证明；没有批量发送后续手势或跳过每次输入检查。
- 悬浮外观独立保存为跟随应用／浅色／深色与四种强调色；不修改方案文档、点位、参数或权限。设置中的预览、显式保存、取消，以及目标上真实胶囊／图标栏／点环均验证。执行方式选择面板移除后，持久页面容器用 `240ms` 淡入淡出与 `6dp` 位移交接，保留滚动位置，过渡期间不能重复操作；暂停、销毁或关闭系统动画会清理旧回调。
- 参数卡明确区分全局默认和各点实际参数；统一修改全部点需要主动勾选，默认保留独立参数。纯 Java 检查覆盖清除覆盖项时坐标、顺序、显示尺寸与原方案不变。

### 最终实际结果

所有设备命令仅指向可丢弃的 `emulator-5580`，使用项目独立 AVD、`.lab` 包与无账号／无网络的固定原生计数页。Android 9 与 Android 15 均为 `320×640`、density `1`；不操作用户手机，不清空正式版或 Lab 的全部数据。保存的授权保持，Shizuku 重启仅使用管理器官方 native starter，没有写 Secure、appops 或代替用户授予权限。

| 系统与执行方式 | 速度、有限／无限与暂停 | 多点／独立参数 | 悬浮、关闭恢复与键盘 |
| --- | ---: | ---: | ---: |
| Android 9 无障碍 | 130 | 217 | 130 |
| Android 9 Shizuku | 133 | 218 | 131 |
| Android 15 Shizuku | 133 | 218 | 131 |

- 表内数字是完整通过的实际交互断言数。速度各比较两轮 `100ms` 与两轮 `1ms`，每轮必须准确送达 `40` 次真实点击并有限结束；另测三次 `200ms` 人工长度暂停和 `1ms/1ms/0` 无限模式，超过 `50` 次真实点击后仍运行、手动暂停后不续点。四轮真实计数要求未降低，没有失败重试。
- 最终频率只按计数页的真实时间计算 `39×1000/(末次时间−首次时间)`：Android 9 无障碍 `100ms` 为 `8.89／9.11` 次每秒、`1ms` 为 `60.09／55.71`；Android 9 Shizuku `100ms` 为 `6.93／7.06`、`1ms` 为 `25.39／25.18`；Android 15 最终处理完成模式 `100ms` 为 `7.69／7.87`、`1ms` 为 `36.79／42.81`。这些不是保证频率，也不能据此宣称所有真机或分身达到同样速度。
- 同一 Android 15 AVD 的旧实现四轮计数阶段准确送达 `40` 次，`1ms` 为 `13.79／13.97` 次每秒；随后旧运行器重连失败，整套旧检查没有记作通过。优化中间阶段的约 `16`、`29`、`49–52` 次每秒不是最终处理完成模式的频率，不能用来替代最终实测。
- 最终 Android 15 设置检查通过 `18` 条断言，实际保存深色／湖蓝、取消薄荷绿草稿、观察两个方向真正的 `0<progress<1` 页面交接，并查看真实目标悬浮配色。最终预览、图标栏与交接中间截图已查看，证据在 `build/qa/clicker-speed-v31-api35-shizuku-settings-final-evidence/`。
- 独立持久化检查通过 `128` 条断言且 `INSTRUMENTATION_CODE: -1`，使用唯一 Lab 测试偏好文件，验证外观持久化与方案不变、旧文档迁移及损坏数据不覆盖。日志 `build/qa/clicker-speed-v31-api28-storage-final.log`。它在旧系统实际输入测试结束后单独运行；后续现代系统检查使用新启动的独立 AVD，不把 Instrumentation 对服务连接的影响当作授权丢失。
- 纯 Java Debug／Release 各通过策略 `718`、启动状态 `81`、交互 `33`、多点 `46`、外观 `284`、窗口解析 `341` 条断言。Lab 编译与测试 APK 构建日志为 `build/qa/clicker-speed-v31-final-lab-checks.log`；最终旧系统补充输入处理等待后重新构建，日志 `build/qa/clicker-speed-v31-legacy-settle-build.log`。
- 最终普通 Debug 构建与现有 Debug／Release 检查通过，包含命名 `60`、启动与更新 `47`、上述六组连点检查、原生库提取和共享文件检查，日志 `build/qa/clicker-speed-v31-final-debug-build-retry.log`。首次命令使用了不存在的 `:app:testReleaseUnitTest`，在任务选择阶段失败，未执行测试；修正为现有 Release 检查任务后成功，原失败日志 `build/qa/clicker-speed-v31-final-debug-build.log` 保留。
- 最终普通 Debug APK 为 `build/qa/KongyeLocation-1.0.31-debug.apk`，SHA-256 `59d16d01998fff3c3168ba42da9ec9d2b74033a267fe757b96ca2355cf369ade`；独立包名 `com.kongye.sandbox.debug`、版本 `1.0.31／76`、`arm64-v8a` 与 `x86_64`、V2 签名和校验文件均验证，记录 `build/qa/clicker-speed-v31-final-debug-verify.txt`。完整交互在同源码最终 Lab 包执行，未宣称普通 Debug 或正式版已在用户手机运行。两套独立模拟器均已关闭。
- 旧系统失败试验日志保留：`build/qa/clicker-speed-v31-api28-shizuku-speed.log` 收到 `39/40` 次；单独改处理完成确认的 `build/qa/clicker-speed-v31-api28-shizuku-handled.log` 收到 `37/40` 次。增加旧系统 UP 后处理等待后，最终四轮都准确收到 `40` 次；失败不算通过，也没有用调度计数代替目标实际计数。超时看门逻辑经过源码检查，但没有故意冻结目标的设备试验。
- 本轮不修改虚拟化引擎或后台保活。既有 x86_64 `libva++.so new_faccessat+100` 分身启动崩溃限制仍保留，原生计数页通过不等于真实虚拟分身、ARM 手机或所有 ROM 兼容性通过。

最终实际日志：

- Android 9 无障碍：`build/qa/clicker-speed-v31-api28-accessibility-{speed,multipoint,overlay}.log`。
- Android 9 Shizuku：`build/qa/clicker-speed-v31-api28-shizuku-final.log`、`build/qa/clicker-speed-v31-api28-shizuku-{multipoint,overlay}-final.log`。
- Android 15 Shizuku：`build/qa/clicker-speed-v31-api35-shizuku-{speed,multipoint,overlay,settings}-final.log`；证据目录使用相同前缀并加 `-evidence/`。

### 可重复执行

```sh
python3 -I qa/ui-tools/check_clicker_speed.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku --require-direct --output build/qa/v31-shizuku-speed-evidence
python3 -I qa/ui-tools/check_clicker_multipoint.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku --output build/qa/v31-shizuku-points-evidence
python3 -I qa/ui-tools/check_clicker_overlay.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku --keyboard --output build/qa/v31-shizuku-overlay-evidence
python3 -I qa/ui-tools/check_clicker_settings.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --output build/qa/v31-settings-evidence
```

脚本要求已有的可见系统／Manager 授权，不安装或授予权限；`--require-direct` 防止把原有命令回退路径的结果当作直接输入提速结果。设置驱动只观察宿主自己的界面，QA 桥的文本补充只用于宿主设置，不读取目标页面文字。

---

## v1.0.30 前：圆角胶囊、无计数图标栏与最短默认（历史）

- 靠边入口改为完整 `18×36dp` 圆角胶囊，不绘制箭头或内圈，不裁切半个图标；完整 `48dp` 触摸窗保留，左右停靠外边距 `3dp`、上下 `6dp`。图标栏去掉计数行并同步缩短高度；键盘适配仍使用原窗口。
- 新配置默认按压 `1ms`、完成后间隔 `1ms`。旧当前配置、命名方案和点独立参数不强制提速，仍可按毫秒设置；`1000ms` 等于 `1s`。串行完成后调度、初次开始的窗口就绪等待、身份核验和不重试规则保留。
- 快速暂停补测实际复现：Shizuku 最短间隔下，`200ms` 的暂停按压后，调度从 `2` 继续跑到有限上限 `40`，探针收到 `39`；不能把有限结束误报成暂停成功。日志 `build/qa/clicker-capsule-fast-pause-test-3.log`。修复为按下时保存操作意图，运行时按下立即暂停、松手不再次执行；开始仍在有效松手时执行。单独补测三轮已确认 Shizuku 提前停止、松手不恢复，日志 `build/qa/clicker-capsule-fast-pause-test-fixed.log`。

### 最终源码检查与实际交互

- Debug／Release 纯 Java 检查分别通过：策略 `689`、启动状态 `81`、交互 `33`、多点 `40`、窗口解析 `341` 条断言；Debug／Release 编译与最终 Lab 打包成功。日志 `build/qa/clicker-capsule-lab-build-final.log`。
- 独立持久化／迁移检查通过 `124` 条断言且 `INSTRUMENTATION_CODE: -1`，日志 `build/qa/clicker-capsule-storage-test-final.log`。检查使用唯一测试偏好文件，验证新默认值并保留旧方案间隔、偏移和独立参数，不清空 Lab 或正式版数据。
- 实际验证的最终 Lab 包已从模拟器保留为 `build/qa/KongyeLocation-clicker-capsule-speed-lab-verified.apk`，仅在 Android 9、`320×640`、density `1` 的独立模拟器 `emulator-5580` 运行。所有设备命令指定此模拟器；保存的无障碍与 Shizuku 授权保持，Shizuku 重启只使用管理器官方 native starter，没有写 Secure、appops 或重新授予权限。
- 最终通过：无障碍速度与三轮 `200ms` 暂停 `122` 条（`build/qa/clicker-capsule-speed-accessibility-test-final.log`）；Shizuku 速度与三轮暂停 `121` 条（`build/qa/clicker-capsule-speed-shizuku-test-diagnostic.log`）；多点／独立参数无障碍 `217` 条（`build/qa/clicker-capsule-multipoint-accessibility-test-retry-2.log`）、Shizuku `220` 条（`build/qa/clicker-capsule-multipoint-shizuku-test-final.log`）；悬浮／关闭恢复／键盘无障碍 `130` 条、Shizuku `132` 条（`build/qa/clicker-capsule-overlay-{accessibility,shizuku}-test-final.log`）。对应证据目录使用相同前缀。
- 失败记录保留，不计作通过：无障碍首次展开录屏只有 `1` 帧；Shizuku 两次速度检查曾出现调度完成 `40` 次但探针收到 `39` 次。后续补测没有降低 `40` 次真实输入断言、没有加入失败重试或放宽输入核验。最终 Shizuku 四轮都准确收到 `40` 次，三轮暂停均提前停止且松手不恢复；自身标记的意外输入诊断计数四轮均为 `0`，没有据此宣称已定位先前漏点根因。Instrumentation 后系统服务连接丢失，仅重启独立模拟器恢复保存的授权；补测不使用 shell 授权。最初暂停补测还因模拟器达到运行时限退出而未执行，日志 `build/qa/clicker-capsule-fast-pause-test.log` 保留。
- 速度只统计探针的真实点击时间：每轮 `40` 次、相邻 `39` 个间隔，频率为 `39×1000/(末次时间−首次时间)`。最终无障碍 `100ms` 两轮为 `8.34／8.96` 次每秒；`1ms` 两轮为 `58.12／8.25`，中位间隔为 `17／19ms`，第二轮有明显系统停顿（P95 `621ms`），不隐去慢的一轮。最终 Shizuku `100ms` 两轮为 `4.29／4.28` 次每秒，`1ms` 为 `8.73／8.65`，中位间隔 `111／115ms`。最短设置不是固定频率或每秒 `1000` 次的保证，系统卡顿和目标应用处理速度会改变实际结果。
- 普通 Debug APK 为 `build/qa/KongyeLocation-clicker-capsule-speed-debug.apk`，SHA-256 `fa2575dc065a56ec094b8f7afeb2821cf42608557be0f0be2d37c8d70c0ffe41`，同目录有 `.sha256`；独立包名 `com.kongye.sandbox.debug`、版本 `1.0.29／74`、包含 `arm64-v8a` 与 `x86_64`，V2 签名与包信息验证通过，日志 `build/qa/clicker-capsule-final-debug-verify.txt`。最终普通 Debug 构建及 Debug／Release 命名 `60`、启动与更新 `47` 和上述连点纯 Java检查通过，日志 `build/qa/clicker-capsule-final-debug-build.log`；不覆盖正式版或其分身数据。
- 本轮未重测真实虚拟分身启动，不修改虚拟化引擎；下方既有 x86_64 guest 崩溃限制仍保留，原生计数页通过不代表所有分身或厂商设备都兼容。

### 可重复执行的实际检查

```sh
python3 -I qa/ui-tools/check_clicker_speed.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend accessibility --output build/qa/clicker-capsule-speed-accessibility-evidence-final
python3 -I qa/ui-tools/check_clicker_speed.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku --output build/qa/clicker-capsule-speed-shizuku-evidence-diagnostic
python3 -I qa/ui-tools/check_clicker_multipoint.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend accessibility --output build/qa/clicker-capsule-multipoint-accessibility-evidence-retry-2
python3 -I qa/ui-tools/check_clicker_overlay.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku --keyboard --output build/qa/clicker-capsule-overlay-shizuku-evidence-final
```

---

## `8d1fc2d`：选中点独立按压／间隔／偏移（上一轮）

### 最终实际执行结果

- 模型与迁移：方案文档升为版本 `4`；每个 `ClickerPoint` 可带独立 `pressDurationMs`、`intervalMs`、`offsetRadiusPx`，未配置时为 `null` 并继承方案全局默认；`clickCount` 仍是方案全局有限总次数。v1／v2 旧文档补充默认按压 `1ms`，保留原有间隔、次数和偏移；v3 文档保留全局按压／间隔／偏移且点继承，不虚构点独立参数；v4 保存点独立参数并可与 `null` 继承项混合往返。拖动点或删除其他点保留剩余点的独立参数；非法点参数读取失败且不覆盖原文档。
- 最终源码 Debug／Release 纯 Java 回归通过：连点策略 `659`、启动状态 `81`、交互 `33`、多点 `40`、窗口解析 `341` 条断言；日志 `build/qa/clicker-point-settings-final-checks-lab-build.log`。设备持久化／迁移检查 `PASS ClickerStorageCheck: 120 assertions passed`、`INSTRUMENTATION_CODE: -1`，日志 `build/qa/clicker-point-settings-storage-test-2.log`。首次存储检查失败日志 `build/qa/clicker-point-settings-storage-test.log` 保留，原因是测试夹具误用三参数 `withParameters` 把 `1` 当成间隔，修正夹具参数顺序后通过；早先多点脚本的三次失败日志也保留（变量 `point` 遮蔽函数、加载切换期间读取不存在字段、新方案行超出列表可视区），分别修正后通过。
- 最终 Lab 包（`build/qa/KongyeLocation-clicker-point-settings-lab-final.apk`）在 Android 9 模拟器 `emulator-5580` 两后端实际交互通过：
  - 多点无障碍 `PASS ClickerMultiPoint accessibility: 218 assertions`，日志 `build/qa/clicker-point-settings-multipoint-accessibility-test-final.log`，证据 `build/qa/clicker-point-settings-multipoint-accessibility-evidence-final/`。
  - 多点 Shizuku `PASS ClickerMultiPoint shizuku: 220 assertions`，日志 `build/qa/clicker-point-settings-multipoint-shizuku-test-final.log`，证据 `build/qa/clicker-point-settings-multipoint-shizuku-evidence-final/`。
  - 悬浮／关闭恢复／键盘无障碍 `130` 条、Shizuku `132` 条，日志 `build/qa/clicker-point-settings-overlay-accessibility-test-final.log`、`build/qa/clicker-point-settings-overlay-shizuku-test-final.log`，证据 `build/qa/clicker-point-settings-overlay-accessibility-evidence-final/`、`build/qa/clicker-point-settings-overlay-shizuku-evidence-final/`。
- **A/B 不同参数真实点击时刻**：实际通过悬浮设置配置点 A 为按压 `250ms`／间隔 `120ms`／偏移 `0px`，点 B 为按压 `100ms`／间隔 `300ms`／偏移 `6px`，全局有限次数 `4`、全局默认仍为 `1ms/100ms/0px`。四次真实点击顺序均 `A→B→A→B`，有限次数后停止不续点；`run-complete-state.json` 记录的相邻点击时间差：
  - 无障碍：`[242, 554, 224] ms`（`A→B` 约 `120+100=220ms`，`B→A` 约 `300+250=550ms`）。
  - Shizuku：`[420, 707, 365] ms`（含每次固定 shell 输入进程与窗口快照开销，但 `A→B` 明显短于 `B→A`，满足各自按压+完成后间隔）。
- 悬浮设置实测：选中 A 打开时显示全局继承 `1/100/0`，编辑为 `250/120/0` 另存后 B 仍显示 `1/100/0` 且 `ownParameters=false`；关闭后选中 B 打开仍为 `1/100/0`，编辑为 `100/300/6` 保存／更新后 A 保持 `250/120/0`、B 为 `100/300/6`、全局默认与次数不变；修改 B 未保存后从列表加载恢复两点独立参数；再次另存复制方案仍保留 A/B 独立参数。随后真实点击、拖动 A 与删除 B 均保留剩余点独立参数。证据截图已逐张查看（`floating-settings-point-a-open.png`、`floating-settings-point-b-open.png`、`floating-settings-point-b-updated.png`、`floating-settings-loaded.png`、`run-complete-compact.png`、`point-parameters-preserved.png` 等）。
- 调度与输入实现：`ClickerScheduler.Result` 增加兼容默认方法 `completed(long nextIntervalMs)`，旧 `completed()` 调用继续使用启动间隔；无障碍手势与 Shizuku 都按 `pointForCompleted(completed)` 取当前点有效按压／偏移，完成回调传入当前完成点有效间隔，下一手势才按完成计数取下一个点；暂停仍保留未完成手势锁，失败／取消不重试不补点，无重叠。Shizuku 仍只使用固定 typed argv，调用当前点按压时长，原 UID／焦点 owner UID／组件／token／窗口／任务／进程／用户核验未放宽。
- **真实虚拟分身仍未通过**：最终 Lab 包再次尝试两种后端真实固定 guest，均在 x86_64 `libva++.so new_faccessat+100` 出现 `SIGSEGV / SEGV_ACCERR`，目标未打开；证据 `build/qa/clicker-point-settings-guest-evidence/`（`a11y-logcat.txt`、`shizuku-logcat-2.txt`、截图）。没有盲改引擎、没有放宽目标核验，不宣称真实分身通过。
- 新普通 Debug APK（不带 `labBuild`）：`build/qa/KongyeLocation-clicker-compact-point-settings-debug.apk`，SHA-256 `34f0bb37d3188a369ce3523616bb9945fbef3a6cdc5bc1cf27d692507cef1165`，同目录 `.sha256`；包名 `com.kongye.sandbox.debug`、版本 `1.0.29`／`74`、含 `arm64-v8a` 与 `x86_64`、build-tools `37.0.0` `apksigner` V2 校验通过，校验记录 `build/qa/clicker-point-settings-final-debug-verify.txt`；已实际安装确认版本，不覆盖旧 Lab／正式版或正式数据。
- 本轮仅操作独立模拟器 `emulator-5580`，全部设备命令指定 `-s emulator-5580`，测试结束后已关闭模拟器。系统会话重启后保存的无障碍授权自动连接，Shizuku 用管理器 APK 官方 starter 重启，未写入 Secure、appops 或重新授权。

### 本轮检查命令

```sh
bash ./gradlew :app:checkDebugClickerPolicy :app:checkReleaseClickerPolicy \
  :app:checkDebugClickerLifecycle :app:checkReleaseClickerLifecycle \
  :app:checkDebugClickerInteraction :app:checkReleaseClickerInteraction \
  :app:checkDebugClickerPoints :app:checkReleaseClickerPoints \
  :app:checkDebugClickerShellWindows :app:checkReleaseClickerShellWindows \
  :app:compileDebugJavaWithJavac :app:compileReleaseJavaWithJavac \
  :app:assembleDebug -Pkongye.labBuild=true --console=plain
python3 -I qa/ui-tools/check_clicker_multipoint.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend accessibility \
  --output build/qa/clicker-point-settings-multipoint-accessibility-evidence-final
python3 -I qa/ui-tools/check_clicker_multipoint.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku \
  --output build/qa/clicker-point-settings-multipoint-shizuku-evidence-final
python3 -I qa/ui-tools/check_clicker_overlay.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend accessibility --keyboard \
  --output build/qa/clicker-point-settings-overlay-accessibility-evidence-final
python3 -I qa/ui-tools/check_clicker_overlay.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku --keyboard \
  --output build/qa/clicker-point-settings-overlay-shizuku-evidence-final
```

---

## 上一轮：紧凑控制栏、常驻点位、悬浮设置与按压时长

### 最终实际执行结果

- 最终源码 Debug／Release 纯 Java 回归全部通过：连点策略 `618`、启动状态 `81`、交互 `33`、多点 `26`、窗口解析 `341` 条断言；Debug／Release Java 编译及 Lab 打包成功。日志 `build/qa/clicker-compact-final-checks-lab-build.log`。设备持久化与迁移检查 `PASS ClickerStorageCheck: 79 assertions passed`、`INSTRUMENTATION_CODE: -1`，日志 `build/qa/clicker-compact-storage-test-4.log`。
- 最终 Lab 包在 Android 9（320×640、density 1、`emulator-5580`）上两后端实际交互全部通过：
  - 多点／常驻点／动画／按压时长／悬浮设置：无障碍 `PASS ClickerMultiPoint accessibility: 186 assertions`，日志 `build/qa/clicker-compact-multipoint-accessibility-test-final-2.log`，证据 `build/qa/clicker-compact-multipoint-accessibility-evidence-final-2/`；Shizuku `PASS ClickerMultiPoint shizuku: 188 assertions`，日志 `build/qa/clicker-compact-multipoint-shizuku-test-final.log`，证据 `build/qa/clicker-compact-multipoint-shizuku-evidence-final/`。两后端均实际送达 `A→B→A→B` 四次点击，加载方案按压 `250ms`／间隔 `120ms`／偏移 `6px` 后点击间隔满足按压加间隔，有限次数后停止且不自动续点；宿主与目标 PID 保持不变。
  - 悬浮入口／窄栏拖动／关闭恢复／长按底部关闭／左右靠边／键盘：无障碍 `PASS real ClickerOverlay accessibility: 130 assertions`，日志 `build/qa/clicker-compact-overlay-accessibility-test-final.log`，证据 `build/qa/clicker-compact-overlay-accessibility-evidence-final/`；Shizuku `PASS real ClickerOverlay shizuku: 132 assertions`，日志 `build/qa/clicker-compact-overlay-shizuku-test-final.log`，证据 `build/qa/clicker-compact-overlay-shizuku-evidence-final/`。两后端均验证收起后点位常驻、键盘显示时窄栏临时压缩并保留入口／点位、隐藏后恢复原位置且控制窗不重建、宿主／目标 PID 与授权保持。
- 已实际逐张查看最终证据截图，以及展开录屏、点位创建／选中／删除录屏、开始／暂停图标切换录屏的抽帧和放大拼图：创建点从透明小圆放大淡入，删除点缩小淡出后再移除，剩余点序号渐变重排，选中环和内部遮罩从当前帧平滑变化；开始／暂停图标有过渡，窄栏可拖动且不自动收起，键盘显示／隐藏控制窗不闪烁。录屏解码帧数：无障碍展开 `249`、点位 `433`、开始暂停 `39`；Shizuku 展开 `75`、点位 `130`、开始暂停 `245`。
- **真实虚拟分身仍未通过**：两种后端分别通过固定 `prepare-guest` + 固定探针与 `ShortcutLaunchActivity→LoadingActivity→VActivityManager` 真实派发，guest 均在 x86_64 `libva++.so new_faccessat+100` 发生 `SIGSEGV / SEGV_ACCERR`，目标未打开，没有验证分身点击。新证据 `build/qa/clicker-compact-guest-evidence/`（含 `logcat-after-8s.txt`、`shizuku-logcat-after-8s.txt`、截图与状态）；没有盲改引擎、没有放宽目标核验，也不把原生计数页通过当作真实分身通过。
- 最终普通 Debug APK（不带 `labBuild`）：`build/qa/KongyeLocation-clicker-compact-tested-debug.apk`，SHA-256 `1d2353638d6c35cb5f8cacab5863f2005237ff1b00101d33206ed87910f8f437`，同目录 `.sha256`。包名 `com.kongye.sandbox.debug`，版本 `1.0.29`／`74`，包含 `arm64-v8a` 与 `x86_64`，build-tools `37.0.0` `apksigner` V2 签名校验通过；校验记录 `build/qa/clicker-compact-final-debug-verify.txt`。已实际安装普通 Debug 并确认版本与独立包名，未覆盖正式包或清除任何正式版／分身数据；完整交互在最终源码构建的 Lab 变体 `build/qa/KongyeLocation-clicker-compact-lab-final.apk` 上执行。

### 本轮实现与复现记录

- **目标其他控件点击误隐藏复现与修复**：固定探针新增「其他控件」，点按时发出真实同包 `TYPE_WINDOW_STATE_CHANGED`（非 Activity 类）。在旧 `fcb1578` Lab 包上实际复现：点击该控件后 `visible=false`、`markers=[]`、状态变为目标窗口未能确认，探针 `control` 计数增加；证据 `build/qa/clicker-compact-baseline-repro/`（`new-probe-after-other.txt`、截图与日志）。修复后只在当前实际前台窗口与完整目标身份（虚拟分身含任务／占位／进程／用户）核验成功时忽略同目标非 Activity 控件事件；其他应用或系统对话框仍触发暂停。最终两后端脚本都点击该控件并验证面板与点位保持。
- **点位常驻与过渡**：点位窗口与面板展开／收起解耦，收起后仍显示且可拖动；将点拖到原面板区域后再次展开仍保留该点并重新避让。点改为细圆环、低透明度深色遮罩、居中白色序号，不再有边角编号／加号；删除只让被删窗口淡出再移除，其余点窗口复用并渐变重排序号，选中变化使用 `ValueAnimator` 从当前值插值。
- **窄竖向图标栏**：宽度 `56dp`，六个 `48dp` 宽按钮（开始／暂停合并、添加点、删除选中点、设置、收起、关闭），顶部有拖动把手和唯一数字点击计数；无长状态文案／文本按钮，保留 `contentDescription` 和长按提示。开始／暂停图标切换、按下缩放与高亮均带过渡。拖动窄栏只更新位置并在松手保存，不再调用 `collapse()`；长按拖到底部仍可关闭。键盘出现时同一面板窗口按安全区临时压缩按钮高度，隐藏后在同一窗口恢复，窗口数量不增加。
- **半隐藏入口**：重新调整圆半径、内圈、箭头、图标和内外边距；仍保留完整 `48dp` 触摸窗和半隐藏靠边视觉，展开／收起继续使用 180ms／140ms 淡入缩放位移动画。
- **悬浮设置与按压时长**：设置按钮打开非焦点悬浮窗口（不跳回宿主 `ClickerSettingsActivity`，目标保持焦点且 Shizuku 窗口快照仍可核验）；明确显示「按压时长（毫秒，1–2000）」「完成后间隔」「偏移半径」「有限次数」，内置数字键盘；支持加载方案、保存／更新当前方案、另存方案。方案文档版本升为 3，v1／v2 旧文档补充默认按压 `1ms`，保留已保存的间隔、次数与偏移，以及旧单点／多点迁移与有限总次数语义。无障碍手势使用 `pressDurationMs`；Shizuku 1ms 保持固定 `input tap`，更长按压使用固定参数静止 `input swipe x y x y duration`，命令超时 `max(1500ms, duration+1500ms)` 上限 `5000ms`，结果超时覆盖按压且仍有上限；保留 caller UID、focused owner UID、组件、token、窗口／虚拟任务／进程／用户核验，暂停保留未完成手势锁不重叠。
- **本轮失败与修正记录**：首次多点脚本在第二次收起后立刻点击仍处于收起过渡的入口导致未展开，脚本改为等待 `transitioning=false` 后通过；首次悬浮脚本因沿用上一场景两点配置而按单点等待失败，脚本改为展开前先固定 `prepare` 后通过；键盘安全区高度 322dp 小于原 351dp 面板导致越界，改为同一窗口自适应压缩并恢复后通过；点位创建动画曾因窗口尚未 attach 被跳过，移除该门控后由抽帧确认真实缩放淡入；持久化检查曾因测试上下文为空及旧版本夹具残留按压字段失败，修正 `ClickerStore` 空上下文回退、旧版解码固定默认 `1ms` 和测试上下文后 `79` 条通过；检查期间无障碍系统绑定在一次 Instrumentation 后未自动重连，重启可丢弃模拟器后保存授权仍生效并自动连接，未写入 Secure 或重新授权；Shizuku 服务重启后仅用管理器 APK 官方 `lib/x86_64/libshizuku.so` 启动，Manager 授权保持。旧失败日志与目录均保留，未计作通过。

### 本轮检查命令

```sh
bash ./gradlew :app:checkDebugClickerPolicy :app:checkReleaseClickerPolicy \
  :app:checkDebugClickerLifecycle :app:checkReleaseClickerLifecycle \
  :app:checkDebugClickerInteraction :app:checkReleaseClickerInteraction \
  :app:checkDebugClickerPoints :app:checkReleaseClickerPoints \
  :app:checkDebugClickerShellWindows :app:checkReleaseClickerShellWindows \
  :app:compileDebugJavaWithJavac :app:compileReleaseJavaWithJavac \
  :app:assembleDebug -Pkongye.labBuild=true --console=plain

python3 -I qa/ui-tools/check_clicker_multipoint.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend accessibility \
  --output build/qa/clicker-compact-multipoint-accessibility-evidence-final-2
python3 -I qa/ui-tools/check_clicker_multipoint.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku \
  --output build/qa/clicker-compact-multipoint-shizuku-evidence-final
python3 -I qa/ui-tools/check_clicker_overlay.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend accessibility --keyboard \
  --output build/qa/clicker-compact-overlay-accessibility-evidence-final
python3 -I qa/ui-tools/check_clicker_overlay.py --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5580 --backend shizuku --keyboard \
  --output build/qa/clicker-compact-overlay-shizuku-evidence-final
```

脚本仅调用固定 Lab 包、DUMP 保护的固定接收器与固定原生计数探针，拒绝非模拟器；所有设备操作仅使用 `-s emulator-5580`，未操作其他设备或正式版。本轮启动的模拟器任务 ID 为 `b8o4wm1u2`。

---

## `fcb1578` 上一轮：多点、透明标记、面板过渡与 Shizuku 客户端／分身修正

`fcb1578` 实现阶段仅检查源码；在后续实际测试请求中，已构建并运行独立 Lab 包，不能把下方历史结果与本次验证混用。

### 当前实际执行结果

- Debug／Release 分别通过多点 `25`、策略 `611`、启动状态 `81`、交互 `33`、窗口解析 `341` 条断言；初始构建与最终普通 Debug 构建成功。日志 `build/qa/clicker-multipoint-initial-lab-build.log`、`build/qa/clicker-multipoint-final-debug-build.log`。
- Android 9 独立模拟器：多点无障碍与 Shizuku 各通过 `95` 条真实交互，固定按钮顺序均为 `A→B→A→B`、有限次数后停止；增加、选择、删除点位与一个点的删除禁用状态均通过。日志 `build/qa/clicker-multipoint-accessibility-test-v3.log`、`build/qa/clicker-multipoint-shizuku-test.log`。原悬浮／关闭恢复／键盘回归两种方式各通过 `94` 条：`build/qa/clicker-multipoint-overlay-accessibility-test.log`、`build/qa/clicker-multipoint-overlay-shizuku-test.log`。
- 已查看透明标记、实际面板与键盘恢复截图，以及展开／收起录屏的抽帧拼图。录屏分别解码出 `373`／`371` 帧；这些数字是总解码帧数，不是动画断言数，真实中间过渡由截图和录屏观察确认。证据 `build/qa/clicker-multipoint-accessibility-evidence-v3/`、`build/qa/clicker-multipoint-shizuku-evidence/`。先前两轮无障碍驱动分别在测试点布局与最后打印变量处失败，日志保留，最终 v3 完整通过。
- Shizuku Manager 实际显示 `Authorized 1 application`，管理列表含 `com.kongye.sandbox.lab` 且开关开启；截图 `build/qa/clicker-multipoint-shizuku-manager-evidence/manager-start.png`、`manager-after-tap.png`。更新 Lab 后 SDK／悬浮窗授权保留。真实分身试验中的 Lab force-stop 后，无障碍已通过可见系统 UI 重新开启，没有写入 Secure。
- **真实虚拟分身未通过**：固定探针安装到专用 Lab 虚拟用户 `连点器测试`，通过 `ShortcutLaunchActivity→LoadingActivity→VActivityManager` 真实派发。两种后端的 guest 均在 x86_64 `libva++.so new_faccessat+100` 出现 `SIGSEGV / SEGV_ACCERR`，目标未成功打开，没有验证分身点击。证据 `build/qa/clicker-multipoint-guest-evidence/logcat-after-timeout.txt`、`logcat-shizuku-launch.txt`；没有盲改引擎，也没有把原生计数页通过计作真实分身通过。
- 最终普通 Debug APK：`build/qa/KongyeLocation-clicker-multipoint-tested-debug.apk`，包名 `com.kongye.sandbox.debug`，版本 `1.0.29`／`74`，包含 `arm64-v8a` 与 `x86_64`，V2 签名和 SHA-256 校验通过；同目录有 `.sha256`。校验记录 `build/qa/clicker-multipoint-final-debug-verify.txt`。模拟器实际安装了该普通 Debug 并检查包名与数据隔离；完整交互在 Lab 变体上进行，不声称普通 Debug 已重新运行整套授权交互。正式包及用户手机未被操作。

### 实现内容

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

计数页上的真实面板过渡、透明标记、增加／删除点及键盘恢复已完成验证；32 点上限由模型检查覆盖，未进行 32 点整组设备运行。真实虚拟分身因本机既有 x86_64 引擎崩溃未通过，仍需在兼容的 ARM／具体厂商设备上验证；没有操作用户手机。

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

必须同时看到 `PASS ClickerStorageCheck` 与 `INSTRUMENTATION_CODE: -1`。v1.0.31 已通过 `128` 条断言，日志见顶部最终实际执行结果；持久化检查与纯 Java 策略检查、实际服务交互分别记录。

设备交互检查重点：

- 新安装默认关闭；仅打开设置不授权无障碍、不开始点击。
- 启用但未授权时，首屏提供系统入口和准确的正式／调试／测试服务名称；已授权待连接不等于未授权。系统允许时直达详情，受保护时回到公开列表；不反复申请，不用 Shizuku 绕过。撤销授权立即不可运行。
- 从宿主打开目标应用后显示控制，不自动开始；其他应用与宿主主页／设置不允许点击。
- 默认完整圆角胶囊靠边，整个 48dp 入口可点按／拖动；点击展开、手动收起，不再闲置自动收起。长按拖动时底部关闭目标出现，松手关闭本次会话。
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
