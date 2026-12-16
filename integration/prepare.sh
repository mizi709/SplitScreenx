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
mkdir -p app/libs core/libs
base=https://github.com/PimpinPumpkin/Vela/releases/download
fetch_runtime() {
    local folder=$1 file=$2 checksum=$3
    if ! echo "$checksum  $file" | sha256sum --check --status; then
        curl --retry 3 --retry-all-errors -fsSL -o "$file.part" "$base/$folder/${file##*/}"
        echo "$checksum  $file.part" | sha256sum --check
        mv "$file.part" "$file"
    fi
    unzip -tq "$file"
}
fetch_runtime obf-runtime core/libs/gnu-trove-osmand.jar f485614b9407f27a4777910604fe494f49a4541438cb7f7c24df54eb2a988cd7
fetch_runtime obf-runtime core/libs/kxml2-vela.jar 5143e831f3b887a17aed12d8ec948e297081c79c93ce46e04fff1fbf9aa31dab
fetch_runtime obf-runtime core/libs/osmand-java.jar 6583dc3df3739337c1b20a8dfd69816aa7ec60414d004feddcae3865524ea698
fetch_runtime obf-runtime core/libs/osmand-shared-jvm.jar 2154b9d6372e0a1f9454dc9e3604bf1124e44fb1a87fc033135ec76b5cd0de36
fetch_runtime cronet-runtime app/libs/cronet-159.0.8154.58.aar aba0f2a035c0b4af98589d486ff415fb271293fd68b6d1f56a09f16de70af371
fetch_runtime tts-runtime app/libs/sherpa-onnx-1.13.3.aar 243ad797a3b6e75ebbeaf7a2ab4aec0777e7d71b730685abb762a120940b07b6
