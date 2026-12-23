#!/bin/bash
# 用假的 adb / aapt2 / apksigner 离线自测 update-tablet.sh 和 device-test.sh，不碰任何设备。各用例并行。
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TOP="$(mktemp -d "/tmp/zhimo 脚本测试.XXXXXX")"
trap 'rm -rf "$TOP"' EXIT
export STUB="$TOP/桩"
mkdir -p "$STUB"

# 假安装包是一行文字：包名 版本号 版本名 证书
cat > "$STUB/aapt2" <<'STUB_EOF'
#!/bin/bash
read -r p c n s < "$3"
echo "package: name='$p' versionCode='$c' versionName='$n' platformBuildVersionName='15'"
STUB_EOF
cat > "$STUB/apksigner" <<'STUB_EOF'
#!/bin/bash
read -r p c n s < "${@: -1}"
[ "$s" != BROKEN ] || exit 1
echo "Signer #1 certificate SHA-256 digest: $s"
STUB_EOF
# 平板状态放在 ${FAKE}：installed（包 版本 版本名 证书）、first、last、focus、fs/ 目录
cat > "$STUB/adb" <<'STUB_EOF'
#!/bin/bash
echo "$*" >> "$FAKE/calls"
if [ "$1" = devices ]; then
  echo "List of devices attached"
  [ -f "$FAKE/offline" ] || printf 'FAKE123\tdevice\n'
  exit 0
