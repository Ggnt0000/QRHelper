#!/usr/bin/env bash
# 把 OCR 模型从 Android assets 同步到 iOS 资源目录。
#
# 仓库里只存一份模型（android/app/src/main/assets/models），iOS 构建时拷过来。
# 这样避免同一批 16 MB 二进制在仓库里出现两次。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SRC="$ROOT/android/app/src/main/assets/models"
DST="$ROOT/ios/QRHelper/Resources/models"

if [ ! -d "$SRC" ]; then
  echo "找不到模型目录: $SRC" >&2
  exit 1
fi

mkdir -p "$DST"
cp "$SRC"/*.onnx "$SRC"/dict_ch.txt "$DST"/
echo "已同步 $(ls -1 "$DST" | wc -l | tr -d ' ') 个文件到 $DST"
