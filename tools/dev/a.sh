#!/bin/bash
# compile the Android app
export ANDROID_HOME=/opt/tools/sdk
cd "$(git -C "$(dirname "$0")" rev-parse --show-toplevel)/android"
/opt/gradle/bin/gradle ${1:-:app:compileReleaseKotlin} -q --console=plain 2>&1 | grep -vE "Picked up|^w: |warning:|^$|Deprecated|deprecat" | head -${2:-40}
echo "android exit ${PIPESTATUS[0]}"
