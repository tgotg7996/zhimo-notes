# AGENTS.md：给 AI 编程助手的入口

## 项目概述

枝墨笔记是安卓平板上的手写思维导图应用：节点导图上用手写笔批注，笔迹归属节点。纯 Java（Java 8 语法），无第三方运行时依赖，单 Activity + 自定义 View，包名 `cn.zhimo.study`，minSdk 29，target/compile 35。源码在 `app/src/main/java/cn/zhimo/study/`（下文只写文件名）。界面全部用代码搭建，`res/` 里只有图标和主题。深入了解看 [架构](docs/ARCHITECTURE.md)、[测试](docs/TESTING.md)、[发版](docs/RELEASING.md)、[使用说明](docs/USER_GUIDE.md)。

## 改什么去哪个文件

| 任务 | 文件 | 注意 |
| --- | --- | --- |
| 生命周期、打开/保存、按键分发、文件选择结果 | `MainActivity.java` | 类名、包名不能变 |
| 工具栏按钮、高亮和文字状态 | `Toolbar.java` | 文字没变不要 `setText`，否则整条重排 |
| 图片缓存与解码 | `Pictures.java` | 解码在后台线程，好了通知画布局部补画 |
| 粘贴、拖入、分享、收件箱导入 | `Imports.java`、`ClipPaste.java` | 外部输入要限制大小、校验文件名 |
| 课件包：读包、备份、摆成方阵 | `Slides.java` | 课件节点是 `episode == Node.SLIDES`，位置由 `Maps.placeDecks` 算；跑 `LabSlides` |
| 长按菜单、节点增删移动 | `NodeMenus.java` | 结构修改走画布的 `edit(forward, backward, ref)`，否则撤销不了 |
| 取色器 | `ColorPicker.java` | |
| 通用输入框、确认框、帮助文字 | `Dialogs.java` | 改了交互要同步 `help()` 和 `docs/USER_GUIDE.md` |
| 手势、工具、框选、选区变换、拖节点 | `BoardView.java` | 手掌误触和取消要能完整回退 |
| 新笔迹归属哪个节点 | `Ownership.java` | 一段连续书写只有一个归属，书写中不重排 |
| 撤销/重做 | `History.java` | 只在当前打开的会话里有效 |
| 笔锋、压感、起收笔 | `Nib.java` | 见不变量 1、2；跑 `LabSteady` |
| 笔迹轮廓、铅笔颗粒、像素擦切分 | `Ink.java` | 实时与落定走同一套轮廓；跑 `LabWet`、`LabErase` |
| 正在写的那一笔的画面 | `Wet.java`、`Easel.java` | 抬笔原样并进缓存，不重画 |
| 缩放平移流畅度、缓存、换清晰画面 | `Tiles.java` | 除后台任务外都在主线程；跑 `LabTiles` |
| 画布上画什么（点阵、图片、文字卡片、远景简化） | `Scene.java` | 会在多个线程同时运行，不得读 `Doc` |
| 导图节点的外观 | `Plate.java` | 不可变底稿，由 `Maps.plate()` 生成 |
| 导图排版、自动避让、命中判断 | `Maps.java` | 排版结果只取决于节点树、手动偏移和关联笔迹 |
| 按区域查对象 | `SpatialIndex.java`、`Slot.java` | 索引只在主线程用 |
| 数据模型 | `Models.java`（`Node`、`Item`、`Doc`） | 改字段要同步 `Store` 的读写和 `snapshot`、`Item.copy` |
| 笔记文件格式、备份导入导出、课程模板 | `Store.java` | `MAGIC`、`VERSION` 不得改 |
| 文件夹、回收站索引 | `Shelf.java` | 索引丢了只能丢分类，不能丢笔记 |
| 文件界面 | `LibraryView.java`、`Pop.java`、`Art.java` | 只有「彻底删除」能删笔记文件 |
| 笔影和悬停光标 | `HoverCue.java` | 影子从落点到笔杆是一整条 |
| 手写笔实体键 | `PenKeys.java`、`PenPanel.java` | 不要吃掉普通键盘的按键 |
| 粗细/压感面板、框选浮条 | `BrushPanel.java`、`SelectionBar.java` | |
| 应用内更新 | `Updater.java`、`scripts/update-tablet.sh` | 两边的 `ready`/`taken` 文件约定要一起改 |

## 必须遵守的不变量

