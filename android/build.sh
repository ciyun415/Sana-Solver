#!/usr/bin/env bash
# 紗奈解題助手手工建置：aapt2 -> javac -> d8 -> zipalign -> apksigner
# 不用 Gradle（daemon 在沙盒跑不起來）。ML Kit 依賴由 fetch-deps.py 下載到 deps/，
# 本腳本手工合併 AAR 的 classes/res/assets/jni。
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$PROJECT_DIR"

JDK_DIR="${JDK_DIR:-$HOME/workspace/trio-android/tools/jdk}"
SDK_DIR="${SDK_DIR:-$HOME/workspace/trio-android/tools/android-sdk}"
BT="$SDK_DIR/build-tools/36.1.0"
ANDROID_JAR="$SDK_DIR/platforms/android-36/android.jar"
OUT_APK="${OUT_APK:-$HOME/workspace/your_files/SanaSolver-1.1.1.apk}"
KEYSTORE="$PROJECT_DIR/sana-solver.keystore"
PASSWORD_FILE="$PROJECT_DIR/keystore-password.txt"
KEY_ALIAS="sanasolver"

export PATH="$JDK_DIR/bin:$PATH"

# 排除：appcompat（ML Kit 執行期用不到、res 太多）
# 注意：transport-backend-cct 不可排除！ML Kit 初始化會載入 CCTDestination，
# 1.0.1/1.0.2 排除它造成 OCR 初始化 NoClassDefFound（庫咪實機撞到）
EXCLUDE_PREFIXES="appcompat-"

rm -rf build
mkdir -p build/gen build/classes build/dex build/assets build/lib "$(dirname "$OUT_APK")"

echo "[1/7] 解開 AAR 依賴"
python3 - <<PY
import zipfile, os, shutil, re
exclude_prefixes = tuple("$EXCLUDE_PREFIXES".split())
packages = []
for name in sorted(os.listdir("deps")):
    if name.startswith(exclude_prefixes) or not name.endswith(".aar"):
        continue
    z = zipfile.ZipFile(os.path.join("deps", name))
    dest = os.path.join("build", "deps", name[:-4])
    os.makedirs(dest, exist_ok=True)
    z.extractall(dest)
    manifest = os.path.join(dest, "AndroidManifest.xml")
    if os.path.exists(manifest):
        text = open(manifest, encoding="utf-8", errors="ignore").read()
        m = re.search(r'package="([^"]+)"', text)
        if m:
            packages.append(m.group(1))
    # assets 合併
    assets = os.path.join(dest, "assets")
    if os.path.isdir(assets):
        shutil.copytree(assets, "build/assets", dirs_exist_ok=True)
    # native libs 只留 ARM（手機用），x86 模擬器不支援
    for abi in ("arm64-v8a", "armeabi-v7a"):
        jni = os.path.join(dest, "jni", abi)
        if os.path.isdir(jni):
            out = os.path.join("build", "lib", abi)
            os.makedirs(out, exist_ok=True)
            for f in os.listdir(jni):
                shutil.copy(os.path.join(jni, f), os.path.join(out, f))
open("build/extra-packages.txt", "w").write(":".join(sorted(set(packages))))
print("extra packages:", len(set(packages)))
PY

echo "[2/7] aapt2 compile"
"$BT/aapt2" compile --dir app/src/main/res -o build/res-app.zip
RES_ZIPS="build/res-app.zip"
for d in build/deps/*/res; do
    [ -d "$d" ] || continue
    name="$(basename "$(dirname "$d")")"
    # res 目錄可能是空的
    if [ -n "$(find "$d" -type f | head -1)" ]; then
        "$BT/aapt2" compile --dir "$d" -o "build/res-$name.zip"
        RES_ZIPS="$RES_ZIPS build/res-$name.zip"
    fi
done

echo "[3/7] aapt2 link"
EXTRA_PACKAGES="$(cat build/extra-packages.txt)"
# shellcheck disable=SC2086
"$BT/aapt2" link \
    -o build/unsigned.apk \
    -I "$ANDROID_JAR" \
    --manifest app/src/main/AndroidManifest.xml \
    -A build/assets \
    --java build/gen \
    --extra-packages "$EXTRA_PACKAGES" \
    --min-sdk-version 26 \
    --target-sdk-version 36 \
    --version-code 11 \
    --version-name 1.1.1 \
    $RES_ZIPS

echo "[4/7] javac"
CLASSPATH="$(find build/deps -name 'classes.jar' | tr '\n' ':')$(ls deps/*.jar 2>/dev/null | tr '\n' ':')"
find app/src/main/java build/gen -name '*.java' > build/sources.txt
"$JDK_DIR/bin/javac" \
    -encoding UTF-8 \
    -source 8 -target 8 \
    -classpath "$ANDROID_JAR:$CLASSPATH" \
    -Xlint:-options \
    -d build/classes \
    @build/sources.txt

echo "[5/7] d8"
DEX_INPUTS="$(find build/classes -name '*.class')"
for jar in $(find build/deps -name 'classes.jar') $(find build/deps -path '*/libs/*.jar') deps/*.jar; do
    case "$jar" in *appcompat*) continue;; esac
    DEX_INPUTS="$DEX_INPUTS $jar"
done
# shellcheck disable=SC2086
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex $DEX_INPUTS

python3 - <<'PY'
import zipfile, os
with zipfile.ZipFile("build/unsigned.apk", "a", zipfile.ZIP_STORED) as z:
    for name in sorted(os.listdir("build/dex")):
        if name.endswith(".dex"):
            z.write(os.path.join("build/dex", name), name)
    for root, _, files in os.walk("build/lib"):
        for f in files:
            path = os.path.join(root, f)
            arc = "lib/" + os.path.relpath(path, "build/lib")
            z.write(path, arc)
PY

echo "[6/7] zipalign"
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk

echo "[7/7] apksigner sign + verify"
"$BT/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "file:$PASSWORD_FILE" \
    --key-pass "file:$PASSWORD_FILE" \
    --out "$OUT_APK" \
    build/aligned.apk

"$BT/apksigner" verify --verbose "$OUT_APK"
echo "[8/8] dex 引用類別完整性檢查"
python3 check-dex.py "$OUT_APK" "$ANDROID_JAR"
echo "APK：$OUT_APK"
ls -l "$OUT_APK"
sha256sum "$OUT_APK"
