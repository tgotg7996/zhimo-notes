#!/bin/bash
# 把已构建的 APK 送到平板。枝墨存好笔记后放出 ready 文件，这里再经 USB 覆盖安装，平板上不用点确认。
# 绝不卸载、不清数据、不模拟点击。
# 用法：scripts/update-tablet.sh [--now] [--notes "第一条|第二条"] [--build] [--qa] [--dry-run]
#   默认      只送文件；枝墨在前台就提醒它弹出更新胶囊，不在前台不抢屏幕
#   --now     送达后立即更新（先在聊天里征得同意）
# 环境变量：ADB、ZHIMO_SERIAL、ZHIMO_APK、AAPT2、APKSIGNER
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
tools="${ZHIMO_TOOLS:-$HOME/.zhimo-build}"

now=0 qa=0 build=0 dry=0 notes=""
while [ $# -gt 0 ]; do
  case "$1" in
    --now) now=1 ;;
    --qa) qa=1 ;;
    --build) build=1 ;;
    --dry-run) dry=1 ;;
    --notes) [ $# -ge 2 ] || { echo "--notes 后面要跟内容" >&2; exit 64; }; notes="$2"; shift ;;
    -h|--help) sed -n '2,7p' "$0"; exit 0 ;;
    *) echo "不认识的参数：$1" >&2; exit 64 ;;
  esac
  shift
done

pkg=cn.zhimo.study
apk="$ROOT/dist/zhimo-notes-$(sed -n 's/^VERSION_NAME=//p' "$ROOT/version.properties").apk"
if [ "$qa" = 1 ]; then pkg=cn.zhimo.study.qa; apk="$HOME/.zhimo-build/test.apk"; fi
apk="${ZHIMO_APK:-$apk}"
activity="$pkg/cn.zhimo.study.MainActivity"
dir="/sdcard/Android/data/$pkg/files/update"
POLL="${ZHIMO_POLL:-1}"
LOG="${ZHIMO_LOG:-$HOME/.zhimo-build/update.log}"

say() { echo "$*"; }
notify() {
  say "$*"
  if [ "${ZHIMO_NOTIFY:-1}" = 1 ] && command -v osascript >/dev/null 2>&1; then
    osascript -e "display notification \"${*//\"/\'}\" with title \"枝墨笔记\"" >/dev/null 2>&1 || true
  fi
}
die() { notify "$*" >&2; exit 1; }

if [ "$dry" = 1 ]; then
  say "【演练】不连接平板，不做任何改动"
  [ "$build" = 1 ] && say "1. 构建：QA=$qa scripts/build.sh"
  say "2. 校验 $apk 的签名、包名（${pkg}）和版本号"
  say "3. 确认平板已连接，版本不低于平板现有版本，签名与已装的一致"
  say "4. 测试包或平板版本 <13：直接 adb install -r（从没装过才会弹一次「继续安装」）"
  say "5. 否则推送到 ${dir}（apk 先 .part 再改名，update.json 最后写）"
  if [ "$now" = 1 ]; then say "6. am start 通知枝墨立即更新，最多等 60 秒"
  else say "6. 枝墨在前台就提醒它；后台最多等 10 分钟"; fi
  say "7. 枝墨存好笔记放出 ready 后，adb install -r 覆盖安装，拉回枝墨，核对首次安装时间没变"
  exit 0
fi

if [ "$build" = 1 ]; then QA="$qa" "$ROOT/scripts/build.sh"; fi
[ -f "$apk" ] || die "找不到 ${apk}，先运行构建（或加 --build）"

AAPT2="${AAPT2:-$tools/android-15/aapt2}"
APKSIGNER="${APKSIGNER:-$tools/android-15/apksigner}"
if [ -x /usr/libexec/java_home ]; then
  jh="${JAVA_HOME_17:-$(/usr/libexec/java_home -v17 2>/dev/null || true)}"
  if [ -n "$jh" ]; then export JAVA_HOME="$jh" PATH="$jh/bin:$PATH"; fi
fi
cert() { "$APKSIGNER" verify --print-certs "$1" 2>/dev/null | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'; }

WORK="$(mktemp -d /tmp/zhimo-update.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT

mine="$(cert "$apk")" || die "安装包签名校验没通过：$apk"
[ -n "$mine" ] || die "读不出安装包签名：$apk"
badge="$("$AAPT2" dump badging "$apk" | sed -n '/^package:/p')"
apkpkg="$(printf '%s' "$badge" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")"
code="$(printf '%s' "$badge" | sed -n "s/.* versionCode='\([0-9]*\)'.*/\1/p")"
name="$(printf '%s' "$badge" | sed -n "s/.* versionName='\([^']*\)'.*/\1/p")"
[ "$apkpkg" = "$pkg" ] || die "安装包包名是 ${apkpkg}，应该是 $pkg"
[ -n "$code" ] || die "读不出安装包版本号"

