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
- **分身名称与手机桌面入口**：长按卡片可为每个应用和分身单独重命名、恢复原名，或为指定分身添加手机桌面快捷方式。改名会同步更新已有快捷方式；名称也包含在本地与 WebDAV 备份中。
- **沉浸式高德地图选点**：支持标准图、卫星图、清新图三套国内高速瓦片图层秒切，支持双指无级缩放、惯性滑动、实时逆地理编码与中英文地名模糊检索，自动完成 GCJ-02 与 WGS-84 坐标转换。
- **常用地址收藏夹**：支持在地图选点时一键收藏常去地点、修改备注名称、删除收藏，并可在首页或长按应用菜单中一键套用。
- **全应用日夜模式与动态桌面图标**：提供暗色模式（默认暮色深蓝）、纯白亮色模式（`#FFFFFF`）与跟随系统三档主题；首页、任意门顶栏、地图选点页与弹窗全链路适配，并自动联动切换深浅色桌面图标。
- **实时消息提醒与双重未读红点**：过滤无意义后台常驻通知，仅在空间内应用收到真实消息时弹出提醒，并在应用卡片与桌面图标同步显示未读红点。
- **沙盒虚拟存储与系统分享互通**：原生 `libc` IO 重定向补全 `open`/`openat`/`fopen`/`opendir`/`faccessat`/`statx` 等入口，支持通过 `ShadowFileProvider` 调起外部阅读器查看文档，也支持从系统「分享」或「用其他应用打开」将单/多文件、文字或链接直接转交至空间内应用及分身。
- **本地备份与 WebDAV 云备份**：支持免额外权限的本地 SAF JSON 备份导出、导入与删除，以及坚果云、Alist、Nextcloud、群晖 NAS 等 WebDAV 云端上传、恢复、云端备份删除与配置清除。
- **应用内检查更新与更新历史**：支持自动检测 GitHub Releases 新版本提示、弹窗进度条本地下载安装，以及支持关键词检索、翻页浏览与 GitHub 仓库直达的版本更新历史。

## 下载与安装

在[最新发行版](https://github.com/Mayleaves/KongyeLocation/releases/latest)的附件中下载 `KongyeLocation-版本号.apk`。已安装同签名版本时可直接覆盖更新。校验文件与 APK 在同一页面。

- 支持 Android 8.0 及以上系统，安装包包含 `arm64-v8a` 和 `x86_64` 两种架构。
- 应用包名为 `com.kongye.sandbox`。不同设备和应用版本的兼容性可能有所不同。
- 应用数据与位置配置默认保存在本机，云备份需要自行配置 WebDAV 服务。

## 给分身命名与添加桌面快捷方式

1. 在空叶定位首页长按要操作的分身卡片，选择「重命名」，输入名称并保存。每个分身分别保存名称，不会修改原应用或账号数据；在同一面板内可恢复原应用名称。
2. 再次长按该卡片，选择「添加到手机桌面」，在手机桌面的系统弹窗中确认。不同分身会获得不同的图标入口，点击即可打开对应分身。
3. 已有同一分身的快捷方式时会更新名称，不重复创建。若桌面不支持、无法发起添加请求或名称更新受限，应用会提示；取消系统弹窗不会显示添加成功。

桌面图标是空叶定位提供的快捷方式，不是另一个独立安装的 APK。它不会使分身免于系统的后台进程回收。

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

构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。若本地存在 `signing/kongye-original.p12` 将自动使用本地签名，否则自动回退至默认调试签名。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `app/` | 宿主应用：任意门首页、日夜主题系统、开屏动画、高德地图选点、地址收藏、本地/WebDAV 备份与设置页 |
| `lib/` | 核心虚拟化引擎：Java 系统服务代理、虚拟定位与基站隔离、通知/角标桥接、虚拟存储与 C/C++ 原生 IO 重定向（`libva++.so`） |
| `probe/` | 内置只读定位、存储与窗口上下文自检探针模块 |

## 许可与致谢

本项目底层虚拟化引擎基于 [VirtualApp](https://github.com/asLody/VirtualApp) 与 [ISEKHON/VirtualApp](https://github.com/ISEKHON/VirtualApp) 演进，相关授权与原始许可文件保留在 [LICENSE](LICENSE) 中。
