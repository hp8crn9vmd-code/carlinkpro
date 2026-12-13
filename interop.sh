#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
root=$PWD
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
rev=ec7f19d8d7dbf8ac4de3810b8a56c3c362f5d4e8
if [[ $# == 0 ]]; then
    git clone --no-checkout https://github.com/luanqibazao0123-bot/touareg-iccoa "$tmp/repo"
    set -- "$tmp/repo"
fi
git -C "$1" fsck --full
mkdir "$tmp/srcdir"
git -C "$1" archive "$rev" src third_party/mbedtls third_party/faad2/{include,libfaad} | tar -xC "$tmp/srcdir"
(
cd "$tmp/srcdir"
gcc -O1 -w -D_GNU_SOURCE -DMBEDTLS_CONFIG_FILE='"mbedtls_config_qnx.h"' -DHAVE_STDINT_H -DHAVE_INTTYPES_H -DHAVE_STRING_H -DHAVE_STDLIB_H -DHAVE_MEMCPY -DHAVE_MEMORY_H -DPACKAGE_VERSION='"2.11"' -DSTDC_HEADERS -Ithird_party/mbedtls -Isrc -Ithird_party/mbedtls/include -Ithird_party/mbedtls/library -Ithird_party/faad2/include -Ithird_party/faad2/libfaad -c src/iccoa*.c third_party/mbedtls/library/*.c $(find third_party/faad2/libfaad -maxdepth 1 -name '*.c' ! -name drm_dec.c)
gcc -D_GNU_SOURCE -DMBEDTLS_CONFIG_FILE='"mbedtls_config_qnx.h"' -Ithird_party/mbedtls -Isrc -Ithird_party/mbedtls/include "$root/integration/receiver.c" *.o -lpthread -lm -o "$tmp/receiver"
)
sha256sum -c dependencies.sha256
cp=build/carlinkpro.jar:$(cut -c67- dependencies.sha256 | paste -sd:)
kotlinc integration/Receiver.kt -cp "$cp" -d build/receiver.jar
mkdir "$tmp/state"
export FIXTURE_PASSWORD
FIXTURE_PASSWORD=$(openssl rand -hex 24)
params=(-keystore "$tmp/state/fixture.p12" -storetype PKCS12 -storepass:env FIXTURE_PASSWORD)
keytool -genkeypair -alias phone -keyalg EC -groupname secp256r1 -dname CN=EphemeralTest "${params[@]}"
keytool -genseckey -alias record -keyalg AES -keysize 256 "${params[@]}"
# Restart the entire JVM and receiver. The second invocation never supplies a pairing PIN.
for mode in enroll resume; do
    timeout 180 kotlin -cp "build/receiver.jar:$cp" ReceiverKt "$tmp/receiver" "${RUNS:-1}" "$tmp/state" "$mode"
done