1. 已经落下的墨只增不缩：书写途中屏幕上出现过的墨不能收缩、变细或变淡。
2. 抬笔前后像素一致。书写中与落定后用同一套 CPU 画法（`Wet` 和 `Tiles`），不要让显卡直接画实时笔迹。
3. `Item` 放上画布后不再修改几何和内容。编辑一律 `copy()` 出新对象再换上，后台线程因此可以安全读。
4. 后台画图只读 `Scene.Shot` 里的内容（`Plate`、`Slot` 列表、位图），不读 `Doc`。
5. 主线程在平移缩放途中不做整屏绘制（只有换文档、镜头跳转、开始写/擦、停下时画面铺不满才同步画），不在主线程释放大量位图。
6. 书写、擦除、撤销只补画碰到的区域（`Tiles.damage`），不要随手让整屏失效。
7. 笔影必须从落点一直连到笔杆。
8. `.zm` 的 `MAGIC`、`VERSION` 不得改。
9. 不删除 `images/` 目录里的图片（可能被别的笔记或撤销记录引用）。
10. `MainActivity` 的类名和包名不能变（覆盖更新依赖组件名）。
11. 版本号只在 `version.properties` 改。
12. 不加网络权限，不引入第三方运行时依赖。
13. 装到平板只能覆盖安装。绝不卸载、不清数据（会丢笔记）。签名密钥绝不入库。

## 常用命令

时间是作者的 Mac 上测得的，只作参考。

```bash
scripts/build.sh                      # 不经 Gradle 出签名包到 dist/，约 5 秒
QA=1 scripts/build.sh                 # 测试包 cn.zhimo.study.qa → ~/.zhimo-build/test.apk
scripts/test.sh                       # 全部 Lab* 离线测试；默认 6 个并行，约 45 秒
scripts/test.sh LabWet LabSteady      # 只跑指定类，单个类约半分钟
./gradlew assembleDebug               # Gradle 构建
./gradlew testDebugUnitTest --tests cn.zhimo.study.LabWet
scripts/test-update-script.sh         # 用假 adb 自测更新脚本，约 4 秒
scripts/device-test.sh                # 真机测试（需平板）；会改写 docs/device-test-log.txt
scripts/update-tablet.sh --build      # 构建并送到平板；加 --now 立即安装（先征得用户同意）
scripts/update-tablet.sh --dry-run    # 只看步骤
scripts/push-clipboard.sh             # 把电脑剪贴板推到平板画布；也能推图片文件和 .slides.zip 课件包
```

- `scripts/test.sh` 需要本机备好 `~/.zhimo-build/lab/`（依赖 jar 和 Robolectric 的系统镜像）；没有就用 Gradle。
- 任何动真实设备的命令（`adb`、`device-test.sh`、`update-tablet.sh`、`push-clipboard.sh`）要先得到用户同意。

## 代码风格

- 类默认包内可见，多数是 `final`；嵌套小类和单方法接口就近放，不为此开新文件。
- 字段和局部变量用短名字（`a` 是 Activity，`b` 是画布或位图，`c` 是 Canvas，`d` 是文档或密度）。
- 注释用中文，只写原因和约束，不复述代码。
- 画笔、`Rect` 等临时对象复用为字段，绘制路径上尽量不分配。
- Java 8 语法，可以用 lambda。格式见 `.editorconfig`（4 空格，shell/yaml/json 2 空格）。

## 常见坑

- 两套构建：清单里不写包名和版本（Gradle 注入，`scripts/lib.sh` 的 `manifest` 用 sed 补）。改清单、资源、源码目录后两套都要能用。
- 离线测试默认 `Tiles.inline = true`（见 `TestApp`），后台路径只有 `LabTiles` 覆盖。
- Mac 上是软件渲染，测不出显卡与 CPU 抗锯齿的差别。画面手感要上平板验证。
- 铅笔颗粒按画布原点对齐，不要改成按节点对齐，否则落定时颗粒会跳。
- 除缩放手势外屏幕原点取整，保证小块与像素一一对应；不取整字迹会发虚。
- 课件节点（`Node.slides()`）在 `kids` 里，但不参与树形排列，也没有连线。遍历子节点算排版、范围时要跳过它。
- `Item.pts` 在 `copy()` 和 `Store.snapshot` 里是共享数组，改点要先 `clone()`。
- 有归属节点的 `Item` 坐标是相对节点的，查询和绘制要加上节点位置（`world()`、`Slot.ox/oy`）。
- 彻底删除过的笔记记在 `Shelf.purged`，任何保存路径都要跳过它。
- 覆盖安装会直接结束进程；安装前必须先让应用把笔记存好（脚本和 `Updater` 已处理）。
- `scripts/update-tablet.sh` 找 `aapt2`、`apksigner` 默认在 `~/.zhimo-build/android-15/`，否则用 `AAPT2`、`APKSIGNER` 指定。

## 提交规范

- 中文提交说明，一句话说清改了什么，需要时正文补原因。
- 发版提交写成 `版本号：改动摘要`。
- 改笔迹渲染相关代码，提交前 `LabWet`、`LabSteady`、`LabErase` 必须通过。
- 不提交 APK、密钥、`local.properties`、`keystore.properties`、个人笔记数据、课件截图等第三方内容。
- 用户可见的改动记到 `CHANGELOG.md`。版本号怎么升见 [发版](docs/RELEASING.md)。
