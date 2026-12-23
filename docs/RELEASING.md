# 发版

## 版本策略

小修小补先攒着，积累到一定程度再发一个大一点的版本（升次版本号或主版本号），发布时推到 GitHub。

## 步骤

1. 改 `version.properties`：`VERSION_NAME` 和 `VERSION_CODE` 一起改，`VERSION_CODE` 只增不减。别处不写版本号。
2. 在 `CHANGELOG.md` 顶部加这一版。
3. 跑测试：`scripts/test.sh`；改过装机脚本再跑 `scripts/test-update-script.sh`。
4. 提交，提交说明写成 `版本号：改动摘要`。
5. 打标签：`git tag -a v1.0.0 -m "1.0.0：改动摘要"`。
6. 出签名包：`scripts/build.sh`，得到 `dist/zhimo-notes-<版本>.apk`。
7. 算校验值：`shasum -a 256 dist/zhimo-notes-<版本>.apk`。
8. 推送提交和标签，建 GitHub Release，附上 APK 和 SHA-256：

```bash
git push origin main v1.0.0
gh release create v1.0.0 dist/zhimo-notes-1.0.0.apk --title "1.0.0" --notes-file 说明.md
```

`说明.md` 是临时文件，内容取 CHANGELOG 里这一版的条目，末尾写上 SHA-256；不要提交它。

## 装到平板

```bash
scripts/update-tablet.sh --build --notes "第一条|第二条"
```

脚本把安装包送到平板，应用存好笔记后经 USB 覆盖安装。加 `--now` 立即更新（先征得使用者同意），`--dry-run` 只看步骤。

只能覆盖安装，绝不卸载、不清数据，否则笔记会丢。脚本会核对签名和版本号，不符就停下。

## 签名

`scripts/build.sh` 用仓库外的 `~/.android/zhimo-study/`（`sign.p12` 和 `password`，目录可用 `ZHIMO_KEYS` 指定），第一次构建时生成。

- 签名材料绝不入库，也不要随源码分享。请另外备份。
- 换了签名或丢了密钥，已安装的应用就无法覆盖安装，只能卸载重装，笔记会丢（除非先导出备份）。
- 发布的 APK 要一直用同一把密钥签。

Gradle 的 `assembleRelease` 从 `keystore.properties`（不入库）或 `ZHIMO_KEY*` 环境变量读签名，见 [参与开发](../CONTRIBUTING.md)。要发布它的产物，必须指向同一把密钥。
