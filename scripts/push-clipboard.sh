#!/bin/bash
set -euo pipefail

export PATH="/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:$PATH"

PKG="${ZHIMO_PKG:-cn.zhimo.study}"
NOTIFY="${ZHIMO_NOTIFY:-1}"

notify() {
  local msg="$1"
  echo "$msg"
  if [ "$NOTIFY" = "1" ] && command -v osascript >/dev/null 2>&1; then
    osascript -e "display notification \"${msg//\"/\\\"}\" with title \"枝墨笔记\"" >/dev/null 2>&1 || true
  fi
}

ADB="$(command -v adb || true)"
if [ -z "$ADB" ]; then
  for cand in /opt/homebrew/bin/adb /usr/local/bin/adb "$HOME/Library/Android/sdk/platform-tools/adb"; do
    if [ -x "$cand" ]; then ADB="$cand"; break; fi
  done
fi
if [ -z "$ADB" ]; then
  notify "未找到 adb 命令，请先安装 Android Platform Tools"
  exit 1
fi

SER="${ZHIMO_SERIAL:-}"
if [ -z "$SER" ]; then
  SER="$("$ADB" devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
fi
if [ -z "$SER" ]; then
  notify "未检测到已连接的平板，请检查 USB 数据线与 USB 调试"
  exit 1
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

push_one() {
  local src="$1"
  local kind="$2"
  local ext="${src##*.}"
  ext="$(printf '%s' "$ext" | tr '[:upper:]' '[:lower:]')"
  local stamp
  stamp="$(date +%s)_$$_$RANDOM"
  [ "$kind" != "slides" ] || ext="slides.zip"
  local remote="clip_${stamp}.${ext}"
  local inbox="/sdcard/Android/data/${PKG}/cache/inbox"

  "$ADB" -s "$SER" shell "mkdir -p '$inbox'" >/dev/null
  "$ADB" -s "$SER" push "$src" "${inbox}/${remote}" >/dev/null

  local focused
  focused="$("$ADB" -s "$SER" shell "dumpsys window | grep 'mCurrentFocus='" 2>/dev/null || true)"
  if printf '%s' "$focused" | grep -q "$PKG"; then
    "$ADB" -s "$SER" shell am start --activity-single-top \
      -a cn.zhimo.study.USB_PASTE \
      -n "${PKG}/cn.zhimo.study.MainActivity" \
      --es file "$remote" >/dev/null
  else
    "$ADB" -s "$SER" shell am start --windowingMode 1 --activity-single-top \
      -a cn.zhimo.study.USB_PASTE \
      -n "${PKG}/cn.zhimo.study.MainActivity" \
      --es file "$remote" >/dev/null
  fi

  if [ "$kind" = "text" ]; then
    notify "已将文字推送到平板枝墨笔记"
  elif [ "$kind" = "slides" ]; then
    notify "课件包已送到平板，请在枝墨笔记里点「放入」"
  else
    notify "已将图片推送到平板枝墨笔记"
  fi
}

if [ "$#" -gt 0 ]; then
  for arg in "$@"; do
    if [ ! -f "$arg" ]; then
      notify "文件不存在：$(basename "$arg")"
      exit 1
    fi
    ext="$(printf '%s' "${arg##*.}" | tr '[:upper:]' '[:lower:]')"
    case "$ext" in
      txt|md|json|csv|log|py|java|c|cpp|h|sh)
        cp "$arg" "$WORK/file.txt"
        push_one "$WORK/file.txt" "text"
        ;;
      png|jpg|jpeg|webp|gif|bmp|heic|heif|tif|tiff)
        if [ "$ext" = "tif" ] || [ "$ext" = "tiff" ]; then
          sips -s format png "$arg" --out "$WORK/file.png" >/dev/null
          push_one "$WORK/file.png" "image"
        else
          push_one "$arg" "image"
        fi
        ;;
      zip)
        case "$arg" in
          *.slides.zip) push_one "$arg" "slides" ;;
          *) notify "只支持 .slides.zip 课件包：$(basename "$arg")"; exit 1 ;;
        esac
        ;;
      *)
        notify "不支持的文件类型：$(basename "$arg")"
        exit 1
        ;;
    esac
  done
  exit 0
