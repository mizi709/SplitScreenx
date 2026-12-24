"""Fail on known legacy bridge markers in active inputs, generated v4 or a supplied APK."""
import argparse
from pathlib import Path
import re
import zipfile

ROOT = Path(__file__).resolve().parents[1]
HOST = Path("com/splitscreenx/auto")
LEGACY = re.compile(
    rb"rikka[./](?:shizuku|sui)|shizuku(?:provider|binderwrapper|service|permission|manager)"
    rb"|shizuku[_./:]|shellbridge|splituserservice|hiddenapibypass", re.I
)
REQUIRED = (b"CarSurfacePane", b"WebPane", b"SessionPolicy", b"VelaCarAppService")


def check(label, data):
    match = LEGACY.search(data.replace(b"\0", b"") if str(label).endswith(".xml") else data)
    if match:
        raise SystemExit(f"{label}: unexpected legacy marker {match[0]!r}")


def scan_tree(path):
    if not path.is_dir():
        raise SystemExit(f"Missing source tree: {path}")
    for source in path.rglob("*"):
        if source.suffix in (".java", ".kt", ".xml", ".kts", ".gradle") and source.is_file():
            check(source, source.read_bytes())


def check_sources(root, merged=False):
    app = root / "app"
    scan_tree(app / "src/standalone")
    scan_tree(app / "src/main/res")
    for name in ("src/main/AndroidManifest.xml", "aauto.gradle"):
        check(name, (app / name).read_bytes())
    project = root / "vela/app"
    if not (root / "vela").exists() and not merged:
        return
    main = project / "src/main"
    scan_tree(main / "java" / HOST)
    for name in ("build.gradle.kts", "aauto.gradle", "src/main/AndroidManifest.xml",
                 "src/main/res/values/split_strings.xml"):
        check(name, (project / name).read_bytes())
    phone = (main / "java" / HOST / "MainActivity.java").read_text()
    for old in ("Install Vela separately", "Pasang Vela berasingan", "Try Vela · 60/40", "Cuba Vela · 60/40"):
        if old in phone:
            raise SystemExit(f"Legacy Vela instructions survived integration: {old}")
    if merged:
        manifest = project / "build/intermediates/packaged_manifests/debug/processDebugManifestForPackage/AndroidManifest.xml"
        check(manifest, manifest.read_bytes())


def check_apk(path):
    missing = set(REQUIRED)
    with zipfile.ZipFile(path) as apk:
        check("AndroidManifest.xml", apk.read("AndroidManifest.xml"))
        for entry in apk.infolist():
            if entry.filename.endswith(".dex"):
                data = apk.read(entry)
                check(entry.filename, data)
                missing = {marker for marker in missing if marker not in data}
    if missing:
        raise SystemExit(f"Missing RC4 DEX markers: {sorted(missing)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--merged", action="store_true")
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    if args.apk:
        check_apk(args.apk)
    else:
        check_sources(ROOT, args.merged)
    print("Standalone marker checks passed")
