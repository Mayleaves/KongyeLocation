# 空叶定位

[下载APK](https://github.com/Mayleaves/KongyeLocation/releases/latest) · [发行版列表](https://github.com/Mayleaves/KongyeLocation/releases)

推开任意门，瞬息穿越山海。

空叶定位（KongyeLocation）是一款免 Root 的 Android 应用独立虚拟定位与多开空间工具。支持将本机已安装应用或本地 APK 导入独立容器，为每个应用及分身单独指定虚拟坐标、自由切换真实位置，无需开启系统「模拟位置」或获取 Root 权限。

- 支持 Android 8.0 及以上系统，已适配 Android 11–17 权限、存储重定向、系统分享桥接与通知角标机制。
- 包名：`com.kongye.sandbox`。
- 所有应用数据与位置配置保存在本机；云备份由用户自行配置 WebDAV 服务。

## 核心功能

- **免 Root 应用独立定位**：基于应用虚拟化容器拦截并隔离 GPS / Network / Fused 位置回调、Wi-Fi 扫描与基站信息，不同应用与不同分身可同时使用互不干扰的独立坐标，随时一键恢复真实位置。
- **应用多开分身**：支持从本机多选批量导入（含 Split APK 分包应用）或导入本地 APK，并可为任意已导入应用创建「分身1、分身2…」独立空间，各自独立数据与定位。
- **沉浸式高德地图选点**：支持标准图、卫星图、清新图三套国内高速瓦片图层秒切，支持双指无级缩放、惯性滑动、实时逆地理编码与中英文地名模糊检索，自动完成 GCJ-02 与 WGS-84 坐标转换。
- **常用地址收藏夹**：支持在地图选点时一键收藏常去地点、修改备注名称、删除收藏，并可在首页或长按应用菜单中一键套用。
- **全应用日夜模式与动态桌面图标**：提供暗色模式（默认暮色深蓝）、纯白亮色模式（`#FFFFFF`）与跟随系统三档主题；首页、任意门顶栏、地图选点页与弹窗全链路适配，并自动联动切换深浅色桌面图标。
- **实时消息提醒与双重未读红点**：过滤无意义后台常驻通知，仅在空间内应用收到真实消息时弹出提醒，并在应用卡片与桌面图标同步显示未读红点。
- **沙盒虚拟存储与系统分享互通**：原生 `libc` IO 重定向补全 `open`/`openat`/`fopen`/`opendir`/`faccessat`/`statx` 等入口，支持通过 `ShadowFileProvider` 调起外部阅读器查看文档，也支持从系统「分享」或「用其他应用打开」将单/多文件、文字或链接直接转交至空间内应用及分身。
- **本地备份与 WebDAV 云备份**：支持免额外权限的本地 SAF JSON 备份导出、导入与删除，以及坚果云、Alist、Nextcloud、群晖 NAS 等 WebDAV 云端上传、恢复、云端备份删除与配置清除。
- **应用内检查更新与更新历史**：支持自动检测 GitHub Releases 新版本提示、弹窗进度条本地下载安装，以及支持关键词检索、翻页浏览与 GitHub 仓库直达的版本更新历史。

## 下载与安装

在 [最新发行版](https://github.com/Mayleaves/KongyeLocation/releases/latest) 的附件中下载 APK 安装。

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
