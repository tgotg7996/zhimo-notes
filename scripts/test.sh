#!/bin/bash
# 不碰平板，在电脑上用 Robolectric（真实 Android 框架 + Skia）跑测试。
# 用法：scripts/test.sh                    并行跑全部 Lab* 测试类
#       scripts/test.sh LabQA LabShelf     只跑指定的类
# 只编译一次，各类在独立进程里并行（JOBS 控制同时几个，默认 6；慢的几类先跑）。
# 环境变量：SRC 换成另一份 java 源码目录（新旧对比用）；OUT 指定图片和完整日志的输出目录（测试里用 System.getProperty("out") 取得）。
set -euo pipefail
source "$(dirname "$0")/lib.sh"
use_jdk17; use_sdk
T="$TOOLS"
TESTS="$ROOT/app/src/test/java/cn/zhimo/study"
W="$(mktemp -d /tmp/zhimo-offline.XXXXXX)"
trap 'rm -rf "$W"' EXIT
export OUT="${OUT:-$ROOT/build/test-images}"; mkdir -p "$OUT"
[ $# -gt 0 ] || set -- $(cd "$TESTS" && ls Lab*.java | sed 's/\.java$//')
mkdir -p "$W/cls" "$W/t/com/android/tools" "$W/log"
manifest "$W/AndroidManifest.xml" "$PKG"
( "$BT/aapt2" compile --dir "$MAIN/res" -o "$W/r.zip"
  "$BT/aapt2" link -o "$W/res.apk" -I "$JAR" --manifest "$W/AndroidManifest.xml" -A "$MAIN/assets" "$W/r.zip" ) & res=$!
CP="$(ls "$T"/lab/libs/*.jar | tr '\n' ':')"
find "${SRC:-$MAIN/java}" "$ROOT/app/src/sharedTest/java" -name '*.java' -print0 | xargs -0 "$JAVA_HOME/bin/javac" -Xlint:-options -nowarn -encoding UTF-8 --release 8 -classpath "$JAR" -d "$W/cls" 2>&1 | { grep -v '^Note' || true; }
"$JAVA_HOME/bin/javac" -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "$JAR:$W/cls:$CP" -d "$W/t" "$TESTS"/*.java 2>&1 | { grep -v '^Note\|warning' || true; }
cp -R "$ROOT"/app/src/test/resources/. "$W/t/"
wait "$res"
printf 'android_custom_package=cn.zhimo.study\nandroid_merged_manifest=%s\nandroid_merged_assets=%s\nandroid_resource_apk=%s\n' "$W/AndroidManifest.xml" "$MAIN/assets" "$W/res.apk" > "$W/t/com/android/tools/test_config.properties"
export W T CP JAR
one() {
  local tmp="$W/tmp-$1" opens=() m heap=1500m; mkdir -p "$tmp"
  [ "$1" != LabQA ] || heap=3g
  for m in lang util io net nio lang.reflect; do opens+=(--add-opens "java.base/java.$m=ALL-UNNAMED"); done
  if "$JAVA_HOME/bin/java" "-Xmx$heap" -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xshare:auto "-Dout=$OUT" "-Djava.io.tmpdir=$tmp" -Drobolectric.offline=true "-Drobolectric.dependency.dir=$T/lab/sdk" -Drobolectric.logging=stderr \
    "${opens[@]}" --add-opens java.base/jdk.internal.access=ALL-UNNAMED \
    -cp "$W/t:$W/cls:$CP:$JAR" org.junit.runner.JUnitCore "cn.zhimo.study.$1" > "$W/log/$1" 2>&1; then r=通过; else r=失败; touch "$W/failed"; fi
  cp "$W/log/$1" "$OUT/$1.log"
  # 屏幕上只留要点，完整日志在 $OUT/<类名>.log
  { echo "==== $1 $r"; grep -v '^WARNING\|^\.*[VDIWE]/[A-Za-z]*:\|^\[Robolectric\]\|^JUnit version\|^Invalid ID 0x0\|^java.io.FileNotFoundException: .*(Is a directory)\|^[[:space:]]*at [^c]\|^[[:space:]]*at com' "$W/log/$1" | grep -v '^[[:space:]]*at cn.zhimo.study.\(Store\|MainActivity\|Lab[A-Za-z]*\)\.\(save\|course\|startUp\|onCreate\|lambda.save\|up\)' | grep -v '^$'; } > "$W/log/$1.txt" || true
  cat "$W/log/$1.txt"
}
export -f one
# 慢的先开跑，免得最后只剩它一个
slow="LabQA LabErase LabLibFlow LabLibLookLand LabLibLookPort LabWet LabSteady"
for t in $slow; do case " $* " in *" $t "*) echo "$t" ;; esac; done > "$W/order"
for t in "$@"; do case " $slow " in *" $t "*) ;; *) echo "$t" ;; esac; done >> "$W/order"
xargs < "$W/order" -P "${JOBS:-6}" -I{} bash -c 'one {}'
[ ! -e "$W/failed" ]
