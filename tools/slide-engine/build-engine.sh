#!/usr/bin/env bash
set -euo pipefail

version=26.8.3.1
abi=${1:-arm64-v8a}
jobs=${JOBS:-18}
case "$abi" in
  arm64-v8a) distro=LibreOfficeAndroidAarch64 ;;
  x86_64) distro=LibreOfficeAndroidX86_64 ;;
  *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
esac

source_root="/work/libreoffice-$version-$abi"
archive="/input/libreoffice-$version.tar.xz"
source_checksum=83006a81376988d04a73eaa4dcf44f6f12774a81fd763726406a831905a9de28
printf '%s  %s\n' "$source_checksum" "$archive" | sha256sum --check
if [[ ! -f "$source_root/configure.ac" ]]; then
  mkdir -p "$source_root"
  tar -xJf "$archive" -C "$source_root" --strip-components=1
fi
cd "$source_root"
# Interrupted compilers can leave empty targets which make considers current.
for directory in workdir workdir_for_build; do
  if [[ -d "$directory" ]]; then
    find "$directory" -type f \( -name '*.o' -o -name '*.lo' \) -size 0 -print -delete
  fi
done
python3 /usr/local/bin/harden-engine.py "$source_root"
if [[ ! -f config_host.mk ]]; then
  ./autogen.sh --enable-release-build --enable-android-editing \
    --with-vendor=PenaRingan --with-distro="$distro" \
    --with-android-sdk="$ANDROID_HOME" --with-android-ndk="$ANDROID_HOME/ndk/29.0.14206865" \
    --with-android-package-name=org.documentfoundation.libreoffice \
    --with-parallelism="$jobs"
fi
fetcher='curl --retry 4 --retry-all-errors --connect-timeout 20'
make fetch CURL="$fetcher"
make -j"$jobs" PARALLELISM="$jobs" CURL="$fetcher"

mkdir -p /work/artifacts/"$abi"
engine_apk=$(find android/source/build/outputs/apk -type f -iname 'LibreOfficeViewer-*.apk' \
  ! -iname '*test*' -print -quit)
test -n "$engine_apk"
cp "$engine_apk" "/work/artifacts/$abi/libreoffice-runtime.apk"
(cd "/work/artifacts/$abi" && sha256sum libreoffice-runtime.apk > hardened-runtime.sha256)
tar -czf "/work/artifacts/$abi/adapter-sources.tar.gz" \
  android/Bootstrap/src/org/libreoffice/kit COPYING COPYING.MPL
