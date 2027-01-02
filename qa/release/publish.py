#!/usr/bin/env python3
"""Publish verified assets; resume a matching draft without replacing published files."""

import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time

# Import this repository-owned helper explicitly, also when Python runs in isolated mode.
_spec = importlib.util.spec_from_file_location("kongye_release", Path(__file__).with_name("release.py"))
_release = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_release)
sha256 = _release.sha256
validate_bundle = _release.validate_bundle

CREATED_RELEASE_RETRY_DELAYS = (2, 4, 8, 16, 30)


def gh(*arguments, missing_ok=False):
    result = subprocess.run(["gh", *arguments], capture_output=True, text=True, timeout=180)
    if result.returncode:
        if missing_ok and ("HTTP 404" in result.stderr or "release not found" in result.stderr.lower()):
            return None
        raise ValueError("GitHub operation failed: " + " ".join(arguments[:2]))
    return result.stdout


def tag_commit(repository, tag):
    record = json.loads(gh("api", f"repos/{repository}/git/ref/tags/{tag}"))["object"]
    for _ in range(8):
        if record["type"] == "commit":
            return record["sha"]
        if record["type"] != "tag" or not re.fullmatch(r"[0-9a-f]{40}", record["sha"]):
            break
        record = json.loads(gh("api", f"repos/{repository}/git/tags/{record['sha']}"))["object"]
    raise ValueError("Release tag does not resolve to a commit")


def verify_uploaded(repository, tag, assets, directory):
    records = {asset["name"]: asset for asset in assets}
    expected = {path.name for path in directory}
    if len(records) != len(assets) or set(records) != expected:
        raise ValueError("The release has unexpected, duplicate or missing assets")
    for path in directory:
        asset = records[path.name]
        if asset["size"] != path.stat().st_size or asset.get("state") != "uploaded":
            raise ValueError("An uploaded release asset is incomplete")
        digest = asset.get("digest")
        if digest:
            if digest != "sha256:" + sha256(path):
                raise ValueError("An uploaded release asset checksum is incorrect")
        else:
            # Older API responses have no digest. Download into a fresh directory; never execute it.
            with tempfile.TemporaryDirectory(prefix="kongye-release-asset-") as temporary:
                gh("release", "download", tag, "--repo", repository,
                   "--pattern", path.name, "--dir", temporary)
                if sha256(Path(temporary) / path.name) != sha256(path):
                    raise ValueError("An uploaded release asset checksum is incorrect")


def find_release(repository, tag):
    # The tag endpoint returns published releases only. Drafts are visible in the authenticated list.
    for page in range(1, 101):
        records = json.loads(gh("api", f"repos/{repository}/releases?per_page=100&page={page}"))
        matches = [record for record in records if record["tag_name"] == tag]
        if len(matches) > 1:
            raise ValueError("Several release drafts use this tag; refusing to choose one")
        if matches:
            return matches[0]
        if len(records) < 100:
            return None
    raise ValueError("Release lookup exceeded its page limit")


def wait_for_created_release(repository, tag):
    """Retry only an absent new draft; API errors and invalid records still fail closed."""
    attempts = len(CREATED_RELEASE_RETRY_DELAYS) + 1
    for attempt in range(attempts):
        release = find_release(repository, tag)
        if release is not None:
            return release
        if attempt < len(CREATED_RELEASE_RETRY_DELAYS):
            delay = CREATED_RELEASE_RETRY_DELAYS[attempt]
            print(f"Created release draft is not visible yet; waiting {delay}s "
                  f"before check {attempt + 2}/{attempts}", file=sys.stderr, flush=True)
            time.sleep(delay)
    raise ValueError(f"Created release draft did not become visible after {attempts} checks; "
                     "resume this release using its verified build")


def publish(directory, tag, repository):
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
        raise ValueError("Invalid GitHub repository")
    metadata = validate_bundle(directory, tag)
    if tag_commit(repository, tag) != metadata["commit"]:
        raise ValueError("Release tag and verified APK source commit differ")
    version = tag[1:]
    assets = [directory / metadata["apk"], directory / f"SHA256SUMS-{version}.txt"]
    release = find_release(repository, tag)
    if release is None:
        gh("release", "create", tag, "--repo", repository, "--verify-tag", "--draft",
           "--title", f"空叶定位 {tag}", "--notes-file", str(directory / "release-notes.md"))
        release = wait_for_created_release(repository, tag)
    if not release["draft"]:
        raise ValueError("Release is already public; refusing to modify it")
    existing = {asset["name"] for asset in release["assets"]}
    if existing - {asset.name for asset in assets}:
        raise ValueError("Existing release draft contains unrelated assets")
    for asset in assets:
        if asset.name not in existing:
            gh("release", "upload", tag, str(asset), "--repo", repository)
    release = find_release(repository, tag)
    if release is None:
        raise ValueError("Release disappeared during publication")
    verify_uploaded(repository, tag, release["assets"], assets)
    gh("release", "edit", tag, "--repo", repository, "--verify-tag", "--draft=false",
       "--latest", "--prerelease=false", "--title", f"空叶定位 {tag}", "--notes-file", str(directory / "release-notes.md"))
    release = find_release(repository, tag)
    if release is None:
        raise ValueError("Release disappeared during publication")
    if release["draft"] or release["prerelease"]:
        raise ValueError("Release was not published as a stable version")
    print("Published signed release: " + release["html_url"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("--directory", type=Path, default=Path("build/release"))
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    arguments = parser.parse_args()
    try:
        publish(arguments.directory, arguments.tag, arguments.repo)
    except (ValueError, OSError, subprocess.SubprocessError, KeyError) as error:
        parser.exit(1, f"Release publication stopped: {error}\n")


if __name__ == "__main__":
    main()
