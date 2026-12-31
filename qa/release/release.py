#!/usr/bin/env python3
"""Validate signing material and assemble only public, verified release assets."""

import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile

# Public signing-certificate fingerprint. Never replace it with a debug/upload-key fingerprint.
CERTIFICATE_SHA256 = "73ec9aec5151568e543126f64601bdb2d530c1e60b107ce33ba216f377f06c51"
APPLICATION_ID = "com.kongye.sandbox"
TAG_PATTERN = re.compile(r"v(\d+\.\d+\.\d+)")


def checked(command, env=None):
    result = subprocess.run(command, env=env, capture_output=True, text=True, timeout=120)
    if result.returncode:
        raise ValueError(f"{Path(command[0]).name} failed; release validation did not complete")
    return result.stdout


def release_version(root, tag):
    match = TAG_PATTERN.fullmatch(tag)
    if not match:
        raise ValueError("Release tag must have the form vMAJOR.MINOR.PATCH")
    text = (root / "app/build.gradle").read_text(encoding="utf-8")
    version = re.search(r"\bversionName\s+'([^']+)'", text)
    code = re.search(r"\bversionCode\s+(\d+)\b", text)
    if version is None or code is None or version.group(1) != match.group(1):
        raise ValueError("Release tag and app version do not match")
    return version.group(1), int(code.group(1))


def release_notes(root, tag):
    release_version(root, tag)
    text = (root / "docs/CHANGELOG.md").read_text(encoding="utf-8")
    header = re.compile(r"^## 空叶定位 " + re.escape(tag) + r"(?:\s|$).*\n", re.MULTILINE)
    match = header.search(text)
    if not match:
        raise ValueError("The release has no matching CHANGELOG section")
    end = re.search(r"^## ", text[match.end():], re.MULTILINE)
    body = text[match.end():match.end() + end.start() if end else len(text)].strip()
    if body.endswith("---"):
        body = body[:-3].rstrip()
    if not body:
        raise ValueError("Release notes are empty")
    return body + "\n"


def certificate_digest(output):
    fingerprints = re.findall(r"(?:SHA256:|certificate SHA-256 digest:)\s*([0-9a-fA-F:]{64,95})", output)
    if len(fingerprints) != 1:
        raise ValueError("Expected exactly one signing certificate")
    digest = fingerprints[0].replace(":", "").lower()
    if digest != CERTIFICATE_SHA256:
        raise ValueError("Signing certificate does not match the published application")
    return digest


