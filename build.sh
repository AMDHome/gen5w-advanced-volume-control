#!/bin/bash
# Build the Advanced Volume Control (advanced-Volume-Control) NEMESIS package.
#
# usage: ./build.sh <version>        e.g. ./build.sh 0.1
#
# Outputs in dist/:
#   advanced-volume-control-<version>.zip       NEMESIS package (nemesis install --update over ADB)
#   advanced-volume-control-<version>-usb.zip   the same, wrapped for USB install: extract onto a drive's root
#   AdvVolumeControl.apk                 the app on its own (adb install -r)
#   SHA256SUMS
#
# Needs: Java 17+ and the Android SDK ($ANDROID_HOME, default ~/Android/Sdk) with a platform and
# build-tools (aapt2, d8, zipalign, apksigner). No Gradle, no NDK.
# Signing: the same key as the dashcam: $ADVVOL_KEYSTORE (default ../dashcam-signing/dashcam.jks),
# alias $ADVVOL_KEY_ALIAS (default dashcam), password from $ADVVOL_KEY_PASS or else pass.txt beside
# the keystore. Every release must use the same key, or installs over an older one fail. The build
# stops if the signer isn't SIGNING_CERT_SHA256 (forks with their own key put its digest here, from
# apksigner verify --print-certs).
set -euo pipefail

SIGNING_CERT_SHA256=f1b79872334e01221324f7229b720b1ae4b864310d7496a35db5946b6de5b252

VERSION=${1:?usage: build.sh <version>}
HERE=$(cd "$(dirname "$0")" && pwd)
ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
ANDROID_JAR=$(ls -d "$ANDROID_HOME"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1)
BT=$(ls -d "$ANDROID_HOME"/build-tools/* 2>/dev/null | sort -V | tail -1)
DIST=$HERE/dist
KEYSTORE=${ADVVOL_KEYSTORE:-$HERE/../dashcam-signing/dashcam.jks}
ALIAS=${ADVVOL_KEY_ALIAS:-dashcam}
if [ -n "${ADVVOL_KEY_PASS:-}" ]; then KS_PASS=env:ADVVOL_KEY_PASS
else KS_PASS=file:$(dirname "$KEYSTORE")/pass.txt; fi

die() { echo "build: $*" >&2; exit 1; }
[[ $VERSION =~ ^[0-9]+(\.[0-9]+){0,2}$ ]] || die "version must look like 0.1 or 1.2.3"
[ -f "$ANDROID_JAR" ] || die "no android.jar under $ANDROID_HOME/platforms"
for t in aapt2 d8 zipalign apksigner; do [ -x "$BT/$t" ] || die "no $t in $BT"; done
[ -f "$KEYSTORE" ] || die "keystore not found: $KEYSTORE"
python3 -I -c 'import json,sys; json.load(open(sys.argv[1]))' "$HERE/assets/streams.json" \
    || die "assets/streams.json isn't valid JSON"

# versionCode from the version: 1.2.3 -> 10203 (each part 0-99)
IFS=. read -r MAJ MIN PAT _ <<< "$VERSION.0.0"
CODE=$(( MAJ * 10000 + ${MIN:-0} * 100 + ${PAT:-0} ))

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# The app: resources and assets, Java (org.json and the framework come from the unit), dex, sign
"$BT/aapt2" compile --dir "$HERE/res" -o "$work/res.zip"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest "$HERE/AndroidManifest.xml" -A "$HERE/assets" \
    --min-sdk-version 19 --target-sdk-version 19 \
    --version-code "$CODE" --version-name "$VERSION" --replace-version \
    --java "$work/gen" -o "$work/base.apk" "$work/res.zip"
javac -source 8 -target 8 -Xlint:-options -bootclasspath "$ANDROID_JAR" -d "$work/classes" \
    $(find "$HERE/java" "$work/gen" -name '*.java')
"$BT/d8" --release --min-api 19 --lib "$ANDROID_JAR" --output "$work" $(find "$work/classes" -name '*.class')
cp "$work/base.apk" "$work/unsigned.apk"
(cd "$work" && zip -q -X unsigned.apk classes.dex)
"$BT/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$ALIAS" --ks-pass "$KS_PASS" --min-sdk-version 19 \
    --out "$work/AdvVolumeControl.apk" "$work/aligned.apk"
rm -f "$work/AdvVolumeControl.apk.idsig"
certs=$("$BT/apksigner" verify --min-sdk-version 19 --print-certs "$work/AdvVolumeControl.apk" 2>/dev/null) \
    || die "signature doesn't verify for API 19"
grep -qi "certificate SHA-256 digest: $SIGNING_CERT_SHA256\$" <<< "$certs" \
    || die "signed with the wrong key (expected certificate SHA-256 $SIGNING_CERT_SHA256)"

# The NEMESIS package
stage=$work/package
cp -R "$HERE/package" "$stage"
mkdir -p "$stage/app"
cp "$work/AdvVolumeControl.apk" "$stage/app/AdvVolumeControl.apk"
[ -f "$HERE/LICENSE" ] && cp "$HERE/LICENSE" "$stage/LICENSE"
python3 -I - "$stage/NEMESIS.data" "$VERSION" <<'EOF'
import sys
p, v = sys.argv[1], sys.argv[2]
s = open(p).read()
assert "@VERSION@" in s
open(p, "w").write(s.replace("@VERSION@", v))
EOF

mkdir -p "$DIST"
python3 -I - "$stage" "$DIST/advanced-volume-control-$VERSION.zip" "$DIST/advanced-volume-control-$VERSION-usb.zip" <<'EOF'
import sys, zipfile
from pathlib import Path
src, out, usb = Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3])
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for p in sorted(src.rglob("*")):
        if p.is_file() and not p.name.startswith((".", "._")):
            z.write(p, p.relative_to(src).as_posix())
# NEMESIS's USB handler wants a type=install descriptor at the drive root.
with zipfile.ZipFile(usb, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("NEMESIS.data", "[nemesis]\nversion=1.0\ntype=install\npath=packages/advanced-volume-control.zip\n")
    z.write(out, "packages/advanced-volume-control.zip")
EOF
cp "$work/AdvVolumeControl.apk" "$DIST/AdvVolumeControl.apk"
(cd "$DIST" && sha256sum -- "advanced-volume-control-$VERSION.zip" "advanced-volume-control-$VERSION-usb.zip" AdvVolumeControl.apk > SHA256SUMS)
echo "built:"
ls -l "$DIST" | tail -n +2
