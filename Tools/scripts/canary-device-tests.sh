#!/usr/bin/env bash
set -euo pipefail

# Only use the disposable hosted runner, never a developer's attached device.
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
out="$RUNNER_TEMP/nagram-device-tests"
mkdir -p "$out"
trap 'echo "::error::Device check failed at line $LINENO" | tee -a "$out/build.txt"' ERR
echo "$GITHUB_SHA" >"$out/build.txt"
df -h "$RUNNER_TEMP" >>"$out/build.txt"
export ANDROID_AVD_HOME="$out/avd"
mkdir -p "$ANDROID_AVD_HOME"
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
shopt -s nullglob
apk=(TMessagesProj/build/outputs/apk/normal/staging/*-normal-x86_64.apk)
tests=(TMessagesProj/build/outputs/apk/androidTest/normal/staging/*.apk)
printf '%s\n' "${apk[@]}" "${tests[@]}" >>"$out/build.txt"
[[ ${#apk[@]} == 1 && ${#tests[@]} == 1 ]]
sha256sum "${apk[0]}" | tee -a "$out/build.txt"
./gradlew --stop
# Record the signed packages from the same job as the device run, including the ARM-only flavor.
tools="$ANDROID_HOME/build-tools/36.0.0"
normal=(TMessagesProj/build/outputs/apk/normal/staging/*.apk)
plugin=(TMessagesProj/build/outputs/apk/plugin/staging/*.apk)
[[ ${#normal[@]} == 4 && ${#plugin[@]} == 2 ]]
for package in "${normal[@]}" "${plugin[@]}"; do
    sha256sum "$package"
    "$tools/apksigner" verify --print-certs "$package" | grep -F 'certificate SHA-256 digest:'
    "$tools/aapt" dump badging "$package" | grep -E '^(package:|native-code:)'
done >"$out/packages.txt"
python3 - "$out/packages.txt" <<'PY'
from pathlib import Path
import os, re, sys
lines = Path(sys.argv[1]).read_text().splitlines()
assert len(lines) == 24, "Missing staging records"
assert len(set(lines[1::4])) == 1, "Mismatched signing certificates"
assert len(set(lines[2::4])) == 1, "Mismatched package versions"
assert "name='fork.risin42.nagramx'" in lines[2] and os.environ['GITHUB_SHA'][:7] in lines[2]
expected = {"arm64-v8a", "armeabi-v7a", "x86_64"}
found = set()
for path, arch in zip(lines[::4], lines[3::4]):
    flavor, abi = re.search(r'-(normal|plugin)-([\w-]+)\.apk$', path).groups()
    assert set(re.findall(r"'([^']+)'", arch)) == (expected if abi == "universal" else {abi})
    found.add((flavor, abi))
assert found == {("normal", abi) for abi in expected | {"universal"}} | {("plugin", abi) for abi in expected - {"x86_64"}}
print("::notice::Verified 6 staging signatures, application ids, revisions and ABI sets")
print("::notice::Staging APK SHA-256 " + " ".join(Path(row.split()[-1]).name + "=" + row.split()[0] for row in lines[::4]))
PY
# Verify both the Python sources and what actually made it into each signed flavor.
{
    python -B Tools/build-plugin-sdk-zip.py --check
    python -B Tools/test-plugin-sdk-account-context.py
    python -B Tools/test-plugin-sdk-compat.py
    if [[ -d TMessagesProj/build/outputs/apk/plugin/release ]]; then
        release_normal=(TMessagesProj/build/outputs/apk/normal/release/*.apk)
        release_plugin=(TMessagesProj/build/outputs/apk/plugin/release/*.apk)
        [[ ${#release_normal[@]} == 4 && ${#release_plugin[@]} == 2 ]]
        normal+=("${release_normal[@]}")
        plugin+=("${release_plugin[@]}")
    fi
    for package in "${normal[@]}"; do
        if unzip -Z1 "$package" 'assets/plugins_pysdk/*' 'assets/chaquopy/*' 2>/dev/null; then
            echo "Unexpected plugin SDK in $package"; exit 1
        fi
        echo "$package: no plugin assets"
    done
    for package in "${plugin[@]}"; do
        abi=${package##*-plugin-}
        for leaf in v.txt "sdk-${abi%.apk}.zip"; do
            unzip -p "$package" "assets/plugins_pysdk/$leaf" | cmp - "TMessagesProj/src/plugin/assets/plugins_pysdk/$leaf"
        done
        echo "$package: SDK matches checked-in assets"
    done
} >"$out/sdk.txt" 2>&1
image='system-images;android-34;google_apis;x86_64'
# Install the same system image on every attempt; a failed download must not skip the device tests.
for attempt in 1 2 3; do
    packages=("$image")
    if [[ ! -x "$ANDROID_HOME/emulator/emulator" ]]; then packages+=('emulator'); fi
    if sdkmanager "${packages[@]}" 2>&1 | tee "$out/sdk-install.log"; then
        echo "Android 14 system image ready on attempt $attempt" >>"$out/build.txt"
        break
    else
        code=${PIPESTATUS[0]}
        echo "SDK setup attempt=$attempt exit=$code" >>"$out/build.txt"
        grep -ioE 'failed to find package|failed to download|timed out|connection reset|no space left on device|not in gzip format|zip END header not found|licenses? not accepted|checksum mismatch|HTTP (response code: )?[45][[:digit:]]{2}|unknown host|SSLHandshakeException|unzip failed|access denied|error occurred while preparing' "$out/sdk-install.log" | sort -u >>"$out/build.txt" || true
        if [[ $attempt == 3 ]]; then echo "::error::Android SDK setup failed after $attempt attempts (exit $code)"; exit 1; fi
        sleep $((10 * attempt))
    fi
done
avdmanager create avd -n NagramXF_Test34 -k "$image" -d pixel_5 <<<no
serial=emulator-5556
adb start-server
if adb devices | grep -q '^emulator-'; then echo 'Runner already has an emulator' >>"$out/build.txt"; exit 1; fi
df -h "$RUNNER_TEMP" >>"$out/build.txt"
stat -c '%n %U:%G %a' /dev/kvm >>"$out/build.txt"
restore_kvm_group=false
pid=
cleanup() {
    local result=$?
    if [[ -n "$pid" ]]; then
        if [[ $result != 0 ]]; then
            grep -iE 'error|fatal|panic|warning|disk space|accel' "$out/boot.log" | tail -40 >>"$out/build.txt" || true
        fi
        kill "$pid" 2>/dev/null || true
    fi
    if [[ $restore_kvm_group == true ]]; then
        sudo -n chgrp kvm /dev/kvm
    fi
}
trap cleanup EXIT
if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
    # Keep mode 0660 and let only the hosted runner group use KVM for this step.
    [[ $(stat -c '%U:%G:%a' /dev/kvm) == root:kvm:660 ]]
    sudo -n chgrp "$(id -gn)" /dev/kvm 2>>"$out/build.txt"
    restore_kvm_group=true
fi
emulator -accel-check >>"$out/build.txt" 2>&1
emulator -list-avds >>"$out/build.txt" 2>&1
emulator -avd NagramXF_Test34 -port 5556 -no-window -no-audio -no-snapshot -no-boot-anim \
    -gpu swiftshader -camera-back none -cores 2 -memory 2048 -accel on >"$out/boot.log" 2>&1 &
pid=$!
for ((i=0; i<180; i++)); do
    if ! kill -0 "$pid" 2>/dev/null; then echo "::error::Emulator exited during boot"; tail -60 "$out/boot.log"; exit 1; fi
    if [[ $(adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true) == 1 ]]; then break; fi
    sleep 4
done
[[ $i -lt 180 ]] || { echo "::error::Android boot timeout"; tail -60 "$out/boot.log"; exit 1; }
[[ $(adb -s "$serial" emu avd name | tr -d '\r' | sed -n '1p') == NagramXF_Test34 ]]
adb -s "$serial" shell getprop ro.build.fingerprint | tee -a "$out/build.txt"
# Keep the disposable display awake across the full instrumentation time budget.
for attempt in {1..6}; do
    screen_timeout=unavailable
    if adb -s "$serial" shell settings put system screen_off_timeout 600000 2>>"$out/build.txt" &&
            value=$(adb -s "$serial" shell settings get system screen_off_timeout 2>>"$out/build.txt" | tr -d '\r'); then
        screen_timeout=$value
    fi
    printf 'screen_off_timeout attempt=%s value=%s\n' "$attempt" "$screen_timeout" >>"$out/build.txt"
    if [[ $screen_timeout == 600000 ]]; then break; fi
    if [[ $attempt != 6 ]]; then sleep 2; fi
done
[[ $screen_timeout == 600000 ]]
adb -s "$serial" install -t "${apk[0]}" 2>&1 | tee -a "$out/build.txt"
adb -s "$serial" install -t "${tests[0]}" 2>&1 | tee -a "$out/build.txt"
runner=$(adb -s "$serial" shell pm list instrumentation | tr -d '\r' | tee -a "$out/build.txt" | sed -n 's/^instrumentation:\([^ ]*\/org\.telegram\.ui\.CanaryInstrumentation\) (target=fork\.risin42\.nagramx)$/\1/p')
[[ -n "$runner" && "$runner" != *$'\n'* ]]
expected=$(grep -hE '^[[:space:]]*@Test\b' TMessagesProj/src/androidTest/java/org/telegram/ui/*Test.java | wc -l)
result=0
timeout 420 adb -s "$serial" shell am instrument -w -r -e freshAvd true "$runner" 2>&1 | tr -d '\r' | tee "$out/results.txt" || result=$?
printf 'instrumentation exit=%d expected=%d\n' "$result" "$expected" >>"$out/build.txt"
if [[ $result != 0 ]] ||
        ! grep -Fxq "INSTRUMENTATION_RESULT: stream=OK ($expected tests)" "$out/results.txt" ||
        ! grep -Fxq 'INSTRUMENTATION_CODE: -1' "$out/results.txt"; then
    adb -s "$serial" logcat -d -b main -v brief -s CanaryDevice:I | tail -180 >"$out/events.txt" || true
    adb -s "$serial" logcat -d -b system -v brief -s ActivityTaskManager:I ActivityManager:I | grep -F 'fork.risin42.nagramx' | tail -30 >>"$out/events.txt" || true
    adb -s "$serial" logcat -d -b crash -v brief | grep -E 'FATAL EXCEPTION|Process: fork\.risin42\.nagramx|[[:alnum:].]+(Error|Exception):|at (org\.telegram|xyz\.nextalone|tw\.nekomimi|androidx\.test)\.' | tail -80 >"$out/crash.txt" || true
    # Only annotate test identifiers, exception types and source locations from the disposable device.
    python3 - "$out" <<'PY'
import re, sys
from pathlib import Path
out = Path(sys.argv[1])
results = (out / 'results.txt').read_text(errors='replace')
started = re.findall(r'stream=START (\w+)', results)
for label in re.findall(r'stream=timeout: ([a-zA-Z 0-9-]{1,78}) root=', results)[:4]:
    print('::error::Timed out waiting for ' + label)
print('::error::Instrumentation started %d tests, last %s, chat DOWN delivered %d times' %
      (len(started), started[-1] if started else 'none', results.count('stream=chat DOWN delivered')))
for label, data in [('Crash', (out / 'crash.txt').read_text(errors='replace')),
                    ('Runner', results.partition('stream=Runner error')[2]),
                    *[('Failure', block.split('INSTRUMENTATION_STATUS_CODE:')[0]) for block in results.split('stream=FAIL ')[1:7]]]:
    if not data: continue
    name = re.match(r'\w+', data) if label == 'Failure' else None
    errors = re.findall(r'\b[\w.]+(?:Exception|Error)\b', data)
    frames = re.findall(r'at org\.telegram\.[\w.$]+\(([\w$]+\.java:\d+)\)', data)
    if not frames: frames = re.findall(r'at (org\.telegram\.[\w.$]+)\(', data)
    details = re.findall(r'(?:archive count|album adapter delta) expected:<\d+> but was:<\d+>|hidden row (?:selected|copied)|(?:[\w.$]+)?\.java:\d+|expected:<\d+> but was:<\d+>', data)
    extra = re.findall(r'\b(?:hidden row (?:selected|copied)|album adapter delta|archive count|expected:<\d+> but was:<\d+>)', data)
    print('::error::' + ' '.join(dict.fromkeys([label, name.group() if name else ''] + errors[:4] + frames[:5] + extra[:3] + details[:3])))
PY
    result=1
else
    echo "::notice::Android 14 passed all $expected tests on the signed x86_64 package. Verified ${#normal[@]} normal and ${#plugin[@]} plugin packages for SDK assets."
fi
# Still collect the independent package evidence on a failed device run.
checked_variants=0
for package in "${plugin[@]}"; do
    if [[ "$package" == *-plugin-arm64-v8a.apk ]]; then
        variant=$(basename "$(dirname "$package")")
        JAVA_OPTS=-Xmx5g apkanalyzer dex packages --defined-only "$package" |
            python3 Tools/scripts/canary-plugin-classes.py "$out/classes-$variant.txt"
        ((checked_variants+=1))
    fi
done
[[ $((checked_variants * 2)) == ${#plugin[@]} ]]
for package in "${apk[0]}" "${plugin[0]}"; do
    "$tools/aapt" dump resources "$package" | grep -E 'drawable/msg_archive([:[:space:]]|$)' > /dev/null
done
echo "::notice::Verified archive icon resource in both flavors"
exit "$result"
