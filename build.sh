#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

cd "$(dirname "$0")"

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
api="${ANDROID_API:-36}"
build_tools="${BUILD_TOOLS:-36.0.0}"
jar="$sdk/platforms/android-$api/android.jar"
tools="$sdk/build-tools/$build_tools"
keystore="${KEYSTORE:-$HOME/.android/debug.keystore}"
keystore_pass="${KEYSTORE_PASS:-android}"
apk_out="PhoneAgents.apk"

for bin in aapt2 javac java zip python3; do
  if ! command -v "$bin" >/dev/null 2>&1; then
    echo "Missing required tool: $bin" >&2
    exit 1
  fi
done

for req in "$jar" "$tools/lib/d8.jar" "$tools/lib/apksigner.jar" "$keystore"; do
  if [[ ! -r "$req" ]]; then
    echo "Missing required file: $req" >&2
    exit 1
  fi
done

out="$(mktemp -d "$PWD/build.XXXXXXXX")"
trap 'rm -rf -- "$out"' EXIT
mkdir -p "$out/classes"

(
  aapt2 compile --dir res -o "$out/res.zip"
  aapt2 link -o "$out/base.apk" --manifest AndroidManifest.xml -I "$jar" "$out/res.zip"
) &
pid_aapt=$!

javac --release 11 -Xlint:all -Werror -J-XX:TieredStopAtLevel=1 \
  -classpath "$jar" -d "$out/classes" *.java &
pid_javac=$!

status=0
wait "$pid_aapt" || status=$?
wait "$pid_javac" || status=$?
if (( status != 0 )); then
  exit "$status"
fi

mapfile -t class_files < <(find "$out/classes" -name '*.class' | sort)
if (( ${#class_files[@]} == 0 )); then
  echo "No compiled .class files found" >&2
  exit 1
fi

java -Xmx512m -XX:TieredStopAtLevel=1 -cp "$tools/lib/d8.jar" \
  com.android.tools.r8.D8 --release --lib "$jar" --min-api 29 \
  --output "$out" "${class_files[@]}"

(cd "$out" && zip -q -0 -X base.apk classes.dex)

KS_PASS="$keystore_pass" java -XX:TieredStopAtLevel=1 -jar "$tools/lib/apksigner.jar" sign \
  --ks "$keystore" --ks-pass env:KS_PASS \
  --min-sdk-version 29 \
  --v1-signing-enabled false --v2-signing-enabled true \
  --v3-signing-enabled true --v4-signing-enabled false \
  --out "$out/$apk_out" "$out/base.apk"

java -XX:TieredStopAtLevel=1 -jar "$tools/lib/apksigner.jar" verify \
  --min-sdk-version 29 "$out/$apk_out"

summary="$(python3 - "$out/$apk_out" AndroidManifest.xml <<'PY'
import hashlib
from pathlib import Path
import re
import struct
import sys
import zipfile

apk = Path(sys.argv[1])
manifest = Path(sys.argv[2]).read_text(encoding='utf-8')
raw = apk.read_bytes()
misaligned = []

with zipfile.ZipFile(apk) as zf:
    for info in zf.infolist():
        if info.compress_type != zipfile.ZIP_STORED:
            continue
        off = info.header_offset
        sig, _, _, _, _, _, _, _, _, fn_len, ex_len = struct.unpack_from('<IHHHHHIIIHH', raw, off)
        if sig != 0x04034B50:
            raise SystemExit(f'Invalid ZIP local header for {info.filename}')
        data_off = off + 30 + fn_len + ex_len
        if data_off % 4 != 0:
            misaligned.append((info.filename, data_off))

if misaligned:
    bad = ', '.join(f'{name}@{off}' for name, off in misaligned)
    raise SystemExit(f'Uncompressed APK entries not 4-byte aligned: {bad}')

vc = re.search(r'android:versionCode="([^"]+)"', manifest)
vn = re.search(r'android:versionName="([^"]+)"', manifest)
code = vc.group(1) if vc else '?'
name = vn.group(1) if vn else '?'
digest = hashlib.sha256(raw).hexdigest()
print(f'Built PhoneAgents.apk v{name} (versionCode {code}) | {len(raw):,} bytes | sha256 {digest}')
PY
)"

mv -f "$out/$apk_out" "$apk_out"
rm -f -- "${apk_out}.idsig"
printf '%s\n' "$summary"
