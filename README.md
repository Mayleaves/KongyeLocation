# 空叶定位

[下载最新版 APK](https://github.com/Mayleaves/KongyeLocation/releases/latest) · [软件截图](#软件截图) · [更新日志](docs/CHANGELOG.md) · [历史版本](https://github.com/Mayleaves/KongyeLocation/releases)

空叶定位（KongyeLocation）是一款免 Root 的 Android 应用多开与虚拟定位工具。将已安装的应用或本地 APK 导入独立空间后，可以分别为每个应用和分身选择位置，也可以随时恢复真实位置。

## 软件截图

| 浅色首页 | 深色首页 | 地图选点 | 设置与备份 |
| :---: | :---: | :---: | :---: |
| [![浅色模式下的应用卡片和位置状态](docs/screenshots/home-light.png)](docs/screenshots/home-light.png) | [![深色模式下的应用卡片和位置状态](docs/screenshots/home-dark.png)](docs/screenshots/home-dark.png) | [![在高德地图上选择上海虹桥站并查看收藏地址](docs/screenshots/location.png)](docs/screenshots/location.png) | [![外观、常用地址、本地备份和 WebDAV 设置](docs/screenshots/settings.png)](docs/screenshots/settings.png) |

截图来自 v1.0.12 的 Android 模拟器演示环境。点击图片可查看原图。

## 核心功能

- **免 Root 应用独立定位**：基于应用虚拟化容器拦截并隔离 GPS / Network / Fused 位置回调、Wi-Fi 扫描与基站信息，不同应用与不同分身可同时使用互不干扰的独立坐标，随时一键恢复真实位置。
- **应用多开分身**：支持从本机多选批量导入（含 Split APK 分包应用）或导入本地 APK，并可为任意已导入应用创建「分身1、分身2…」独立空间，各自独立数据与定位。
- **分身名称、图标与手机桌面入口**：长按卡片可单独重命名、选择自定义图片图标或恢复原图。名称编号默认隐藏，可在重命名时勾选显示；图标不自动加编号。桌面快捷方式打开指定分身，保存外观后更新已有入口；名称与编号显示设置包含在本地与 WebDAV 备份中。
- **沉浸式高德地图选点**：支持标准图、卫星图、清新图三套国内高速瓦片图层秒切，支持双指无级缩放、惯性滑动、实时逆地理编码与中英文地名模糊检索，自动完成 GCJ-02 与 WGS-84 坐标转换。
- **常用地址收藏夹**：支持在地图选点时一键收藏常去地点、修改备注名称、删除收藏，并可在首页或长按应用菜单中一键套用。
- **全应用日夜模式与动态桌面图标**：提供暗色模式（默认暮色深蓝）、纯白亮色模式（`#FFFFFF`）与跟随系统三档主题；首页、任意门顶栏、地图选点页与弹窗全链路适配，并自动联动切换深浅色桌面图标。
- **实时消息提醒与双重未读红点**：过滤无意义后台常驻通知，仅在空间内应用收到真实消息时弹出提醒，并在应用卡片与桌面图标同步显示未读红点。
- **沙盒虚拟存储与系统分享互通**：原生 `libc` IO 重定向补全 `open`/`openat`/`fopen`/`opendir`/`faccessat`/`statx` 等入口，支持通过 `ShadowFileProvider` 调起外部阅读器查看文档，也支持从系统「分享」或「用其他应用打开」将单/多文件、文字或链接直接转交至空间内应用及分身。
- **本地备份与 WebDAV 云备份**：支持免额外权限的本地 SAF JSON 备份导出、导入与删除，以及坚果云、Alist、Nextcloud、群晖 NAS 等 WebDAV 云端上传、恢复、云端备份删除与配置清除。
- **开屏动画开关**：默认显示任意门开屏动画，可在设置中关闭后直接进入首页，不影响分身初始化、权限和定位。
- **应用内更新与公告**：设置中手动检查 GitHub Releases，显示检查中、已是最新版、发现更新或请求失败；支持失败重试、当前版本公告和更新历史，保持现有明暗主题。调试版只查看正式版信息，不覆盖正式版。

## 下载与安装

在[最新发行版](https://github.com/Mayleaves/KongyeLocation/releases/latest)的附件中下载 `KongyeLocation-版本号.apk`。已安装同签名版本时可直接覆盖更新。校验文件与 APK 在同一页面。

- 支持 Android 8.0 及以上系统，安装包包含 `arm64-v8a` 和 `x86_64` 两种架构。
- 应用包名为 `com.kongye.sandbox`。不同设备和应用版本的兼容性可能有所不同。
- 应用数据与位置配置默认保存在本机，云备份需要自行配置 WebDAV 服务。

## 设置分身名称、图标与桌面快捷方式

1. 长按首页分身卡片，选择「重命名」，输入名称并保存。「显示分身编号」默认不勾选；勾选后才显示该分身编号，不影响其他分身。可以恢复原应用名称，不改变账号数据或定位。
2. 在长按菜单中选择「自定义图标」→「选择图片」，使用系统文件选择器选图，自动居中裁成正方形后保存。支持恢复原应用图标，无需允许全部照片访问。图片保存在本应用私有目录，删除原图片不会使图标丢失；目前图片本身不包含在定位备份中。
3. 选择「添加到手机桌面」查看当前名称和图标预览。面板提供「开启桌面快捷方式权限」入口；部分手机需要在本应用的系统信息页中允许该权限。返回后选择「请求添加」，再在桌面弹窗中确认。图标使用原图或自定义图片，不叠加分身编号。
4. 已有同一分身的快捷方式时会更新图标和名称，不重复创建。收到系统确认后才提示添加成功；未收到确认时会提示检查权限或重试，不把取消或等待直接判定为权限拒绝。旧入口若仍显示之前的编号，可保存一次名称设置或重新请求添加来更新；桌面文字和图片刷新可能有延迟。

桌面图标是空叶定位提供的快捷方式，不是另一个独立安装的 APK。它不会使分身免于系统的后台进程回收。

## 开屏、更新与后台运行

- **设置 → 外观 → 开屏动画**：默认开启，关闭后直接进入首页。启动入口背景与所选主题一致，主页交接不重复显示启动预览或播放额外切换动画；必要的系统启动背景和初始化仍保留。此选择包含在备份中。
- **暗色与亮色切换**：首页和设置中使用圆形展开过渡，不重建当前 Activity；遵循系统关闭动画的设置。更新弹窗和状态变化也有布局过渡，长说明可以滚动，主要操作按钮保持可见。
- **设置 → 关于与更新 → 检查更新**：立即读取 GitHub Releases，显示检查结果。失败可重试或查看历史，关闭弹窗会取消当前检查。
- **更新公告**：查看当前版本说明；网络记录不可用时显示内置公告并标明来源。已读的同一版本不会自动重复提示。
- **权限检测与设置**：显示定位、通知、照片、相机、麦克风等当前系统状态，说明用途并提供清楚的设置按钮。桌面快捷方式的厂商开关无法统一查询时会提示到系统中确认，不假称已授权。
- **后台运行设置与保活说明**：电池优化豁免不等于进程永不退出。部分系统可在最近任务中长按、打开菜单或下拉应用卡片，点锁形图标锁定，主要用于避免一键清理；没有此入口时无需操作。没有新增常驻服务或自动重启分身。

## 从源码构建

项目基于 [ISEKHON/VirtualApp](https://github.com/ISEKHON/VirtualApp)（commit `b3c634a`）开发并保留上游许可与组件声明。构建需要 Android SDK、NDK r21e 与 JDK 17+。

在项目根目录执行：

```bash
./gradlew :lib:compileDebugJavaWithJavac --rerun-tasks
./gradlew :app:assembleDebug
```

Windows 路径含空格时可通过 `-Pkongye.nativeRoot=<8.3短路径>` 传递给 `ndk-build`：

```bat
gradlew.bat :app:assembleDebug -Pkongye.nativeRoot=<short-path>
```

### Debug 与 Release 的安装隔离

- 普通 Debug：包名 `com.kongye.sandbox.debug`，桌面名称「空叶定位（调试）」，使用调试签名。可与正式版同时安装，分身、配置和私有数据分别保存，不会覆盖正式版；Android 8–10 的测试虚拟存储也使用测试包私有目录，正式版保留既有目录不迁移。
- 独立回归测试 Debug：加 `-Pkongye.labBuild=true`，包名 `com.kongye.sandbox.lab`，保留「空叶定位（测试）」入口。若存在 `signing/lab-signing.p12` 使用该测试签名，否则使用默认调试签名。
- Release：始终使用已发布的包名 `com.kongye.sandbox`，不受 `kongye.labBuild` 影响；使用原发布签名，不回退至测试或调试签名。密钥路径可通过 `KONGYE_RELEASE_KEYSTORE_PATH` 指定，未指定时读取 `signing/kongye-original.p12`；签名密码与别名通过环境提供。GitHub Actions 从 Repository Secrets 还原密钥，仅正式标签触发签名发布。配置见 [正式发布说明](qa/release/README.md)。

```sh
# 可与正式版并存的普通调试包
bash ./gradlew :app:assembleDebug
# 使用原包名和原签名，保留正式版数据进行升级
bash ./gradlew :app:assembleRelease
```

Debug 产物位于 `app/build/outputs/apk/debug/app-debug.apk`，Release 产物位于 `app/build/outputs/apk/release/app-release.apk`。正式版覆盖升级必须同时满足包名一致、发布证书一致、版本号不低于已安装版本。签名不匹配时不要卸载正式版；应使用独立 Debug 包测试，或找回原发布密钥后重新构建 Release。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `app/` | 宿主应用：任意门首页、日夜主题系统、开屏动画、高德地图选点、地址收藏、本地/WebDAV 备份与设置页 |
| `lib/` | 核心虚拟化引擎：Java 系统服务代理、虚拟定位与基站隔离、通知/角标桥接、虚拟存储与 C/C++ 原生 IO 重定向（`libva++.so`） |
| `probe/` | 内置只读定位、存储与窗口上下文自检探针模块 |

## 许可与致谢

本项目底层虚拟化引擎基于 [VirtualApp](https://github.com/asLody/VirtualApp) 与 [ISEKHON/VirtualApp](https://github.com/ISEKHON/VirtualApp) 演进，相关授权与原始许可文件保留在 [LICENSE](LICENSE) 中。
