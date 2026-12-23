# 各脚本共用：定位工程、JDK 17 和轻量工具目录。用 source 引入，不直接运行。
# 工具目录默认 ~/.zhimo-build（build-tools 放 android-15/，平台放 android-35/android.jar），
# 也认标准 Android SDK：设 ANDROID_HOME 即可。
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLS="${ZHIMO_TOOLS:-$HOME/.zhimo-build}"
MAIN="$ROOT/app/src/main"
PKG=cn.zhimo.study
MIN_SDK=29 TARGET_SDK=35

prop() { sed -n "s/^$1=//p" "$ROOT/version.properties"; }

use_jdk17() {
  if [ -n "${JAVA_HOME_17:-}" ]; then JAVA_HOME="$JAVA_HOME_17"
  elif [ -x /usr/libexec/java_home ]; then JAVA_HOME="$(/usr/libexec/java_home -v17)"; fi
  export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
}

# 设定 BT（build-tools 目录）和 JAR（android.jar）
use_sdk() {
  local sdk="${ANDROID_HOME:-$TOOLS}"
  BT="${BUILD_TOOLS:-$sdk/build-tools/35.0.0}"
  [ -x "$BT/aapt2" ] || BT="$TOOLS/android-15"
  JAR="${ANDROID_JAR:-$sdk/platforms/android-35/android.jar}"
  [ -e "$JAR" ] || JAR="$TOOLS/android-35/android.jar"
  [ -x "$BT/aapt2" ] && [ -e "$JAR" ] || { echo "找不到 Android 35 的 build-tools 或 android.jar：设 ANDROID_HOME，或改用 ./gradlew assembleDebug" >&2; exit 1; }
}

# 源码里的清单不写包名和版本（由 Gradle 注入），这里补上。$1 = 输出文件，$2 = 包名
manifest() {
  sed -e "s#<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\"#& package=\"$2\" android:versionName=\"$(prop VERSION_NAME)\" android:versionCode=\"$(prop VERSION_CODE)\"#" \
      -e "s#<application #<uses-sdk android:minSdkVersion=\"$MIN_SDK\" android:targetSdkVersion=\"$TARGET_SDK\"/>&#" "$MAIN/AndroidManifest.xml" > "$1"
}
