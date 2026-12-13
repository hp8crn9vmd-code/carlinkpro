#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./verify.sh
mkdir -p .deps build
while read -r p; do
  file=.deps/${p##*/}.jar
  if [[ ! -f $file ]]; then
    curl -fsSL "https://repo.maven.apache.org/maven2/$p.jar" -o "$file.tmp"
    mv "$file.tmp" "$file"
  fi
done < dependencies
sha256sum -c dependencies.sha256
cp=$(cut -c67- dependencies.sha256 | paste -sd:)
mapfile -t tests < <(find android engine -path '*/test/*.kt' | sort)
kotlinc android/*/src/main/kotlin engine/main -cp "$cp" -d build/carlinkpro.jar
kotlinc "${tests[@]}" -cp "build/carlinkpro.jar:$cp" -Xfriend-paths=build/carlinkpro.jar -d build/tests.jar
classes=()
for f in "${tests[@]}"; do
  classes+=("$(awk '/^package /{print $2}' "$f").$(basename "$f" .kt)")
done
kotlin -cp "build/tests.jar:build/carlinkpro.jar:$cp" org.junit.runner.JUnitCore "${classes[@]}"