fi

# 从 macOS 系统剪贴板读取图片（优先）或文字
KIND="$(osascript -l JavaScript - "$WORK" <<'JXA'
ObjC.import("AppKit");
ObjC.import("Foundation");

function run(argv) {
  const outDir = argv[0];
  const pb = $.NSPasteboard.generalPasteboard;
  const fm = $.NSFileManager.defaultManager;

  // 1) PNG 直接无损写出（macOS 截图 Cmd+Ctrl+Shift+4、浏览器复制图片）
  const pngData = pb.dataForType($.NSPasteboardTypePNG);
  if (pngData && pngData.length > 0) {
    pngData.writeToFileAtomically($(outDir + "/clip.png"), true);
    return "image:" + outDir + "/clip.png";
  }

  // 2) TIFF 转 PNG（部分应用或旧截图格式）
  const tiffData = pb.dataForType($.NSPasteboardTypeTIFF);
  if (tiffData && tiffData.length > 0) {
    const rep = $.NSBitmapImageRep.imageRepWithData(tiffData);
    if (rep && !rep.isNil()) {
      const converted = rep.representationUsingTypeProperties($.NSBitmapImageFileTypePNG, $({}));
      if (converted && converted.length > 0) {
        converted.writeToFileAtomically($(outDir + "/clip.png"), true);
        return "image:" + outDir + "/clip.png";
      }
    }
  }

  // 3) JPEG / WebP / GIF 原始数据
  const extraTypes = [
    ["public.jpeg", "jpg"],
    ["org.webmproject.webp", "webp"],
    ["com.compuserve.gif", "gif"]
  ];
  for (const [uti, ext] of extraTypes) {
    const data = pb.dataForType($(uti));
    if (data && data.length > 0) {
      const path = outDir + "/clip." + ext;
      data.writeToFileAtomically($(path), true);
      return "image:" + path;
    }
  }

  // 4) Finder 复制的图片文件（file:// URL）
  const fileUrlStr = pb.stringForType($.NSPasteboardTypeFileURL);
  if (fileUrlStr && !fileUrlStr.isNil()) {
    const url = $.NSURL.URLWithString(fileUrlStr);
    if (url && !url.isNil() && url.isFileURL) {
      const p = ObjC.unwrap(url.path);
      const low = p.toLowerCase();
      const exts = [".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".heic", ".heif", ".tif", ".tiff"];
      if (fm.fileExistsAtPath($(p)) && exts.some(e => low.endsWith(e))) {
        return "fileimg:" + p;
      }
    }
  }

  // 5) 纯文本（含多行/代码/富文本降级文本）
  const strObj = pb.stringForType($.NSPasteboardTypeString);
  if (strObj && !strObj.isNil()) {
    const text = ObjC.unwrap(strObj).trim();
    if (text.length > 0) {
      const ns = $(text);
      ns.writeToFileAtomicallyEncodingError($(outDir + "/clip.txt"), true, $.NSUTF8StringEncoding, null);
      return "text:" + outDir + "/clip.txt";
    }
  }

  return "empty:";
}
JXA
)"

TYPE="${KIND%%:*}"
FILE="${KIND#*:}"

case "$TYPE" in
  image)
    push_one "$FILE" "image"
    ;;
  fileimg)
    ext="$(printf '%s' "${FILE##*.}" | tr '[:upper:]' '[:lower:]')"
    if [ "$ext" = "tif" ] || [ "$ext" = "tiff" ]; then
      sips -s format png "$FILE" --out "$WORK/clip.png" >/dev/null
      push_one "$WORK/clip.png" "image"
    else
      push_one "$FILE" "image"
    fi
    ;;
  text)
    push_one "$FILE" "text"
    ;;
  *)
    notify "Mac 剪贴板为空，请先截图或复制文字"
    exit 1
    ;;
esac
