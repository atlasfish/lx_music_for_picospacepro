import tempfile
import unittest
from contextlib import redirect_stderr
from io import StringIO
from pathlib import Path
from unittest.mock import patch

import verify_handoff
from verify_handoff import check_links, check_preview, markdown_lines


class HandoffLinkTests(unittest.TestCase):
    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name)
        self.release = self.root / "release"
        self.release.mkdir()
        self.preview = self.release / "Preview.html"

    def test_preview_checks_relative_links_from_its_own_directory(self):
        (self.root / "notes.md").touch()
        (self.release / "录屏 1.mp4").touch()
        (self.release / "cover&stage.png").touch()
        self.preview.write_text(
            '<VIDEO SRC="%E5%BD%95%E5%B1%8F%201.mp4?rev=4#t=1"'
            ' poster="cover&amp;stage.png"></VIDEO>\n'
            '<a href="../notes.md#qa">QA</a>\n'
            '<img src=missing.png />\n'
            '<video data-local-src="clips/missing.mp4"></video>\n'
            '<source data-src="clips/another.mp4">',
            encoding="utf-8",
        )

        errors = []
        check_preview(self.preview, errors)

        self.assertEqual(errors, [
            "Preview.html:3: missing link target missing.png",
            "Preview.html:4: missing link target clips/missing.mp4",
            "Preview.html:5: missing link target clips/another.mp4",
        ])

    def test_preview_skips_non_relative_targets_and_markup_in_comments(self):
        self.preview.write_text(
            '<a href="#qa">QA</a><a href="?rev=4">Refresh</a>\n'
            '<img src="https://example.invalid/remote.png">\n'
            '<img src="//example.invalid/remote.png">\n'
            '<img src="data:image/png;base64,AAAA">\n'
            '<!-- <img src="commented.png"> -->\n'
            '<script>const example = \'<img src="example.png">\';</script>',
            encoding="utf-8",
        )

        errors = []
        check_preview(self.preview, errors)

        self.assertEqual(errors, [])

    def test_missing_preview_is_reported(self):
        errors = []
        check_preview(self.preview, errors)

        self.assertEqual(len(errors), 1)
        self.assertIn(str(self.preview), errors[0])

    def test_markdown_keeps_reference_paths_and_ignores_code(self):
        document = self.release / "README.md"
        (self.release / "release notes.md").touch()
        document.write_text(
            '[notes]: <release notes.md>\n'
            '[missing](missing.md?rev=4#qa)\n'
            '`[example](inline-code.md)`\n'
            '```md\n[example](fenced-code.md)\n```\n',
            encoding="utf-8",
        )

        errors = []
        check_links(document, markdown_lines(document, errors), errors)

        self.assertEqual(errors, ["README.md:2: missing link target missing.md?rev=4#qa"])

    def test_main_checks_all_qa_markdown_once_from_its_own_directory(self):
        qa = self.release / "QA"
        nested = qa / "regression" / "recordings"
        nested.mkdir(parents=True)
        (self.release / "README.md").write_text("# Release", encoding="utf-8")
        self.preview.write_text("", encoding="utf-8")
        (qa / "README.md").write_text("[Missing](missing-qa.md)", encoding="utf-8")
        (qa / "Stages14.md").write_text("[Missing](missing-stages.png)", encoding="utf-8")
        (self.release / "Other.md").write_text("[Missing](outside-qa.png)", encoding="utf-8")
        (nested / "clip.png").touch()
        (self.release / "release-only.png").touch()
        (nested / "CatalogNetwork.md").write_text(
            "[Clip](clip.png)\n[Missing](missing-network.png)\n",
            encoding="utf-8",
        )
        (nested / "README.md").write_text(
            "[Clip](clip.png)\n"
            "[QA](../../README.md)\n"
            "[Missing](release-only.png)\n",
            encoding="utf-8",
        )
        handoff = self.root / "handoff.md"
        regression = self.root / "regression.md"
        handoff.touch()
        regression.touch()
        stderr = StringIO()

        with (
            patch.multiple(verify_handoff, RELEASE=self.release, HANDOFF=handoff, REGRESSION=regression),
            patch.object(verify_handoff, "check_handoff"),
            patch.object(verify_handoff, "check_regression"),
            redirect_stderr(stderr),
        ):
            self.assertEqual(verify_handoff.main(), 1)

        self.assertEqual(stderr.getvalue().splitlines(), [
            "README.md:1: missing link target missing-qa.md",
            "CatalogNetwork.md:2: missing link target missing-network.png",
            "README.md:3: missing link target release-only.png",
            "Stages14.md:1: missing link target missing-stages.png",
        ])
