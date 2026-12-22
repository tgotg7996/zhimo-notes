#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME_17:-$(/usr/libexec/java_home -v17)}"
export PATH="$JAVA_HOME/bin:$PATH"
sdk=${ANDROID_HOME:-/tmp/os85android}
bt=${BUILD_TOOLS:-$sdk/build-tools/35.0.0}
[ -x "$bt/aapt2" ] || bt="$sdk/android-15"
jar="${ANDROID_JAR:-$sdk/platforms/android-35/android.jar}"
[ -e "$jar" ] || jar="$sdk/android-35/android.jar"
dest="$PWD/枝墨笔记.apk"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
manifest=AndroidManifest.xml
extra=()
if [ "${QA:-0}" = 1 ]; then
  manifest="$work/AndroidManifest.xml"
  sed -e 's/package="cn.zhimo.study"/package="cn.zhimo.study.qa"/' \
      -e 's/android:name=".MainActivity"/android:name="cn.zhimo.study.MainActivity"/' \
      -e 's/android:label="枝墨笔记"/android:label="枝墨测试"/' \
      -e 's#</manifest>#<instrumentation android:name="cn.zhimo.study.QA" android:targetPackage="cn.zhimo.study.qa"/></manifest>#' AndroidManifest.xml > "$manifest"
  extra=(tests/QA.java)
  dest="/tmp/os85android/test.apk"
fi
mkdir -p "$work/classes" "$work/dex"
"$bt/aapt2" compile --dir res -o "$work/r.zip"
"$bt/aapt2" link -o "$work/base.apk" -I "$jar" --manifest "$manifest" -A assets "$work/r.zip"
javac -encoding UTF-8 --release 8 -classpath "$jar" -d "$work/classes" src/*.java ${extra[@]+"${extra[@]}"}
(cd "$work/classes"; "$bt/d8" --min-api 29 --lib "$jar" --output "$work/dex" cn/zhimo/study/*.class)
(cd "$work/dex"; zip -q -0 "$work/base.apk" classes*.dex)
"$bt/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
keydir="$HOME/.android/zhimo-study"
umask 077
mkdir -p "$keydir"
if ! [ -f "$keydir/sign.p12" ]; then
  openssl rand -hex 32 > "$keydir/password"
  keytool -genkeypair -alias zhimo -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=ZhiMo Local' -keystore "$keydir/sign.p12" -storepass:file "$keydir/password" >/dev/null
fi
"$bt/apksigner" sign --ks "$keydir/sign.p12" --ks-pass "file:$keydir/password" --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
"$bt/apksigner" verify "$work/signed.apk"
cp "$work/signed.apk" "$dest"
ls -lh "$dest"
