#!/usr/bin/env bash
# Build checks that do NOT replace testing on the TV. Run after ./build.sh.
#   1. ASM verifier over every desugared method   2. app-internal call resolution / invoke kinds
#   3. no invoke-custom left in the dex           4. signer + version of the built APK
set -euo pipefail
cd "$(dirname "$0")/.."
ASM=/usr/share/java/asm-9.7.jar:/usr/share/java/asm-commons-9.7.jar:/usr/share/java/asm-tree-9.7.jar:/usr/share/java/asm-analysis-9.7.jar
mkdir -p build/tool
javac -nowarn -cp "$ASM" -d build/tool tools/desugar/Verify.java tools/desugar/Resolve.java
java -cp "build/tool:$ASM" Verify build/desugared
java -cp "build/tool:$ASM" Resolve build/desugared
n=$(dexdump -d build/dex/classes.dex | grep -c invoke-custom || true)
echo "invoke-custom in dex: $n"; [ "$n" = 0 ]
apksigner verify --print-certs build/TVHome.apk | grep -E "SHA-256|Signer #1 certificate DN"
aapt2 dump badging build/TVHome.apk | grep -E "^package:"
