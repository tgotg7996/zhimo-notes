# 参与开发

枝墨笔记是一个纯 Java 的安卓平板应用（手写思维导图），没有第三方运行时依赖。代码结构见 [架构](docs/ARCHITECTURE.md)，任务到文件的对照见 [AGENTS.md](AGENTS.md)。

## 准备

- JDK 17
- Android SDK（装 Android Studio 即可），设好 `ANDROID_HOME`，或在根目录写 `local.properties`（`sdk.dir=...`，不入库）
- 最低支持 Android 10（API 29），按 API 35 编译

## 构建

```bash
./gradlew assembleDebug      # app/build/outputs/apk/debug/
./gradlew assembleRelease    # app/build/outputs/apk/release/
```

debug 版的包名是 `cn.zhimo.study.debug`，应用名「枝墨调试版」，可以和正式版装在同一台设备上。

release 版的签名从根目录的 `keystore.properties`（不入库）读：

```properties
storeFile=密钥库路径（相对路径按仓库根目录算）
storePassword=...
keyAlias=...
keyPassword=...
```

也可以用环境变量 `ZHIMO_KEYSTORE_FILE`、`ZHIMO_KEYSTORE_PASSWORD`、`ZHIMO_KEY_ALIAS`、`ZHIMO_KEY_PASSWORD`。都没给就产出未签名包。**密钥和密码不要提交到仓库。**

版本号只在 `version.properties` 里改，`VERSION_NAME` 和 `VERSION_CODE` 一起改。发版步骤见 [发版](docs/RELEASING.md)。

`scripts/` 里另有一套不经 Gradle 的脚本（aapt2 + javac + d8），是作者在 macOS 上日常迭代用的，依赖本机的工具目录。第一次参与用 Gradle 就够了。改了构建相关的东西（清单、资源、源码目录）时，注意两套都要能用。

## 测试

各测试类的用途见 [测试](docs/TESTING.md)。单元测试用 JUnit4 + Robolectric，在电脑上运行，不需要设备。首次运行要联网下载 Robolectric 的安卓运行环境。

```bash
./gradlew testDebugUnitTest
./gradlew testDebugUnitTest --tests cn.zhimo.study.LabShelf    # 只跑一个类
./gradlew testDebugUnitTest -PtestForks=1                      # 内存紧张时串行跑
```

每个测试进程最多用 3 GB 内存。测试截图写到 `app/build/test-images/`，改了界面请看一眼。

真机测试是 `app/src/sharedTest/java/cn/zhimo/study/QA.java`，一个自写的 Instrumentation：

```bash
./gradlew installDebug installDebugAndroidTest
adb shell am instrument -w cn.zhimo.study.debug.test/cn.zhimo.study.QA
```

它只操作调试版的数据。不要用 `connectedAndroidTest`：QA 不按单条用例上报结果，而且该任务结束后会卸载应用。

改了 `scripts/update-tablet.sh` 或 `scripts/device-test.sh`，在 macOS 上跑 `scripts/test-update-script.sh`（用假的 adb，不碰设备）。

## 改笔迹渲染的硬规矩

凡是改动落笔、抬笔、笔迹造型、增量绘制、擦除或重绘区域的代码，都必须守住两条：

1. **已经落下的墨只增不减。** 书写过程中，画面上出现过的墨不能收缩、变细或变淡。
2. **抬笔不跳变。** 抬笔前后像素一致，不能在松手瞬间换一套造型。

提交前必须跑这三组测试并全部通过：

```bash
./gradlew testDebugUnitTest \
  --tests cn.zhimo.study.LabWet \
  --tests cn.zhimo.study.LabSteady \
  --tests cn.zhimo.study.LabErase
```

测试通过只是底线。手感问题要在真机上用手写笔试过；没有条件试的话，在 PR 里写明。

## 提交与 PR

- 提交说明用中文，一句话说清改了什么，需要时在正文里补充原因。
- 发版提交写成 `版本号：改动摘要`，例如 `0.6.5：橡皮与撤销只补画局部`。
- 一个 PR 只做一件事。界面改动附前后截图。
- 用户可见的改动记到 `CHANGELOG.md`。
- 源码保持 Java 8 语法，不引入第三方运行时依赖。确实需要时先开 issue 讨论。
- 不要提交 APK、密钥、`local.properties` 或个人笔记数据。

格式约定见 `.editorconfig`。提交的代码按本仓库的 MIT 许可发布。
