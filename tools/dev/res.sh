#!/bin/bash
# res.sh <results branch>: fetches the pictures and logs of a cloud run-through, only when they're new.
cd "$(git -C "$(dirname "$0")" rev-parse --show-toplevel)"; git fetch -q origin "$1" 2>/dev/null || { echo "no branch $1"; exit; }
h=$(git rev-parse FETCH_HEAD); [ "$(cat /tmp/res_$1 2>/dev/null)" = "$h" ] && { echo "nothing new on $1"; exit; }
echo $h > /tmp/res_$1; rm -rf /tmp/v/$1; mkdir -p /tmp/v/$1; git archive FETCH_HEAD shots | tar -x -C /tmp/v/$1 --strip-components=1; ls /tmp/v/$1 | tr '\n' ' '; echo
