#!/bin/sh
# Downloads the speech models from this repository's release «models-1» into the APK's assets. Needs gh (GH_TOKEN in CI).
set -eu
cd "$(dirname "$0")/.."
mkdir -p app/src/main/assets
cd app/src/main/assets
if ! shasum -a 256 -c ../../../../tools/models.sha256 >/dev/null 2>&1; then
    gh release download models-1 -R "${GITHUB_REPOSITORY:-davnozdu/openvision-android}" --clobber -p '*.tzf' -p '*.bin' -p '*.onnx'
fi
shasum -a 256 -c ../../../../tools/models.sha256