def prepare_signing(destination):
    names = ("KONGYE_RELEASE_KEYSTORE_BASE64", "KONGYE_RELEASE_STORE_PASSWORD",
             "KONGYE_RELEASE_KEY_ALIAS", "KONGYE_RELEASE_KEY_PASSWORD")
    if any(not os.environ.get(name) for name in names):
        raise ValueError("Required release signing secrets are missing")
    encoded = os.environ[names[0]]
    if len(encoded) > 48 * 1024:
        raise ValueError("Signing secret exceeds the repository secret size limit")
    try:
        key = base64.b64decode(encoded, validate=True)
    except ValueError as error:
        raise ValueError("Invalid encoded release keystore") from error
    if not key:
        raise ValueError("Release keystore is empty")
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists():
        raise ValueError("Refusing to overwrite an existing signing file")
    descriptor = os.open(destination, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        with os.fdopen(descriptor, "wb") as output:
            output.write(key)
        certificate = checked([
            "keytool", "-J-Duser.language=en", "-J-Duser.country=US", "-list", "-v",
            "-storetype", "PKCS12", "-keystore", str(destination),
            "-alias", os.environ["KONGYE_RELEASE_KEY_ALIAS"],
            "-storepass:env", "KONGYE_RELEASE_STORE_PASSWORD",
        ])
        if "PrivateKeyEntry" not in certificate:
            raise ValueError("The signing alias does not contain a private key")
        certificate_digest(certificate)
    except BaseException:
        destination.unlink(missing_ok=True)
        raise
    print("Release keystore certificate verified; secret values were not printed")


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def package_release(root, tag, sdk, output):
    version, version_code = release_version(root, tag)
    notes = release_notes(root, tag)
    apk = root / "app/build/outputs/apk/release/app-release.apk"
    if not apk.is_file():
        raise ValueError("Signed Release APK was not produced")
    tools = sdk / "build-tools/36.0.0"
    certificate = checked([str(tools / "apksigner"), "verify", "--print-certs", str(apk)])
    certificate_digest(certificate)
    badging = checked([str(tools / "aapt"), "dump", "badging", str(apk)])
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.MULTILINE)
    if package is None or package.groups() != (APPLICATION_ID, str(version_code), version):
        raise ValueError("Release APK package or version is incorrect")
    if "application-debuggable" in badging:
        raise ValueError("Refusing to publish a debuggable APK")
    with zipfile.ZipFile(apk) as archive:
        for abi in ("arm64-v8a", "x86_64"):
            if f"lib/{abi}/libva++.so" not in archive.namelist():
                raise ValueError(f"Release APK is missing the {abi} engine")
    output.mkdir(parents=True, exist_ok=True)
    if any(output.iterdir()):
        raise ValueError("Release output directory must be empty")
    filename = f"KongyeLocation-{version}.apk"
    destination = output / filename
    shutil.copyfile(apk, destination)
    digest = sha256(destination)
    (output / f"SHA256SUMS-{version}.txt").write_text(f"{digest}  {filename}\n", encoding="utf-8")
    (output / "release-notes.md").write_text(notes, encoding="utf-8")
    (output / "release.json").write_text(json.dumps({
        "tag": tag, "version": version, "versionCode": version_code,
        "applicationId": APPLICATION_ID, "certificateSha256": CERTIFICATE_SHA256,
        "apk": filename, "sha256": digest,
        "commit": checked(["git", "-C", str(root), "rev-parse", "HEAD"]).strip(),
    }, indent=2) + "\n", encoding="utf-8")
    print(f"Verified signed Release: {filename}, versionCode={version_code}, SHA-256={digest}")


def validate_bundle(directory, tag):
    if not TAG_PATTERN.fullmatch(tag):
        raise ValueError("Invalid release tag")
    metadata = json.loads((directory / "release.json").read_text(encoding="utf-8"))
    version = tag[1:]
    expected_apk = f"KongyeLocation-{version}.apk"
    if (metadata.get("tag") != tag or metadata.get("applicationId") != APPLICATION_ID
            or metadata.get("certificateSha256") != CERTIFICATE_SHA256 or metadata.get("apk") != expected_apk):
        raise ValueError("Release artifact metadata is incorrect")
    digest = sha256(directory / expected_apk)
    if metadata.get("sha256") != digest:
        raise ValueError("Release APK checksum does not match its metadata")
    expected_checksum = f"{digest}  {expected_apk}\n"
    if (directory / f"SHA256SUMS-{version}.txt").read_text(encoding="utf-8") != expected_checksum:
        raise ValueError("Release checksum file is incorrect")
    if not (directory / "release-notes.md").read_text(encoding="utf-8").strip():
        raise ValueError("Release notes are empty")
    if not re.fullmatch(r"[0-9a-f]{40}", metadata.get("commit", "")):
        raise ValueError("Release commit is invalid")
    return metadata


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("notes", "prepare-signing", "package", "verify-bundle"))
    parser.add_argument("tag_or_path")
    parser.add_argument("--root", type=Path, default=Path.cwd())
    parser.add_argument("--sdk", type=Path, default=Path(os.environ.get("ANDROID_HOME", "/nonexistent")))
    parser.add_argument("--output", type=Path, default=Path("build/release"))
    args = parser.parse_args()
    try:
        if args.mode == "notes":
            sys.stdout.write(release_notes(args.root, args.tag_or_path))
        elif args.mode == "prepare-signing":
            prepare_signing(Path(args.tag_or_path))
        elif args.mode == "package":
            package_release(args.root, args.tag_or_path, args.sdk, args.output)
        else:
            validate_bundle(args.output, args.tag_or_path)
            print("Release bundle checksums and metadata verified")
    except (ValueError, OSError, subprocess.SubprocessError, zipfile.BadZipFile) as error:
        parser.exit(1, f"Release validation failed: {error}\n")


if __name__ == "__main__":
    main()
