"""Cases that distinguish legacy components from map vocabulary."""
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from check_standalone import check, check_apk, check_sources


class StandaloneTests(unittest.TestCase):
    def test_map_vocabulary(self):
        check("classes4.dex", b"shiwa\x0bshizukuishi\x06sumita")
        check("MapShare.java", b"android.media.projection.MediaProjection")

    def test_bridge_markers(self):
        for value in (b"dev.rikka.shizuku:api", b"Lrikka/shizuku/Shizuku;",
                      b"Lapp/bridge/ShellBridge;", b"SplitUserService", b"HiddenApiBypass"):
            with self.subTest(value=value), self.assertRaises(SystemExit):
                check("input", value)

    def test_restored_legacy_tree(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            source = root / "app/src/main/java/bridge/ShellBridge.java"
            source.parent.mkdir(parents=True)
            (root / "app/aauto.gradle").touch()
            source.write_text("class ShellBridge {}")
            with self.assertRaisesRegex(SystemExit, "unexpected legacy marker"):
                check_sources(root)

    def test_packaged_inputs(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "sample.apk"
            for manifest, extra in (("moe.shizuku.manager.permission.API_V23", b""),
                                    ("plain", b"Lrikka/shizuku/ShizukuProvider;"),
                                    ("plain", b"shizukuishi")):
                with ZipFile(path, "w") as z:
                    z.writestr("AndroidManifest.xml", manifest.encode("utf-16le"))
                    z.writestr("classes.dex", b"CarSurfacePane WebPane")
                    z.writestr("classes2.dex", b"SessionPolicy VelaCarAppService " + extra)
                if extra == b"shizukuishi":
                    check_apk(path)
                else:
                    with self.assertRaises(SystemExit):
                        check_apk(path)


if __name__ == "__main__":
    unittest.main()
