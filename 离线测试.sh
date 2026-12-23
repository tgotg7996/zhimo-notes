#!/bin/bash
# 不碰平板，在 Mac 上用 Robolectric（真实 Android 框架 + Skia）跑测试。
# 用法：./离线测试.sh                    并行跑 tests/offline 里的全部测试类
#       ./离线测试.sh LabQA LabShelf     只跑指定的类
# 只编译一次，各类在独立进程里并行（JOBS 控制同时几个，默认 4；最慢的 LabQA 排第一个）。
# 环境变量 SRC 可换成另一份源码（新旧对比用，目录名须为 src）；OUT 指定图片输出目录（测试里用 System.getProperty("out") 取得）。
set -euo pipefail
P="$(cd "$(dirname "$0")" && pwd)"
T="${ZHIMO_TOOLS:-$HOME/.zhimo-build}"
export JAVA_HOME="${JAVA_HOME_17:-$(/usr/libexec/java_home -v17)}"
JAR="$T/android-35/android.jar"
W="$(mktemp -d /tmp/zhimo-offline.XXXXXX)"
trap 'rm -rf "$W"' EXIT
export OUT="${OUT:-/tmp/zhimo-work/img}"; mkdir -p "$OUT"
[ $# -gt 0 ] || set -- $(cd "$P/tests/offline/cn/zhimo/study" && ls Lab*.java | sed 's/\.java$//')
cp -R "${SRC:-$P/src}" "$P/res" "$P/assets" "$P/AndroidManifest.xml" "$W/"
# 仅测试环境：Robolectric 的 ImageDecoder 不支持 File 源，改为内存源
sed -i '' 's#ImageDecoder.createSource(file)#ImageDecoder.createSource(java.nio.ByteBuffer.wrap(java.nio.file.Files.readAllBytes(file.toPath())))#' "$W"/src/*.java
mkdir -p "$W/cls" "$W/t/com/android/tools" "$W/log"
( "$T/android-15/aapt2" compile --dir "$W/res" -o "$W/r.zip"
  "$T/android-15/aapt2" link -o "$W/res.apk" -I "$JAR" --manifest "$W/AndroidManifest.xml" -A "$W/assets" "$W/r.zip" ) & res=$!
CP="$(ls "$T"/lab/libs/*.jar | tr '\n' ':')"
"$JAVA_HOME/bin/javac" -Xlint:-options -nowarn -encoding UTF-8 --release 8 -classpath "$JAR" -d "$W/cls" "$W"/src/*.java "$P/tests/QA.java" 2>&1 | { grep -v '^Note' || true; }
"$JAVA_HOME/bin/javac" -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "$JAR:$W/cls:$CP" -d "$W/t" "$P"/tests/offline/cn/zhimo/study/*.java 2>&1 | { grep -v '^Note\|warning' || true; }
wait "$res"
printf 'android_custom_package=cn.zhimo.study\nandroid_merged_manifest=%s\nandroid_merged_assets=%s\nandroid_resource_apk=%s\n' "$W/AndroidManifest.xml" "$W/assets" "$W/res.apk" > "$W/t/com/android/tools/test_config.properties"
export W T CP JAR
one() {
  local tmp="$W/tmp-$1" opens=() m heap=1500m; mkdir -p "$tmp"
  [ "$1" != LabQA ] || heap=3g
  for m in lang util io net nio lang.reflect; do opens+=(--add-opens "java.base/java.$m=ALL-UNNAMED"); done
  if "$JAVA_HOME/bin/java" "-Xmx$heap" "-Dout=$OUT" "-Djava.io.tmpdir=$tmp" -Drobolectric.offline=true "-Drobolectric.dependency.dir=$T/lab/sdk" -Drobolectric.logging=stderr \
    "${opens[@]}" --add-opens java.base/jdk.internal.access=ALL-UNNAMED \
    -cp "$W/t:$W/cls:$CP:$JAR" org.junit.runner.JUnitCore "cn.zhimo.study.$1" > "$W/log/$1" 2>&1; then r=通过; else r=失败; touch "$W/failed"; fi
  { echo "==== $1 $r"; grep -v '^WARNING\|^[[:space:]]*at \(org.junit\|java.base\|org.robolectric\)' "$W/log/$1"; } > "$W/log/$1.txt"
  cat "$W/log/$1.txt"
}
export -f one
: > "$W/order"
for t in "$@"; do if [ "$t" = LabQA ]; then echo LabQA | cat - "$W/order" > "$W/o2" && mv "$W/o2" "$W/order"; else echo "$t" >> "$W/order"; fi; done
xargs < "$W/order" -P "${JOBS:-4}" -I{} bash -c 'one {}'
[ ! -e "$W/failed" ]
