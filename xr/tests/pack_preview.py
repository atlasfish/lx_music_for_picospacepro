"""Package the release preview and its viewing assets for offline use."""

import argparse
import hashlib
from html.parser import HTMLParser
from pathlib import Path, PurePosixPath, PureWindowsPath
import re
import sys
from tempfile import TemporaryDirectory
from urllib.parse import unquote, urlsplit
from zipfile import ZIP_STORED, ZipFile


LIVE_IMAGES = ("liveSettingsN", "liveSettings", "liveSyncN", "liveSync")
# The page joins the Soak directory, the selected image stem, and the batch suffix.
SOAK_IMAGE = re.compile(
    r'''["'](QA/Soak\d+/)["']\s*\+\s*file\s*\+\s*["'](\d+\.png)["']'''
)


class PreviewParser(HTMLParser):
    def __init__(self, html):
        super().__init__(convert_charrefs=False)
        self.html = html
        self.line_starts = [0, *(match.end() for match in re.finditer("\n", html))]
        self.assets = set()
        self.removals = []
        self.removal_start = None
        self.in_script = False

    def source_offset(self):
        line, column = self.getpos()
        return self.line_starts[line - 1] + column

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            href = dict(attrs).get("href") or ""
            suffix = PurePosixPath(unquote(urlsplit(href).path)).suffix.lower()
            if suffix in {".apk", ".md"}:
                self.removal_start = self.source_offset()
        if self.removal_start is not None:
            return
        if tag == "base":
            raise ValueError("A base URL is incompatible with the offline preview")
        if tag == "script":
            self.in_script = True
        for name, value in attrs:
            if value and (name in {"src", "poster", "href", "data-src"}
                          or (name.startswith("data-") and name.endswith("-src"))):
                self.add_asset(value.strip())

    def handle_endtag(self, tag):
        if tag == "script":
            self.in_script = False
        if tag == "a" and self.removal_start is not None:
            end = self.html.index(">", self.source_offset()) + 1
            self.removals.append((self.removal_start, end))
            self.removal_start = None

    def handle_data(self, data):
        if not self.in_script:
            return
        templates = SOAK_IMAGE.findall(data)
        if any(name in data for name in LIVE_IMAGES) and not templates:
            raise ValueError("Could not locate the script's dynamic settings and sync image paths")
        for directory, suffix in templates:
            for name in LIVE_IMAGES:
                self.add_asset(f"{directory}{name}{suffix}")

    def add_asset(self, reference):
        url = urlsplit(reference)
        path = unquote(url.path)
        if url.scheme or url.netloc:
            raise ValueError(f"External reference in offline preview: {reference}")
        if not path:
            return  # Same-page section links need no archive entry.
        relative = PurePosixPath(path)
        if (relative.is_absolute() or ".." in relative.parts or "\\" in path
                or any(PureWindowsPath(part).drive or ":" in part for part in relative.parts)):
            raise ValueError(f"Reference escapes the preview directory: {reference}")
        if relative.suffix.lower() not in {".png", ".mp4"} and relative.name != "Rhythm-timeline.json":
            raise ValueError(f"Unsupported offline preview reference: {reference}")
        self.assets.add(relative.as_posix())

    def cleaned_html(self):
        if self.removal_start is not None:
            raise ValueError("Unclosed APK or Markdown link in preview")
        html = self.html
        for start, end in reversed(self.removals):
            html = html[:start] + html[end:]
        return html


def collect_preview(preview):
    root = preview.parent.resolve()
    if not preview.resolve().is_relative_to(root):
        raise ValueError(f"Preview escapes its directory: {preview}")
    html = preview.read_bytes().decode("utf-8")
    parser = PreviewParser(html)
    parser.feed(html)
    parser.close()
    assets = {}
    for name in sorted(parser.assets):
        path = (root / name).resolve()
        if not path.is_relative_to(root):
            raise ValueError(f"Asset escapes the preview directory: {name}")
        if not path.is_file():
            raise FileNotFoundError(f"Missing preview asset: {name}")
        assets[name] = path
    return parser.cleaned_html(), assets


def pack_preview(preview, output):
    if output.suffix.lower() != ".zip":
        raise ValueError("Output filename must end in .zip")
    html, assets = collect_preview(preview)
    checksum = output.with_name(output.name + ".sha256")
    sources = {preview.resolve(), *assets.values()}
    if output.resolve() in sources or checksum.resolve() in sources:
        raise ValueError("Output cannot replace a preview input")
    with TemporaryDirectory(prefix="pack-preview-", dir=output.parent) as work_dir:
        zip_path = Path(work_dir) / output.name
        checksum_path = Path(work_dir) / checksum.name
        with ZipFile(zip_path, "w", compression=ZIP_STORED) as archive:
            archive.writestr("Preview.html", html)
            for name, path in assets.items():
                archive.write(path, name)
        digest = hashlib.sha256()
        with zip_path.open("rb") as data:
            for chunk in iter(lambda: data.read(1024 * 1024), b""):
                digest.update(chunk)
        checksum_path.write_text(f"{digest.hexdigest()}  {output.name}\n", encoding="utf-8")
        zip_path.replace(output)
        checksum_path.replace(checksum)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("preview", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    try:
        pack_preview(args.preview, args.output)
    except (OSError, ValueError) as exc:
        print(exc, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