fi
shift 2
pkg_installed() { [ -f "$FAKE/installed" ] && read -r p c n s < "$FAKE/installed"; }
apply() { # 模拟装上 $1
  cp "$1" "$FAKE/installed"; echo "2026-12-23 17:00:00" > "$FAKE/last"
  [ ! -f "$FAKE/wipe" ] || echo "2026-12-23 17:00:00" > "$FAKE/first"
}
delivered() { ls "$FAKE"/fs/sdcard/Android/data/*/files/update/update.json 2>/dev/null | head -1; }
offer() { local j; j="$(delivered)"; [ -n "$j" ] || return 0; [ -f "$FAKE/offered" ] || { touch "$FAKE/offered"; echo sha > "${j%/*}/ready"; }; }
# 没有 Mac 接手（或 Mac 装失败）时枝墨自己装
self() { local j; j="$(delivered)"; if [ -f "$FAKE/self" ] && [ -n "$j" ] && [ ! -e "${j%/*}/ready" ] && [ ! -e "${j%/*}/taken" ]; then tablet_update; fi; }
tablet_update() { local j; j="$(delivered)"; [ -n "$j" ] || return 0; apply "${j%.json}.apk"; rm -f "$j" "${j%.json}.apk"; }
case "$1" in
  push) mkdir -p "$FAKE/fs$(dirname "$3")"; cp "$2" "$FAKE/fs$3" ;;
  pull) cp "$FAKE/installed" "$3" ;;
  install) if [ -f "$FAKE/usbfail" ]; then echo "Failure [INSTALL_FAILED_USER_RESTRICTED]"; touch "$FAKE/self"; exit 1; fi
    apply "$3"; [ -f "$FAKE/first" ] || echo "2026-12-23 17:00:00" > "$FAKE/first"; echo Success ;;
  shell)
    cmd="$2"
    case "$cmd" in
      "pm list packages "*) pkg_installed && echo "package:$p"; echo __OK__ ;;
      "pm path "*) echo "package:/data/app/x/base.apk" ;;
      "dumpsys package "*)
        # 用户在胶囊上点了「更新」
        if [ -f "$FAKE/user_taps" ]; then offer; fi
        self
        pkg_installed && printf '    versionCode=%s minSdk=29\n    lastUpdateTime=%s\n      firstInstallTime=%s\n' "$c" "$(cat "$FAKE/last")" "$(cat "$FAKE/first")" ;;
      "dumpsys window"*) echo "  mCurrentFocus=Window{1 u0 $(cat "$FAKE/focus")/cn.zhimo.study.MainActivity}" ;;
      "am start "*)
        case "$cmd" in *"--ez now true"*)
          if [ -f "$FAKE/reject" ]; then rm -f "$(delivered)"; elif [ -f "$FAKE/alone" ]; then touch "$FAKE/self"; elif [ ! -f "$FAKE/stuck" ]; then offer; fi ;;
        esac ;;
      "am instrument "*)
        printf 'INSTRUMENTATION_RESULT: stream=a OK\nb OK\n\n'
        if [ -f "$FAKE/qafail" ]; then echo "INSTRUMENTATION_CODE: 0"; else echo "INSTRUMENTATION_CODE: -1"; fi ;;
      *) bash -c "${cmd//\/sdcard/$FAKE/fs/sdcard}" ;;
    esac ;;
  *) echo "未知命令 $*" >&2; exit 1 ;;
esac
STUB_EOF
chmod +x "$STUB"/*

export ADB="$STUB/adb" AAPT2="$STUB/aapt2" APKSIGNER="$STUB/apksigner"
export ZHIMO_NOTIFY=0 ZHIMO_POLL=0.2 ZHIMO_WAIT_NOW=8 ZHIMO_WAIT=8 ZHIMO_SKIP_BUILD=1 ZHIMO_SETTLE=0
unset ZHIMO_SERIAL

# 用例内的小工具；每个用例有自己的 FAKE 目录
tablet() { echo "$1 $2 0.x ${3:-KEY}" > "$FAKE/installed"; echo "2026-01-01 08:00:00" > "$FAKE/first"; echo "2026-01-01 08:00:00" > "$FAKE/last"; }
package() { echo "${3:-cn.zhimo.study} $1 0.6.1 ${2:-KEY}" > "$ZHIMO_APK"; }
run() { out="$("$ROOT/scripts/update-tablet.sh" "$@" 2>&1)"; rc=$?; echo "$out"; }
want() { [ "$rc" = "$1" ] || { echo "退出码 ${rc}，应为 $1"; exit 1; }; }
has() { case "$out" in *"$1"*) ;; *) echo "输出里缺：$1"; exit 1 ;; esac; }
called() { grep -q -- "$1" "$FAKE/calls" || { echo "没有执行：$1"; exit 1; }; }
never() { if grep -q -- "$1" "$FAKE/calls" 2>/dev/null; then echo "不该执行：$1"; exit 1; fi; }
waitlog() { local i=0; while ! grep -q -- "$1" "$ZHIMO_LOG" 2>/dev/null; do sleep 0.2; i=$((i+1)); [ $i -lt 60 ] || { echo "日志缺：$1"; cat "$ZHIMO_LOG"; exit 1; }; done; }

首次回退安装() { package 11; run; want 0; has "点继续安装"; called "install -r"; never push; }
旧版直接覆盖() {
  tablet cn.zhimo.study 12; package 13; echo cn.zhimo.study > "$FAKE/focus"
  run --now; want 0; has "已装好"; called "category.HOME"; called "install -r"; never push
  [ "$(grep -n 'category.HOME' "$FAKE/calls" | cut -d: -f1)" -lt "$(grep -n 'install -r' "$FAKE/calls" | cut -d: -f1)" ] || { echo "应先存盘再装"; exit 1; }
}
旧版要先同意() { tablet cn.zhimo.study 12; package 13; run; want 1; has "征得同意"; never "install "; }
静默更新() {
  tablet cn.zhimo.study 13; package 14; echo cn.zhimo.study > "$FAKE/focus"
  run --now --notes '带"引号"和\反斜杠|第二条'; want 0; has "已更新到 0.6.1"; called "--ez now true"; called "install -r"
  [ -z "$(ls "$FAKE/fs/sdcard/Android/data/cn.zhimo.study/files/update")" ] || { echo "投递目录没清干净"; exit 1; }
  called "update.apk.part"; called "mv -f"
  [ "$(grep -n 'mv -f.*update.json' "$FAKE/calls" | cut -d: -f1)" -gt "$(grep -n 'mv -f.*update.apk' "$FAKE/calls" | cut -d: -f1)" ] || { echo "json 应最后写"; exit 1; }
}
没存好不装() { tablet cn.zhimo.study 13; package 14; touch "$FAKE/stuck"; ZHIMO_WAIT_NOW=2; run --now; want 4; never "install "; }
USB失败改自己装() {
  tablet cn.zhimo.study 13; package 14; touch "$FAKE/usbfail"; run --now; want 0; has "改由枝墨自己装"; has "已更新到"
  [ "$(grep -c 'install -r' "$FAKE/calls")" = 1 ] || { echo "USB 安装不该重试"; exit 1; }
}
枝墨自己装() { tablet cn.zhimo.study 13; package 14; touch "$FAKE/alone"; run --now; want 0; has "已更新到"; never "install "; }
说明转义() {
  tablet cn.zhimo.study 13; package 14; touch "$FAKE/stuck"; ZHIMO_WAIT_NOW=1
  run --now --notes '带"引号"和\反斜杠|第二条'; want 4; has "还没更新完成"
  plutil -convert xml1 -o "$FAKE/j.xml" "$FAKE/fs/sdcard/Android/data/cn.zhimo.study/files/update/update.json" || { echo "json 不合法"; exit 1; }
  grep -q '带&quot;引号&quot;和\\反斜杠\|带"引号"和\\反斜杠' "$FAKE/j.xml" || { echo "说明内容错了"; exit 1; }
}
普通模式前台() {
  tablet cn.zhimo.study 13; package 14; echo cn.zhimo.study > "$FAKE/focus"; touch "$FAKE/user_taps"
  run; want 0; has "后台等待"; called "-a cn.zhimo.study.UPDATE"; never "--ez now"; waitlog "已更新到"
}
普通模式后台不抢屏() {
  tablet cn.zhimo.study 13; package 14; ZHIMO_WAIT=1
  run; want 0; has "只送了文件"; waitlog "还没更新完成"; never "am start"
}
前台是测试包不算() {
  tablet cn.zhimo.study 13; package 14; echo cn.zhimo.study.qa > "$FAKE/focus"; ZHIMO_WAIT=1
  run; want 0; waitlog "还没更新完成"; never "am start"
}
平板没连() { package 12; touch "$FAKE/offline"; run --now; want 1; has "平板没连上"; never push; never "install "; }
版本过低() { tablet cn.zhimo.study 13; package 12; run --now; want 1; has "版本过低"; never push; never "install "; }
版本相同() { tablet cn.zhimo.study 13; package 13; run --now; want 1; has "版本号没变高"; never push; }
签名不符() { tablet cn.zhimo.study 11 OTHER; package 12; run --now; want 1; has "签名不符"; never push; never "install "; }
旧版签名不符() { tablet cn.zhimo.study 10 OTHER; package 11; run; want 1; has "签名不符"; never "install "; }
签名校验失败() { package 12 BROKEN; run; want 1; has "签名校验没通过"; [ ! -f "$FAKE/calls" ] || { echo "不该调用 adb"; exit 1; }; }
枝墨拒收() { tablet cn.zhimo.study 13; package 14; touch "$FAKE/reject"; run --now; want 3; has "拒收"; }
首装时间变了() { tablet cn.zhimo.study 13; package 14; touch "$FAKE/wipe"; run --now; want 2; has "警报"; }
测试包同版本() {
  tablet cn.zhimo.study.qa 11; package 11 KEY cn.zhimo.study.qa
  run --qa --now; want 0; has "已装好"; called "install -r"; never push; never "category.HOME"
}
演练() { package 12; run --dry-run --now; want 0; has "演练"; [ ! -f "$FAKE/calls" ] || { echo "演练不该调用 adb"; exit 1; }; }
真机测试通过() {
  tablet cn.zhimo.study.qa 11; package 11 KEY cn.zhimo.study.qa; export ZHIMO_RECORD="$FAKE/记录.txt"
  out="$("$ROOT/scripts/device-test.sh" 2>&1)"; rc=$?; echo "$out"; want 0; has "通过 2 项"; called "am instrument"; never uninstall
}
真机测试失败() {
  tablet cn.zhimo.study.qa 11; package 11 KEY cn.zhimo.study.qa; export ZHIMO_RECORD="$FAKE/记录.txt"; touch "$FAKE/qafail"
  out="$("$ROOT/scripts/device-test.sh" 2>&1)"; rc=$?; echo "$out"; want 1; has "没有通过"
}

cases="首次回退安装 旧版直接覆盖 旧版要先同意 静默更新 没存好不装 USB失败改自己装 枝墨自己装 说明转义 普通模式前台 普通模式后台不抢屏 前台是测试包不算 平板没连 版本过低 版本相同 签名不符 旧版签名不符 签名校验失败 枝墨拒收 首装时间变了 测试包同版本 演练 真机测试通过 真机测试失败"
for c in $cases; do
  (
    export FAKE="$TOP/$c" ZHIMO_APK="$TOP/$c/安装 包.apk" ZHIMO_LOG="$TOP/$c/日志.txt"
    mkdir -p "$FAKE"; echo com.miui.home > "$FAKE/focus"
    if ( "$c"
         never uninstall; never "pm clear"; never "input " ) > "$FAKE/out" 2>&1; then touch "$FAKE/ok"; fi
  ) &
done
wait
failed=0
for c in $cases; do
  if [ -f "$TOP/$c/ok" ]; then echo "通过 $c"; else echo "失败 $c"; sed 's/^/    /' "$TOP/$c/out"; failed=1; fi
done
echo "用时 ${SECONDS} 秒"
exit $failed
