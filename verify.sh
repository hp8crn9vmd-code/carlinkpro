#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
diff -u <(cut -d' ' -f2 sources.lock | sort) <({ find android device -name "*.kt"; echo LICENSE; } | sort) || exit 1
while read -r hash path; do
  [[ $(git hash-object --no-filters "$path") == "$hash" ]] || { echo "Changed upstream file $path"; exit 1; }
done < sources.lock
