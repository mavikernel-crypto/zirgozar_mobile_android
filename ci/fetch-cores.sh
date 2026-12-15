#!/usr/bin/env bash
# Fetches the pinned cores listed in ci/cores.lock, verifies SHA256 for every download,
# and places them in the Android source tree. Any checksum mismatch or missing REQUIRED
# binary aborts the build. Nothing is silently skipped except entries marked optional.
set -euo pipefail

ROOT="${1:-.}"
cd "$ROOT"
# shellcheck source=/dev/null
source ci/cores.lock

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
JNI="app/src/main/jniLibs"
GEO="app/src/main/assets/geo"
mkdir -p "$JNI/arm64-v8a" "$JNI/armeabi-v7a" "$GEO" app/libs
rm -f app/src/main/java/hev/htproxy/TProxyService.java "$JNI"/*/libhev-socks5-tunnel.so

# download <url> <sha256> <dest>: fetches and verifies. Fails hard on mismatch.
download() {
  local url="$1" sha="$2" dest="$3"
  if [ -z "$sha" ]; then
    echo "::error::no SHA256 pinned for $url" >&2; exit 1
  fi
  curl -fsSL --retry 3 --retry-delay 5 -o "$dest" "$url"
  if ! echo "$sha  $dest" | sha256sum -c --status; then
    echo "::error::checksum mismatch for $url (expected $sha)" >&2
    rm -f "$dest"; exit 1
  fi
  echo "verified $(basename "$dest") ($url)"
}

# find_exact <dir> <name>: the single executable regular file with exactly this name.
# Exact names avoid matching license texts such as lyrebird-LICENSE-GPL3.txt.
find_exact() {
  local found
  found="$(find "$1" -type f -name "$2" | head -n 1)"
  [ -n "$found" ] || return 1
  printf '%s\n' "$found"
}

install_bin() { # src dest-dir libname
  cp "$1" "$2/$3"; chmod 755 "$2/$3"
}

# ---------- arm64-v8a
mkdir -p "$WORK/aether64" "$WORK/xray64" "$WORK/sb64" "$WORK/mihomo"
download "$AETHER_ARM64_URL" "$AETHER_ARM64_SHA256" "$WORK/aether64.tgz"
tar -xzf "$WORK/aether64.tgz" -C "$WORK/aether64"
install_bin "$(find_exact "$WORK/aether64" aether)" "$JNI/arm64-v8a" libaether.so
install_bin "$(find_exact "$WORK/aether64" psiphon-tunnel-core)" "$JNI/arm64-v8a" libpsiphon.so
ARM64_OPTIONAL_LYREBIRD=0
if LYRE="$(find_exact "$WORK/aether64" lyrebird)"; then
  install_bin "$LYRE" "$JNI/arm64-v8a" liblyrebird.so; ARM64_OPTIONAL_LYREBIRD=1
else
  echo "::warning::lyrebird not in Aether archive; Tor pluggable-transport layer disabled"
fi

download "$XRAY_ARM64_URL" "$XRAY_ARM64_SHA256" "$WORK/xray64.zip"
unzip -q "$WORK/xray64.zip" -d "$WORK/xray64"
install_bin "$(find_exact "$WORK/xray64" xray)" "$JNI/arm64-v8a" libxray.so

download "$SINGBOX_ARM64_URL" "$SINGBOX_ARM64_SHA256" "$WORK/sb64.tgz"
tar -xzf "$WORK/sb64.tgz" -C "$WORK/sb64"
install_bin "$(find_exact "$WORK/sb64" sing-box)" "$JNI/arm64-v8a" libsingbox.so

download "$MIHOMO_ARM64_URL" "$MIHOMO_ARM64_SHA256" "$WORK/mihomo64.gz"
gunzip -c "$WORK/mihomo64.gz" > "$JNI/arm64-v8a/libmihomo.so"; chmod 755 "$JNI/arm64-v8a/libmihomo.so"

if [ -n "$PATTERNIHA_ARM64_URL" ]; then
  download "$PATTERNIHA_ARM64_URL" "$PATTERNIHA_ARM64_SHA256" "$WORK/pattn64.zip"
  unzip -q "$WORK/pattn64.zip" -d "$WORK/pattn64"
  install_bin "$(find_exact "$WORK/pattn64" xray)" "$JNI/arm64-v8a" libxray_patterniha.so
  PATTERNIHA_STATUS="bundled ($PATTERNIHA_ARM64_URL)"
else
  PATTERNIHA_STATUS="not bundled (no pinned checksum)"
fi

# ---------- armeabi-v7a (completeness is recorded, not assumed)
mkdir -p "$WORK/aether32" "$WORK/sb32"
ARMV7_MISSING=""
download "$AETHER_ARMV7_URL" "$AETHER_ARMV7_SHA256" "$WORK/aether32.tgz"
tar -xzf "$WORK/aether32.tgz" -C "$WORK/aether32"
install_bin "$(find_exact "$WORK/aether32" aether)" "$JNI/armeabi-v7a" libaether.so
install_bin "$(find_exact "$WORK/aether32" psiphon-tunnel-core)" "$JNI/armeabi-v7a" libpsiphon.so \
  || ARMV7_MISSING="$ARMV7_MISSING libpsiphon.so"

download "$SINGBOX_ARMV7_URL" "$SINGBOX_ARMV7_SHA256" "$WORK/sb32.tgz"
tar -xzf "$WORK/sb32.tgz" -C "$WORK/sb32"
install_bin "$(find_exact "$WORK/sb32" sing-box)" "$JNI/armeabi-v7a" libsingbox.so

if [ -n "$XRAY_ARMV7_URL" ]; then
  download "$XRAY_ARMV7_URL" "$XRAY_ARMV7_SHA256" "$WORK/xray32.zip"
  mkdir -p "$WORK/xray32"; unzip -q "$WORK/xray32.zip" -d "$WORK/xray32"
  install_bin "$(find_exact "$WORK/xray32" xray)" "$JNI/armeabi-v7a" libxray.so
fi  # missing libxray.so is caught by the ABI file check below

# ---------- shared assets
download "$HEV_AAR_URL" "$HEV_AAR_SHA256" "app/libs/hev-socks5-tunnel.aar"
download "$GEOIP_URL" "$GEOIP_SHA256" "$GEO/geoip.dat"
download "$GEOSITE_URL" "$GEOSITE_SHA256" "$GEO/geosite.dat"

# ---------- ABI status: the workflow only publishes ABIs that are complete.
ARM64_MISSING=""
for lib in libaether.so libpsiphon.so libxray.so libsingbox.so libmihomo.so; do
  [ -s "$JNI/arm64-v8a/$lib" ] || ARM64_MISSING="$ARM64_MISSING $lib"
done
ARMV7_MISSING_FILES=""
for lib in libaether.so libpsiphon.so libxray.so libsingbox.so; do
  [ -s "$JNI/armeabi-v7a/$lib" ] || ARMV7_MISSING_FILES="$ARMV7_MISSING_FILES $lib"
done
{
  echo "ABI_ARM64_OK=$([ -z "$ARM64_MISSING" ] && echo 1 || echo 0)"
  echo "ABI_ARM64_MISSING='${ARM64_MISSING# }'"
  echo "ABI_ARMV7_OK=$([ -z "${ARMV7_MISSING}${ARMV7_MISSING_FILES}" ] && echo 1 || echo 0)"
  echo "ABI_ARMV7_MISSING='${ARMV7_MISSING# }${ARMV7_MISSING_FILES}'"
  echo "LYREBIRD_BUNDLED=$ARM64_OPTIONAL_LYREBIRD"
  echo "PATTERNIHA_STATUS='$PATTERNIHA_STATUS'"
} > ci/abi-status.env

{
  echo "Core versions (pinned in ci/cores.lock):"
  echo "- Xray: $XRAY_VERSION"
  echo "- Aether: $AETHER_VERSION (includes Psiphon; Tor PT helper: $([ "$ARM64_OPTIONAL_LYREBIRD" = 1 ] && echo bundled || echo absent))"
  echo "- sing-box: $SINGBOX_VERSION"
  echo "- Mihomo: $MIHOMO_VERSION"
  echo "- hev-socks5-tunnel: $HEV_VERSION"
  echo "- Patterniha Xray: $PATTERNIHA_STATUS"
} > ci/core-versions.txt
echo "ABI status:"; cat ci/abi-status.env
