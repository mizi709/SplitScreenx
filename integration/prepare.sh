#!/bin/bash
set -euo pipefail
rev=$(cat integration/vela.rev)
[[ "$rev" =~ ^[a-f0-9]{40}$ ]]
test ! -e vela
mkdir vela
git -C vela init -q
git -C vela fetch --depth 1 https://github.com/PimpinPumpkin/Vela.git "$rev"
git -C vela checkout -q --detach FETCH_HEAD
test "$(git -C vela rev-parse HEAD)" = "$rev"
python3 integration/merge.py vela
bash integration/test.sh
cd vela
printf '\nappVersionName=4.0.0-dev\nappVersionCode=40\n' >> gradle.properties
mkdir -p app/libs
v=$(sed -n 's/^vela.cronetVersion=//p' gradle.properties)
base=https://github.com/PimpinPumpkin/Vela/releases/download
curl --retry 3 -fsSL -o "app/libs/cronet-$v.aar" "$base/cronet-runtime/cronet-$v.aar"
curl --retry 3 -fsSL -o app/libs/sherpa-onnx-1.13.3.aar "$base/tts-runtime/sherpa-onnx-1.13.3.aar"
for file in app/libs/{cronet-*,sherpa-onnx-*}.aar; do unzip -tq "$file"; done
