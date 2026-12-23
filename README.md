# 枝墨笔记

在安卓平板上用手写笔往思维导图上做批注的离线笔记应用。纯 Java，没有第三方运行时依赖。

![画布：在节点导图上用钢笔、铅笔、马克笔批注](docs/images/canvas.png)

![文件界面：文件夹和笔记封面](docs/images/library.png)

![移动到：在文件夹树里选目标位置](docs/images/move-to-folder.png)

截图由电脑上的离线测试渲染，里面是测试造的数据。

## 主要功能

- 三支笔：钢笔（带压感和起收笔笔锋）、铅笔、马克笔；像素橡皮和整笔橡皮；框选后移动、缩放、复制、删除、改绑节点。
- 笔影：笔尖悬停时显示从落点到笔杆的影子，影尖就是落点。
- 节点导图：展开和折叠、增删改、调序、移动节点、搜索。
- 手写归属节点：笔迹记在某个节点下，节点移动或折叠时跟着走；内容太高时后面的节点自动让位。
- 文件管理：文件夹、笔记封面、搜索、排序、回收站、导出备份和恢复。
- 图片和文字：粘贴、从分屏或相册拖入、从其他应用分享进来。
- 内置一份 85 讲（P02–P86）的操作系统知识图谱，可以任意编辑。
- 两个手写笔实体键可配置。

操作方法见 [使用说明](docs/USER_GUIDE.md)。

## 系统要求

Android 10 及以上。主要在一台 3200×2136 的平板上用手写笔测试，其他设备没有充分验证。没有手写笔时可以开「手指书写」。

## 安装

在 [Releases](https://github.com/tgotg7996/zhimo-notes/releases) 页面下载 APK，在平板上打开安装。

应用不联网，不会自己检查新版本。升级时下载新的 APK 覆盖安装，不要先卸载，卸载会删掉本机笔记。

## 从源码构建

需要 JDK 17 和 Android SDK 35。

完整的 Android SDK 环境（设好 `ANDROID_HOME`）：

```bash
./gradlew assembleDebug      # 产物在 app/build/outputs/apk/debug/
```

debug 版包名是 `cn.zhimo.study.debug`，可以和正式版并存。

不想装完整 SDK，只要 build-tools 35.0.0 和 `android.jar`（macOS 上日常使用的方式）：

```bash
scripts/build.sh             # 产物在 dist/zhimo-notes-<版本>.apk
```

工具默认放在 `~/.zhimo-build`（`android-15/` 放 build-tools，`android-35/android.jar`），也认 `ANDROID_HOME`、`BUILD_TOOLS`、`ANDROID_JAR`。首次运行会在 `~/.android/zhimo-study/` 生成签名密钥。自己构建的包和 Releases 里的包签名不同，不能互相覆盖安装。

## 目录结构

| 路径 | 内容 |
| --- | --- |
| `app/src/main/java/cn/zhimo/study/` | 应用源码 |
| `app/src/main/assets/course.json` | 内置知识图谱 |
| `app/src/test/` | 离线测试（Robolectric） |
| `app/src/sharedTest/` | 真机测试 `QA.java`，离线测试也会跑它 |
| `scripts/` | 构建、测试、装到平板的脚本 |
| `tools/mac/` | 电脑向平板推送内容的 AppleScript 外壳 |
| `docs/` | 文档 |
| `version.properties` | 版本号的唯一来源 |

## 文档

- [使用说明](docs/USER_GUIDE.md)
- [架构](docs/ARCHITECTURE.md)
- [设计取舍](docs/DESIGN.md)
- [测试](docs/TESTING.md)
- [发版](docs/RELEASING.md)
- [更新日志](CHANGELOG.md)
- [参与开发](CONTRIBUTING.md)、[安全问题](SECURITY.md)
- [给 AI 编程助手的索引](AGENTS.md)

## 数据和网络

- 笔记、图片、封面和文件夹索引都存在应用的私有目录里，清单里关闭了系统自动备份（`allowBackup="false"`）。
- 卸载应用或清除应用数据会丢掉所有没有导出的笔记。重要内容请「导出备份」到应用以外。
- 应用没有申请网络权限。清单里只有两个安装相关的权限（`REQUEST_INSTALL_PACKAGES`、`UPDATE_PACKAGES_WITHOUT_USER_ACTION`），用于电脑经 USB 投递安装包时的应用内更新。

## 声明

内置的课程导图是个人学习整理的知识点提纲，与王道官方无关联。

## 许可证

[MIT](LICENSE)
