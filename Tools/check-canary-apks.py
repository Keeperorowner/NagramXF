#!/usr/bin/env python3
"""Verify the contents of the two standalone Canary APKs before upload."""

from pathlib import Path
from zipfile import ZipFile

ARM_ABIS = {"armeabi-v7a", "arm64-v8a"}
ALL_ABIS = ARM_ABIS | {"x86", "x86_64"}
BASE_LIBS = {"libtmessages.49.so", "libtwidget.so", "libmaplibre.so"}
PLUGIN_LIBS = {"libaliuhook.so", "libchaquopy_java.so", "libpython3.11.so"} | {
    f"lib{name}_{suffix}.so"
    for name in ("crypto", "ssl", "sqlite3")
    for suffix in ("chaquopy", "python")
}
PLUGIN_ASSET_DIRS = ("assets/chaquopy/", "assets/plugins_pysdk/")
PLUGIN_ASSETS = {
    "assets/chaquopy/app.imy",
    "assets/chaquopy/bootstrap.imy",
    "assets/chaquopy/build.json",
    "assets/chaquopy/cacert.pem",
    "assets/chaquopy/requirements-common.imy",
    "assets/chaquopy/stdlib-common.imy",
    "assets/plugins_pysdk/v.txt",
}


def verify_apk(directory, label, expected_abis, *, plugins):
    apks = sorted(directory.glob("*.apk"))
    if len(apks) != 1 or not apks[0].name.endswith(f"-{label}.apk"):
        raise SystemExit(f"Expected exactly one *-{label}.apk in {directory}, got {apks}")
    apk = apks[0]
    with ZipFile(apk) as archive:
        paths = set(archive.namelist())
    native_paths = [p.split("/") for p in paths if p.startswith("lib/") and p.endswith(".so")]
    actual_abis = {abi for _, abi, _ in native_paths}
    if actual_abis != expected_abis:
        raise SystemExit(f"{apk.name}: expected ABIs {sorted(expected_abis)}, got {sorted(actual_abis)}")

    required = {
        f"lib/{abi}/{lib}"
        for abi in expected_abis
        for lib in BASE_LIBS | (PLUGIN_LIBS | {"libc++_shared.so"} if plugins else set())
    }
    if plugins:
        required.update(PLUGIN_ASSETS)
        for abi in expected_abis:
            required.update((
                f"assets/chaquopy/bootstrap-native/{abi}/java/chaquopy.so",
                f"assets/chaquopy/stdlib-{abi}.imy",
                f"assets/chaquopy/requirements-{abi}.imy",
                f"assets/plugins_pysdk/sdk-{abi}.zip",
            ))
    else:
        unexpected = sorted(p for p in paths if p.startswith(PLUGIN_ASSET_DIRS))
        unexpected += sorted("/".join(p) for p in native_paths if p[2] in PLUGIN_LIBS)
        if unexpected:
            raise SystemExit(f"{apk.name}: unexpected plugin files: {unexpected[:10]}")
    missing = sorted(required - paths)
    if missing:
        raise SystemExit(f"{apk.name}: missing files: {missing}")
    print(f"{apk.name}: verified {', '.join(sorted(actual_abis))}; plugins {'on' if plugins else 'off'}")


def main():
    outputs = Path(__file__).resolve().parents[1] / "TMessagesProj/build/outputs/apk"
    verify_apk(outputs / "plugin/staging", "full", ARM_ABIS, plugins=True)
    verify_apk(outputs / "normal/staging", "lite", ALL_ABIS, plugins=False)


if __name__ == "__main__":
    main()
