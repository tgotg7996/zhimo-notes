#!/bin/bash
# 构建测试包 → 静默更新常驻的 cn.zhimo.study.qa（首次安装才弹一次）→ 跑 QA。跑完不卸载。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
pkg=cn.zhimo.study.qa
out="${ZHIMO_RECORD:-$ROOT/docs/device-test-log.txt}"

[ "${ZHIMO_SKIP_BUILD:-0}" = 1 ] || QA=1 "$ROOT/scripts/build.sh"
"$ROOT/scripts/update-tablet.sh" --qa --now

ADB="${ADB:-$(command -v adb || true)}"
[ -n "$ADB" ] || { echo "没找到 adb" >&2; exit 1; }
SER="${ZHIMO_SERIAL:-$("$ADB" devices </dev/null | awk 'NR>1 && $2=="device" && !s {s=$1} END {print s}')}"
adbs() { "$ADB" -s "$SER" "$@" </dev/null; }

raw="$(mktemp /tmp/zhimo-qa.XXXXXX)"
trap 'rm -f "$raw"' EXIT
adbs shell "am instrument -w $pkg/cn.zhimo.study.QA" > "$raw" 2>&1 & pid=$!
sleep 1.25
# 系统限制后台启动时，手动把测试包拉到前台
if kill -0 "$pid" 2>/dev/null; then
  case "$(adbs shell "dumpsys window | grep mCurrentFocus=" || true)" in
    *"$pkg/"*) ;;
    *) adbs shell "am start --windowingMode 1 -n $pkg/cn.zhimo.study.MainActivity" >/dev/null || true ;;
  esac
fi
status=0
wait "$pid" || status=$?
tr -d '\r' < "$raw" | sed -e 's/^INSTRUMENTATION_RESULT: stream=//' -e '/^INSTRUMENTATION_/!b' -e '/^INSTRUMENTATION_CODE:/!d' > "$out"
passed="$(grep -c ' OK$' "$out" || true)"
echo "通过 ${passed} 项，记录：$out"
if [ "$status" != 0 ] || ! grep -q '^INSTRUMENTATION_CODE: -1$' "$out"; then
  echo "真机测试没有通过：" >&2
  tail -15 "$out" >&2
  exit 1
fi
