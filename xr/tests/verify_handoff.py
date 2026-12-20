"""Verify the v0.4 handoff, regression matrix, relative links and checksums."""

import hashlib
from html.parser import HTMLParser
from pathlib import Path
import re
import sys
from urllib.parse import unquote, urlsplit


WORKSPACE = Path(__file__).resolve().parents[3]
RELEASE = WORKSPACE / "Builds" / "LX-Music-XR" / "v0.4"
HANDOFF = WORKSPACE / "LX-Music-XR-Handoff-v0.4.md"
REGRESSION = WORKSPACE / "LX-Music-XR" / "xr" / "REGRESSION.md"
TASK_IDS = {"00." + str(number) for number in range(1, 5)} | {
    f"{group}{number}"
    for group, count in {"T": 6, "U": 7, "F": 6, "X": 9, "M": 6, "R": 5}.items()
    for number in range(1, count + 1)
}
REGRESSION_IDS = {
    f"{group}{number:02d}"
    for group, count in {"A": 7, "L": 5, "P": 7, "S": 9, "Y": 4, "E": 2, "X": 6}.items()
    for number in range(1, count + 1)
}
CHECKBOX = re.compile(r"^\s*[-+*]\s+\[([ xX])\]\s+(\S+)")
LINK = re.compile(
    r'''(?<!\\)\[[^\]\n]*\]\(\s*(?:<([^>\n]+)>|((?:[^\s()]|\([^()\n]*\))+))'''
    r'''(?:[ \t]+(?:"[^"\n]*"|'[^'\n]*'|\([^()\n]*\)))?\s*\)'''
)
REFERENCE = re.compile(r"^ {0,3}\[[^\]\n]+\]:[ \t]*(?:<([^>\n]+)>|(\S+))")
CHECKSUM = re.compile(r"([a-fA-F0-9]{64}) [ *](.+)")


def markdown_lines(path, errors):
    try:
        lines = path.read_text(encoding="utf-8-sig").splitlines()
    except (OSError, UnicodeError) as exc:
        errors.append(f"{path}: {exc}")
        return []

    fence = None
    visible_lines = []
    for number, line in enumerate(lines, 1):
        marker = re.match(r"^ {0,3}(`{3,}|~{3,})(.*)$", line)
        if fence:
            if marker and marker[1].startswith(fence) and not marker[2].strip():
                fence = None
        elif marker:
            fence = marker[1]
        else:
            visible_lines.append((number, line))
    return visible_lines


def record(rows, item, value, location, errors):
    if item in rows:
        errors.append(f"{location}: duplicate ID {item}")
    rows[item] = value


def check_ids(rows, expected, label, errors):
    for description, difference in (
        ("missing", expected - rows.keys()),
        ("unexpected", rows.keys() - expected),
    ):
        if difference:
            errors.append(f"{label}: {description} IDs {', '.join(sorted(difference))}")


def check_handoff(lines, errors):
    tasks, summary = {}, {}
    in_summary = False
    header_found = False
    for number, line in lines:
        location = f"{HANDOFF.name}:{number}"
        if line.startswith("## "):
            in_summary = line[3:].strip() == "逐项验收记录"

        match = CHECKBOX.match(line)
        if match and not in_summary:
            state, item = match.groups()
            record(tasks, item.strip("`*"), state.lower() == "x", location, errors)

        if not in_summary or not line.lstrip().startswith("|"):
            continue
        cells = [cell.strip() for cell in line.strip().strip("|").split("|")]
        if cells == ["编号", "本机验收", "结果与限制", "证据"]:
            header_found = True
        elif header_found and not re.fullmatch(r":?-+:?", cells[0]):
            item = cells[0].strip("`*")
            state = cells[1] if len(cells) >= 2 else ""
            if state not in {"通过", "待补测"}:
                errors.append(f"{location}: {item} has invalid 本机验收 value {state!r}")
            record(summary, item, state, location, errors)

    if not header_found:
        errors.append(f"{HANDOFF.name}: missing 逐项验收记录 table")
    check_ids(tasks, TASK_IDS, f"{HANDOFF.name} checklist", errors)
    check_ids(summary, TASK_IDS, f"{HANDOFF.name} summary", errors)
    for item in sorted(tasks.keys() & summary.keys()):
        expected = "通过" if tasks[item] else "待补测"
        if summary[item] != expected:
            errors.append(f"{HANDOFF.name}: {item} checkbox requires summary state {expected}")