ADB="${ADB:-$(command -v adb || true)}"
if [ -z "$ADB" ]; then
  for c in /opt/homebrew/bin/adb /usr/local/bin/adb "$HOME/Library/Android/sdk/platform-tools/adb"; do
    if [ -x "$c" ]; then ADB="$c"; break; fi
  done
fi
[ -n "$ADB" ] || die "没找到 adb，请先装 Android Platform Tools"
SER="${ZHIMO_SERIAL:-}"
devices="$("$ADB" devices </dev/null)" || die "adb 运行失败"
if [ -z "$SER" ]; then
  SER="$(printf '%s\n' "$devices" | awk 'NR>1 && $2=="device" && !s {s=$1} END {print s}')"
fi
[ -n "$SER" ] && printf '%s\n' "$devices" | awk -v s="$SER" '$1==s && $2=="device" {f=1} END {exit !f}' \
  || die "平板没连上：检查 USB 线和 USB 调试"

adbs() { "$ADB" -s "$SER" "$@" </dev/null; }
# 读 versionCode、lastUpdateTime、firstInstallTime
info() {
  local out
  out="$(adbs shell "dumpsys package $pkg" | tr -d '\r')" || return 1
  dcode="$(printf '%s\n' "$out" | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | sed -n 1p)"
  dlast="$(printf '%s\n' "$out" | sed -n 's/.*lastUpdateTime=//p' | sed -n 1p)"
  dfirst="$(printf '%s\n' "$out" | sed -n 's/.*firstInstallTime=//p' | sed -n 1p)"
  [ -n "$dcode" ]
}
foreground() { case "$(adbs shell "dumpsys window | grep mCurrentFocus=" || true)" in *"$pkg/"*) return 0 ;; esac; return 1; }
launch() { adbs shell "am start --windowingMode 1 --activity-single-top -n $activity" >/dev/null; }
# 覆盖安装不该改首次安装时间；变了说明应用数据可能被清过
checkfirst() {
  if [ "$dfirst" != "$1" ]; then
    notify "!!!!!! 警报：首次安装时间变了（$1 → ${dfirst}），笔记数据可能丢了，先别继续写，检查备份 !!!!!!" >&2
    return 2
  fi
}

listed="$(adbs shell "pm list packages $pkg; echo __OK__" | tr -d '\r')" || die "读不到平板的应用列表"
case "$listed" in *__OK__*) ;; *) die "读不到平板的应用列表" ;; esac
installed=0
if printf '%s\n' "$listed" | grep -qx "package:$pkg"; then installed=1; fi

before_first="" before_last="" dcode=0
if [ "$installed" = 1 ]; then
  info || die "读不到平板上的版本信息"
  before_first="$dfirst" before_last="$dlast"
  [ "$code" -ge "$dcode" ] || die "版本过低：安装包 ${code}，平板上是 ${dcode}，不装旧版"
  remote="$(adbs shell "pm path $pkg" | tr -d '\r' | sed -n 's/^package://p' | grep 'base\.apk$' | sed -n 1p)"
  [ -n "$remote" ] || die "找不到平板上已装的安装包"
  adbs pull "$remote" "$WORK/installed.apk" >/dev/null || die "拉取已装安装包失败"
  theirs="$(cert "$WORK/installed.apk")" || die "读不出已装版本的签名"
  [ "$mine" = "$theirs" ] || die "签名不符：这个安装包和平板上的不是同一把钥匙，已停止（不会卸载）"
fi

# 13 之前的枝墨不会放 ready；测试包没有用户笔记。这两种直接装
if [ "$installed" = 0 ] || [ "$dcode" -lt 13 ] || [ "$qa" = 1 ]; then
  front=0
  if foreground; then front=1; fi
  if [ "$installed" = 0 ]; then
    say "平板会弹一次，点继续安装，以后就不用了"
  elif [ "$qa" = 0 ]; then
    [ "$now" = 1 ] || die "平板上的旧版不会弹更新提示：征得同意后加 --now"
    # 覆盖安装会直接结束进程；先回桌面，让枝墨在 onStop 里存好笔记
    if [ "$front" = 1 ]; then
      adbs shell "am start -a android.intent.action.MAIN -c android.intent.category.HOME" >/dev/null || die "没能让枝墨先存盘，已停止"
      sleep "${ZHIMO_SETTLE:-2}"
    fi
  fi
  out="$(adbs install -r "$apk" 2>&1)" || die "安装失败：$out"
  case "$out" in *Success*) ;; *) die "安装失败：$out" ;; esac
  info || die "装完读不到版本信息"
  if [ -n "$before_first" ]; then checkfirst "$before_first" || exit 2; fi
  if [ "$now" = 1 ] || [ "$front" = 1 ]; then launch; fi
  notify "已装好 ${name}（${code}），用时 ${SECONDS} 秒"
  exit 0
fi

if [ "$qa" = 0 ] && [ "$code" = "$dcode" ]; then
  die "版本号没变高（平板和安装包都是 ${code}），枝墨不会装；先把 versionCode 加一"
