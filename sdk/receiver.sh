#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
base=$PWD
temp=$(mktemp -d build/source.XXXXXX)
trap 'rm -rf -- "$temp"' EXIT
rev=ec7f19d8d7dbf8ac4de3810b8a56c3c362f5d4e8
if [[ $# == 0 ]]; then
    git clone --no-checkout https://github.com/luanqibazao0123-bot/touareg-iccoa "$temp/upstream"
    set -- "$temp/upstream"
fi
git -C "$1" fsck --full
git -C "$1" archive "$rev" src third_party/mbedtls third_party/faad2/{include,libfaad} | tar -xC "$temp"
(
cd "$temp"
flags=(-D_GNU_SOURCE -DMBEDTLS_CONFIG_FILE='"mbedtls_config_qnx.h"' -Isrc -Ithird_party/mbedtls{,/include,/library})
gcc -O1 -w "${flags[@]}" -DHAVE_STDINT_H -DHAVE_INTTYPES_H -DHAVE_STRING_H -DHAVE_STDLIB_H -DHAVE_STDIO_H -DSTDC_HEADERS -DPACKAGE_VERSION='"2.11"' -Ithird_party/faad2/{include,libfaad} \
    "$base/../integration/receiver.c" src/iccoa*.c third_party/mbedtls/library/*.c \
    $(find third_party/faad2/libfaad -maxdepth 1 -name '*.c' ! -name drm_dec.c) -lpthread -lm -o "$base/build/receiver"
)
