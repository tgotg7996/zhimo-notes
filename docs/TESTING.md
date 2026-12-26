# 测试

## 离线测试

不需要设备。用 JUnit4 + Robolectric，开 `GraphicsMode.NATIVE`，即真实的安卓框架和 Skia，可以量像素、出截图。

两种跑法：

```bash
./gradlew testDebugUnitTest                               # 首次要联网下载依赖
./gradlew testDebugUnitTest --tests cn.zhimo.study.LabWet

scripts/test.sh                        # 全部
scripts/test.sh LabQA LabShelf         # 指定几类
JOBS=2 scripts/test.sh                 # 降低并行度（默认 6）
```

`scripts/test.sh` 不经 Gradle：编译一次，每个类一个进程并行跑，作者的 Mac 上 `JOBS=2` 全部跑完约 2 分钟。它依赖本机预先放好的 `~/.zhimo-build/lab/libs/`（Robolectric 4.16、JUnit 等 jar）和 `lab/sdk/`（Robolectric 的 Android 15 系统镜像），脚本不会自己下载。没有这个目录就用 Gradle。

- 截图和每类的完整日志：脚本写到 `build/test-images/`（`OUT` 可改），Gradle 写到 `app/build/test-images/`。改了界面请看一眼。
- `SRC=另一份源码目录 scripts/test.sh LabWet` 可以新旧对比。

`app/src/test/resources/robolectric.properties` 指定 `TestApp`：让 `Tiles` 在主线程立刻画完（`Tiles.inline = true`），图片改从内存解码。

## 每个测试类

| 类 | 测什么 |
| --- | --- |
| `LabQA` | 在 Robolectric 里跑一遍真机测试 `QA.java` |
| `LabWet` | 湿墨逐帧画出的画面与整屏重画一致，抬笔前后一致；超长笔画的帧耗时 |
| `LabSteady` | 模拟多种笔画，已画到屏幕上的墨在书写中和抬笔后是否收缩 |
| `LabSettle` | 抬笔那一帧和自动避让前后，已有笔迹在屏幕上有没有移动 |
| `LabErase` | 密集批注上擦除的耗时；局部补画与整屏重画一致；手掌误触 |
| `LabSlides` | 课件包：确认、备份、放入，排在笔记右边、各讲不重叠，收起、批注归属、撤销、重复导入、坏包 |
| `LabTiles` | 画面缓存的后台线程路径：平移缩放途中没有空白、不多画，停下后与整屏重画一致 |
| `LabShelf` | 文件夹索引：移动、防环、回收站、损坏回退、索引缺失 |
| `LabLibFlow` | 文件界面的点击流程：新建、移动、删除、恢复、返回、合并挑选 |
| `LabLibLookLand`、`LabLibLookPort`、`LabLibLookSplit` | 横屏、竖屏、分屏窄宽度的界面截图（共用 `LookScene`） |
| `LabReadme` | 生成 README 的批注截图（`readme-批注.png`） |
| `LabPenPanel` | 笔按键面板截图，笔影深浅滑条 |
| `LabShade` | 三支笔在不同高度和倾角下的笔影效果图 |
| `LabUpdate` | 更新投递的校验：不合格的包要清掉 |
| `LabUpdateFlow` | 更新胶囊和安装各分支，保存失败要中止 |
| `LabUpdateLook` | 更新胶囊各状态截图 |

公共代码：`Kit`（真实触摸事件、等后台任务、截图）、`Sim`（240Hz 手写模拟）、`UpdateKit`（假签名和投递文件）。

改了落笔、抬笔、笔迹造型、增量绘制、擦除或重绘区域，至少跑 `LabWet`、`LabSteady`、`LabErase`、`LabSettle`。改了 `Tiles` 跑 `LabTiles`。改了 `Maps` 或 `Slides` 跑 `LabSlides`。

## 真机测试

`app/src/sharedTest/java/cn/zhimo/study/QA.java` 是一个自写的 `Instrumentation`。

```bash
scripts/device-test.sh
```

它构建测试包 `cn.zhimo.study.qa`（没有桌面图标），覆盖安装到平板，运行后把结果写进 `docs/device-test-log.txt`（`ZHIMO_RECORD` 可改）。测试包和正式版数据分开，跑完不卸载。需要 `adb` 和本机轻量工具目录；多台设备时用 `ZHIMO_SERIAL` 指定。

用 Gradle：

```bash
./gradlew installDebug installDebugAndroidTest
adb shell am instrument -w cn.zhimo.study.debug.test/cn.zhimo.study.QA
```

不要用 `connectedAndroidTest`：`QA` 不按单条用例上报结果，任务结束后还会卸载应用。

## 更新脚本自测

```bash
scripts/test-update-script.sh
```

用假的 `adb`、`aapt2`、`apksigner` 检查 `update-tablet.sh` 和 `device-test.sh` 的各种分支，不碰任何设备，几秒跑完。用到 macOS 自带的 `plutil`。改了这两个脚本就跑它。

## 怎么加新测试

1. 在 `app/src/test/java/cn/zhimo/study/` 新建 `LabXxx.java`。名字以 `Lab` 开头，`scripts/test.sh` 会自动收进去。
2. 类注解照抄现有的：`@RunWith(RobolectricTestRunner.class)`、`@Config(sdk = 35, qualifiers = …)`、`@GraphicsMode(GraphicsMode.Mode.NATIVE)`，需要控制消息循环时加 `@LooperMode(LooperMode.Mode.PAUSED)`。
3. 界面操作优先发真实的 `MotionEvent`，或用 `Kit`。
4. 截图写到 `System.getProperty("out")`。
5. 要测后台绘制时把 `Tiles.inline` 设为 `false`，结束时改回。
6. 慢的类加进 `scripts/test.sh` 里的 `slow` 列表，让它先开跑。

## 在平板上做离屏性能测量

电脑上的软件渲染反映不出平板的速度，也测不出显卡与 CPU 画法的差别。这类问题可以写一个只有 `main` 的小 Java 程序，在平板后台跑，不装应用、不占屏幕：

1. 用 `javac`（对着 `android.jar`，可带上应用里要测的类）编译，再用 `d8` 转成 dex。
2. `adb push` 到 `/data/local/tmp/`。
3. `adb shell CLASSPATH=/data/local/tmp/x.dex app_process /system/bin 类名`，程序自己计时并打印。
4. 跑完删掉临时文件。

仓库里没有现成脚本。这种方式测到的是绘制本身的耗时，不含笔的硬件延迟和屏幕刷新。
