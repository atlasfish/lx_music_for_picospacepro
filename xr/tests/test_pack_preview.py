import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZIP_STORED, ZipFile

from pack_preview import collect_preview, pack_preview


class PackPreviewTests(unittest.TestCase):
    def setUp(self):
        work_dir = TemporaryDirectory()
        self.addCleanup(work_dir.cleanup)
        self.root = Path(work_dir.name)
        self.preview = self.root / "release" / "Preview.html"
        self.preview.parent.mkdir()
        self.output = self.root / "Share.zip"

    def write_asset(self, name):
        path = self.preview.parent / name
        path.parent.mkdir(exist_ok=True, parents=True)
        path.write_bytes(name.encode())

    def test_archives_only_viewing_assets_and_preserves_controls(self):
        html = '''<!doctype html>
<nav><a href="#rhythm">律动</a><a download href="preview.APK"><b>下载</b></a></nav>
<video controls poster="QA/cover.png" src="Take.mp4"></video>
<button data-at="5.1">切景</button>
<a href="QA/Rhythm-timeline.json">时间点</a>
<a href="Take.mp4">原始视频</a><a href='QA/README.md#notes'>长测报告</a>
<script>
const pairs=[["liveSettingsN","liveSettings"],["liveSyncN","liveSync"]]
get(id).src="QA/Soak14/"+file+"14.png"
</script>'''.replace("\n", "\r\n")
        self.preview.write_bytes(html.encode())
        assets = {
            "QA/cover.png", "Take.mp4", "QA/Rhythm-timeline.json",
            "QA/Soak14/liveSettingsN14.png", "QA/Soak14/liveSettings14.png",
            "QA/Soak14/liveSyncN14.png", "QA/Soak14/liveSync14.png",
        }
        for name in assets | {"preview.APK", "QA/README.md", "QA/unreferenced.png", "QA/run.log"}:
            self.write_asset(name)

        pack_preview(self.preview, self.output)

        self.assertEqual(self.preview.read_bytes(), html.encode())
        with ZipFile(self.output) as archive:
            self.assertCountEqual(archive.namelist(), assets | {"Preview.html"})
            self.assertTrue(all(entry.compress_type == ZIP_STORED for entry in archive.infolist()))
            page = archive.read("Preview.html").decode()
            self.assertEqual(page, html.replace('<a download href="preview.APK"><b>下载</b></a>', "")
                             .replace("<a href='QA/README.md#notes'>长测报告</a>", ""))
            for name in assets:
                self.assertEqual(archive.read(name), name.encode())
        digest = hashlib.sha256(self.output.read_bytes()).hexdigest()
        self.assertEqual(self.output.with_suffix(".zip.sha256").read_text(), f"{digest}  Share.zip\n")

    def test_missing_dynamic_asset_fails_before_writing(self):
        self.preview.write_text('''<script>get(id).src="QA/Soak11/"+file+"11.png"</script>''')
        with self.assertRaisesRegex(FileNotFoundError, "QA/Soak11/liveSettings11.png"):
            pack_preview(self.preview, self.output)
        self.assertFalse(self.output.exists())

    def test_rejects_references_outside_preview(self):
        for href in ("../escape.png", "%2e%2e/escape.png", "/escape.png",
                     "https://example.com/escape.png", "//example.com/escape.png"):
            with self.subTest(href=href):
                self.preview.write_text(f'<img src="{href}">')
                with self.assertRaisesRegex(ValueError, "escapes|External"):
                    collect_preview(self.preview)


if __name__ == "__main__":
    unittest.main()
