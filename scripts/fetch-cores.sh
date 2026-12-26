#!/usr/bin/env bash
# 下载双核心到工程，锁定版本 + SHA256 校验。核心不进 git。
#  - sing-box: libbox.aar -> app/libs（进程内，libbox 接管 TUN）
#  - Xray: 官方 Android 二进制 -> app/src/main/jniLibs/<abi>/libxray.so（子进程）
#    不能用 libv2ray.aar：与 libbox.aar 同为 gomobile 产物，go.Seq 等类冲突。
#  - hev-socks5-tunnel.aar -> app/libs（Xray 的 TUN 转发）
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p app/libs app/src/main/assets

fetch() {
    local dest="$1" url="$2" sha="$3"
    if [[ -f "$dest" ]] && echo "$sha  $dest" | sha256sum -c - >/dev/null 2>&1; then
        echo "$dest 已存在且校验通过，跳过"
        return
    fi
    echo "下载 $dest ..."
    mkdir -p "$(dirname "$dest")"
    curl -fL --retry 3 -o "$dest.tmp" "$url"
    echo "$sha  $dest.tmp" | sha256sum -c -
    mv "$dest.tmp" "$dest"
}

fetch app/libs/libbox.aar \
    "https://github.com/singbox-android/libbox/releases/download/1.14.10/libbox.aar" \
    "31151e3600f6a5844d50cde7b8e5c0b45a45aa0cb4592532898f23f76b0b2326"

fetch app/libs/hev-socks5-tunnel.aar \
    "https://github.com/heiher/hev-socks5-tunnel/releases/download/2.21.0/hev-socks5-tunnel.aar" \
    "1bbdf035cf1185bcff63a3c8396b4949cff8cf385023d3f4d16dff786902ad34"

# Xray 二进制（官方只发 arm64-v8a 与 amd64 两个 Android 包）
fetch_xray() {
    local abi="$1" asset="$2" sha="$3"
    local zip="/tmp/$asset"
    fetch "$zip" \
        "https://github.com/XTLS/Xray-core/releases/download/v26.12.22/$asset" \
        "$sha"
    mkdir -p "app/src/main/jniLibs/$abi"
    unzip -o -q "$zip" xray -d /tmp/xray-extract
    cp /tmp/xray-extract/xray "app/src/main/jniLibs/$abi/libxray.so"
    chmod +x "app/src/main/jniLibs/$abi/libxray.so"
    # geo 数据放 assets，运行时解到 filesDir
    unzip -o -q "$zip" geoip.dat geosite.dat -d app/src/main/assets
}

fetch_xray arm64-v8a Xray-android-arm64-v8a.zip \
    "ba5dd0993cb79f43f061cdc786d1b01bd7476782696d787b4e43388daf129373"
fetch_xray x86_64 Xray-android-amd64.zip \
    "f64de50be70dbb916ffc1f780e1e69f633026be41939856c6e06039c8bc1d9c3"

ls -lh app/libs/ app/src/main/jniLibs/*/ app/src/main/assets/