def check_regression(lines, errors):
    rows = {}
    for number, line in lines:
        match = re.match(r"^\s*\|\s*([A-Z]\d{2})\s*\|", line)
        if match:
            record(rows, match[1], number, f"{REGRESSION.name}:{number}", errors)
    check_ids(rows, REGRESSION_IDS, REGRESSION.name, errors)


def check_links(path, lines, errors):
    for number, line in lines:
        line = re.sub(r"(`+).*?\1", "", line)
        links = list(LINK.finditer(line))
        reference = REFERENCE.match(line)
        if reference:
            links.append(reference)
        for match in links:
            check_link_target(path, number, match[1] or match[2], errors)


def check_link_target(path, number, target, errors):
    try:
        url = urlsplit(target)
        relative_path = Path(unquote(url.path))
        if url.scheme or url.netloc or relative_path.anchor or not url.path:
            return
        if not (path.parent / relative_path).exists():
            errors.append(f"{path.name}:{number}: missing link target {target}")
    except (OSError, ValueError) as exc:
        errors.append(f"{path.name}:{number}: invalid link {target!r}: {exc}")


class PreviewLinkParser(HTMLParser):
    def __init__(self, path, errors):
        super().__init__()
        self.path = path
        self.errors = errors

    def handle_starttag(self, tag, attrs):
        number, _ = self.getpos()
        for name, value in attrs:
            if not value:
                continue
            if name in {"src", "poster", "href", "data-src"} or (
                name.startswith("data-") and name.endswith("-src")
            ):
                check_link_target(self.path, number, value.strip(), self.errors)


def check_preview(path, errors):
    try:
        html = path.read_text(encoding="utf-8-sig")
    except (OSError, UnicodeError) as exc:
        errors.append(f"{path}: {exc}")
        return
    parser = PreviewLinkParser(path, errors)
    parser.feed(html)
    parser.close()


def check_checksums(errors):
    verified = 0
    for manifest in sorted(RELEASE.rglob("*.sha256")):
        try:
            lines = manifest.read_text(encoding="utf-8-sig").splitlines()
            if not lines:
                errors.append(f"{manifest}: empty checksum manifest")
            for number, line in enumerate(lines, 1):
                match = CHECKSUM.fullmatch(line)
                if not match:
                    errors.append(f"{manifest}:{number}: invalid SHA-256 record")
                    continue
                expected, filename = match.groups()
                digest = hashlib.sha256()
                try:
                    target = (manifest.parent / filename).resolve()
                    if RELEASE not in target.parents:
                        errors.append(f"{manifest}:{number}: target outside release: {filename}")
                        continue
                    with target.open("rb") as data:
                        for chunk in iter(lambda: data.read(1024 * 1024), b""):
                            digest.update(chunk)
                except (OSError, ValueError) as exc:
                    errors.append(f"{manifest}:{number}: {exc}")
                    continue
                if digest.hexdigest() != expected.lower():
                    errors.append(f"{manifest}:{number}: SHA-256 mismatch for {filename}")
                else:
                    verified += 1
        except (OSError, UnicodeError) as exc:
            errors.append(f"{manifest}: {exc}")
    return verified


def main():
    errors = []
    if not RELEASE.is_dir():
        errors.append(f"Missing release directory: {RELEASE}")
    qa_readme = RELEASE / "QA" / "README.md"
    qa_documents = sorted(
        path for path in qa_readme.parent.rglob("*.md")
        if path != qa_readme and path.is_file()
    )
    for path in (RELEASE / "README.md", qa_readme, *qa_documents):
        if not path.is_file():
            errors.append(f"Missing release document: {path}")
        else:
            check_links(path, markdown_lines(path, errors), errors)
    check_preview(RELEASE / "Preview.html", errors)

    handoff_lines = markdown_lines(HANDOFF, errors)
    regression_lines = markdown_lines(REGRESSION, errors)
    check_handoff(handoff_lines, errors)
    check_regression(regression_lines, errors)
    check_links(HANDOFF, handoff_lines, errors)
    check_links(REGRESSION, regression_lines, errors)
    verified = check_checksums(errors)

    if errors:
        for error in errors:
            print(error, file=sys.stderr)
        return 1

    print(f"Verified {len(TASK_IDS)} handoff items, {len(REGRESSION_IDS)} regression items, "
          f"relative links and {verified} SHA-256 records.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
