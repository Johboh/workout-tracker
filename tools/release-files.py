#!/usr/bin/env python3
"""Puts the signed release APK and its description in a folder, ready to be published.

  tools/release-files.py <folder>                    for a server of your own: latest.json, notes.json
  tools/release-files.py <folder> --url-base <url>   for GitHub: latest.json with the notes inside, and
                                                     the APK's whole address, <url>/<file>
  tools/release-files.py --notes <version>           prints the changelog of a version

With --apk <file> the APK is that file: the one that was built, signed afterwards. Run it after `gradlew :app:assembleRelease`. What is new comes from CHANGELOG.md: one note per line item,
under the version it came with; "Unreleased" counts as the version that was built.
"""
import argparse
import datetime
import hashlib
import json
import pathlib
import re
import shutil
import sys

REPO = pathlib.Path(__file__).resolve().parent.parent
BUILT = REPO / "app/build/outputs/apk/release"
PACKAGE = "dev.johboh.workouttracker"


def version_code(name):
    """As app/build.gradle.kts numbers the releases."""
    major, minor, patch = map(int, name.split("."))
    return major * 10_000_000 + minor * 100_000 + patch * 1_000


def sections(text):
    """The changelog as [(heading, body)], in the file's order (newest first)."""
    parts = re.split(r"^## (.+)$", text, flags=re.M)
    return [(h.strip(), b.strip()) for h, b in zip(parts[1::2], parts[2::2])]


def notes(text, built_code):
    """[{version_code, note}], oldest first, as the server keeps them (the app gets them the other way)."""
    out = []
    for heading, body in sections(text):
        code = built_code if heading.lower() == "unreleased" else version_code(heading)
        for item in reversed(re.split(r"^- ", body, flags=re.M)[1:]):
            out.append({"version_code": code, "note": " ".join(item.split("\n\n")[0].split())})
    return sorted(out, key=lambda n: n["version_code"])


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("folder", nargs="?", type=pathlib.Path)
    p.add_argument("--url-base")
    p.add_argument("--apk", type=pathlib.Path)
    p.add_argument("--notes", metavar="VERSION")
    a = p.parse_args()
    changelog = (REPO / "CHANGELOG.md").read_text(encoding="utf-8")

    if a.notes:
        found = dict(sections(changelog))
        if not found.get(a.notes):
            sys.exit(f"CHANGELOG.md says nothing about {a.notes}")
        if found.get("Unreleased"):
            sys.exit(f"CHANGELOG.md still has changes under Unreleased: move them to {a.notes}")
        print(found[a.notes])
        return
    if not a.folder:
        p.error("which folder?")

    meta = json.loads((BUILT / "output-metadata.json").read_text())
    built = meta["elements"][0]
    if meta["applicationId"] != PACKAGE:
        sys.exit(f"Not the release app: {meta['applicationId']}")
    if not a.apk and "unsigned" in built["outputFile"]:
        sys.exit("The APK is not signed: there is no signing key (see README.md, Signing)")
    apk = a.apk or BUILT / built["outputFile"]
    data = apk.read_bytes()
    code, name = built["versionCode"], built["versionName"]
    file = f"workout-tracker-{name}.apk"
    what_is_new = notes(changelog, code)
    latest = {
        "package": PACKAGE,
        "version_code": code,
        "version_name": name,
        "size": len(data),
        "sha256": hashlib.sha256(data).hexdigest(),
        "published_at": datetime.datetime.now().astimezone().isoformat(timespec="seconds"),
    }
    if a.url_base:
        latest["url"] = f"{a.url_base.rstrip('/')}/{file}"
        latest["changes"] = what_is_new[::-1]
    else:
        latest["file"] = file

    a.folder.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(apk, a.folder / file)
    (a.folder / "latest.json").write_text(json.dumps(latest, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    if not a.url_base:
        (a.folder / "notes.json").write_text(json.dumps(what_is_new, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{name} (version code {code})")


if __name__ == "__main__":
    main()