fi

json_escape() { printf '%s' "$1" | tr '\t\r\n' '   ' | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'; }
list="" rest="$notes"
while [ -n "$rest" ]; do
  one="${rest%%|*}"
  if [ "$one" = "$rest" ]; then rest=""; else rest="${rest#*|}"; fi
  [ -z "$one" ] || list="$list${list:+,}\"$(json_escape "$one")\""
done
sha="$(shasum -a 256 "$apk" | awk '{print $1}')"
printf '{"code":%s,"name":"%s","notes":[%s],"sha256":"%s"}\n' "$code" "$(json_escape "$name")" "$list" "$sha" > "$WORK/update.json"

# 先撤掉旧的说明，免得 App 拿旧 json 去校验新 apk
adbs shell "mkdir -p '$dir' && rm -f '$dir/update.json' '$dir/update.apk' '$dir/ready' '$dir/taken'" >/dev/null || die "平板上建目录失败"
adbs push "$apk" "$dir/update.apk.part" >/dev/null || die "推送安装包失败"
adbs shell "mv -f '$dir/update.apk.part' '$dir/update.apk'" >/dev/null || die "推送安装包失败"
adbs push "$WORK/update.json" "$dir/update.json.part" >/dev/null || die "推送说明失败"
adbs shell "mv -f '$dir/update.json.part' '$dir/update.json'" >/dev/null || die "推送说明失败"
say "已送到平板：${name}（${code}）"

front=0
if foreground; then front=1; fi
if [ "$now" = 1 ]; then
  flag=""
  [ "$front" = 1 ] || flag="--windowingMode 1"
  adbs shell "am start $flag --activity-single-top -a cn.zhimo.study.UPDATE -n $activity --ez now true" >/dev/null || die "通知枝墨失败"
elif [ "$front" = 1 ]; then
  adbs shell "am start --activity-single-top -a cn.zhimo.study.UPDATE -n $activity" >/dev/null || die "通知枝墨失败"
  say "枝墨里会出现更新胶囊，点「更新」即可"
else
  say "枝墨不在前台，只送了文件；下次打开枝墨会看到更新胶囊"
fi

# $1 = 最多等几秒
watch_update() {
  local start=$SECONDS gone out tried=0
  while [ $((SECONDS - start)) -lt "$1" ]; do
    sleep "$POLL"
    info || continue
    if [ "$dlast" = "$before_last" ] && [ "$tried" = 0 ]; then
      # 改名是原子的：抢到才装，抢不到说明枝墨还没存好，或已决定自己装
      case "$(adbs shell "mv '$dir/ready' '$dir/taken' 2>/dev/null && echo claimed" || true)" in
        *claimed*)
          tried=1
          out="$(adbs install -r "$apk" 2>&1)" || true
          case "$out" in
            *Success*) adbs shell "rm -f '$dir/update.json' '$dir/update.apk' '$dir/ready' '$dir/taken'" >/dev/null || true
                       info || continue ;;
            *) say "USB 覆盖安装没成功，改由枝墨自己装：$out"
               adbs shell "rm -f '$dir/taken'" >/dev/null || true
               continue ;;
          esac ;;
      esac
    fi
    if [ "$dlast" = "$before_last" ]; then
      gone="$(adbs shell "[ -f '$dir/update.json' ] || echo gone" || true)"
      case "$gone" in
        *gone*)
          # 也可能是刚装完被清掉的，隔一会儿再看一次
          sleep "$POLL"
          info || continue
          if [ "$dlast" = "$before_last" ]; then
            notify "枝墨拒收了安装包（打开枝墨能看到原因，或重新构建后再送）"
            return 3
          fi ;;
        *) continue ;;
      esac
    fi
    launch || true
    checkfirst "$before_first" || return 2
    notify "已更新到 ${name}（${dcode}），用时 $((SECONDS - start)) 秒"
    return 0
  done
  notify "等了 $1 秒还没更新完成：看看平板上是否有确认弹窗、是否锁屏。安装包还留在平板上"
  return 4
}

if [ "$now" = 1 ]; then
  status=0
  watch_update "${ZHIMO_WAIT_NOW:-60}" || status=$?
  exit "$status"
fi
mkdir -p "$(dirname "$LOG")"
# 只留最新的一个等待进程
token="$$-$RANDOM"
echo "$token" > "$LOG.$pkg.pid"
(
  trap 'rm -rf "$WORK"' EXIT
  info_real() { [ "$(cat "$LOG.$pkg.pid" 2>/dev/null)" = "$token" ] || exit 0; }
  sleep() { command sleep "$@"; info_real; }
  watch_update "${ZHIMO_WAIT:-600}"
) >>"$LOG" 2>&1 </dev/null &
trap - EXIT
say "后台等待更新完成（最多 $(( ${ZHIMO_WAIT:-600} / 60 )) 分钟），结果会弹通知，日志：$LOG"
