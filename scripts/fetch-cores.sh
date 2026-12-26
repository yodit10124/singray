#!/usr/bin/env bash
# 下载双核心 AAR 到 app/libs，锁定版本 + SHA256 校验。
# AAR 体积大（libbox ~115MB / libv2ray ~61MB）且有各自授权，不进 git。
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p app/libs

fetch() {
    local file="$1" url="$2" sha="$3"
    if [[ -f "app/libs/$file" ]] && echo "$sha  app/libs/$file" | sha256sum -c - >/dev/null 2>&1; then
        echo "$file 已存在且校验通过，跳过"
        return
    fi
    echo "下载 $file ..."
    curl -fL --retry 3 -o "app/libs/$file.tmp" "$url"
    echo "$sha  app/libs/$file.tmp" | sha256sum -c -
    mv "app/libs/$file.tmp" "app/libs/$file"
}

fetch libbox.aar \
    "https://github.com/singbox-android/libbox/releases/download/1.14.10/libbox.aar" \
    "31151e3600f6a5844d50cde7b8e5c0b45a45aa0cb4592532898f23f76b0b2326"

fetch libv2ray.aar \
    "https://github.com/2dust/AndroidLibXrayLite/releases/download/v26.12.22/libv2ray.aar" \
    "6dd2e2a0d7a07713790b96109020667594db920153c5a0e924a7dbfa166330e0"

ls -lh app/libs/
