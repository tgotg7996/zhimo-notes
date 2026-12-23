#!/bin/bash
# 不经 Gradle 的快速构建，几秒出包，用于本机日常迭代。产物在 dist/。
# 用法：scripts/build.sh          正式包（用本机长期签名）
#       QA=1 scripts/build.sh     测试包 cn.zhimo.study.qa → ~/.zhimo-build/test.apk，与正式包并存
set -euo pipefail
source "$(dirname "$0")/lib.sh"
use_jdk17; use_sdk
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
ver=$(prop VERSION_NAME)
dest="$ROOT/dist/zhimo-notes-$ver.apk"
id=$PKG extra=()
[ "${QA:-0}" != 1 ] || id=$PKG.qa
manifest "$work/AndroidManifest.xml" "$id"
if [ "${QA:-0}" = 1 ]; then
  sed -i.bak -e 's/android:label="枝墨笔记"/android:label="枝墨测试"/' \
      -e '/android.intent.category.LAUNCHER/d' \
      -e "s#</manifest>#<instrumentation android:name=\"$PKG.QA\" android:targetPackage=\"$id\"/></manifest>#" "$work/AndroidManifest.xml"
  extra=("$ROOT"/app/src/sharedTest/java/cn/zhimo/study/QA.java)
  dest="$TOOLS/test.apk"
fi
mkdir -p "$work/classes" "$work/dex" "$(dirname "$dest")"
"$BT/aapt2" compile --dir "$MAIN/res" -o "$work/r.zip"
"$BT/aapt2" link -o "$work/base.apk" -I "$JAR" --manifest "$work/AndroidManifest.xml" -A "$MAIN/assets" "$work/r.zip"
find "$MAIN/java" -name '*.java' -print0 | xargs -0 javac -encoding UTF-8 --release 8 -Xlint:-options -classpath "$JAR" -d "$work/classes" ${extra[@]+"${extra[@]}"}
(cd "$work/classes"; find . -name '*.class' -print0 | xargs -0 "$BT/d8" --release --min-api $MIN_SDK --lib "$JAR" --output "$work/dex")
(cd "$work/dex"; zip -q -0 "$work/base.apk" classes*.dex)
"$BT/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
# 签名材料只在本机；第一次构建时生成，之后必须一直用同一把，否则无法覆盖安装
keydir="${ZHIMO_KEYS:-$HOME/.android/zhimo-study}"
umask 077
mkdir -p "$keydir"
if ! [ -f "$keydir/sign.p12" ]; then
  openssl rand -hex 32 > "$keydir/password"
  keytool -genkeypair -alias zhimo -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=ZhiMo Local' -keystore "$keydir/sign.p12" -storepass:file "$keydir/password" >/dev/null
fi
"$BT/apksigner" sign --ks "$keydir/sign.p12" --ks-pass "file:$keydir/password" --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
"$BT/apksigner" verify "$work/signed.apk"
cp "$work/signed.apk" "$dest"
chmod 644 "$dest"
ls -lh "$dest"
