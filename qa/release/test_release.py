#!/usr/bin/env python3
"""Deterministic release metadata/signing checks; no real secrets or network access."""

import base64
import importlib.util
import json
import os
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("kongye_release_checks", Path(__file__).with_name("release.py"))
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)
publish_spec = importlib.util.spec_from_file_location("kongye_publish_checks", Path(__file__).with_name("publish.py"))
publisher = importlib.util.module_from_spec(publish_spec)
publish_spec.loader.exec_module(publisher)
resume_spec = importlib.util.spec_from_file_location("kongye_resume_checks", Path(__file__).with_name("resume.py"))
resumer = importlib.util.module_from_spec(resume_spec)
resume_spec.loader.exec_module(resumer)


class ReleaseChecks(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="kongye-release-check-")
        self.root = Path(self.temporary.name)
        (self.root / "app").mkdir()
        (self.root / "docs").mkdir()
        (self.root / "app/build.gradle").write_text("versionCode 74\nversionName '1.0.29'\n")
        (self.root / "docs/CHANGELOG.md").write_text(
            "# Changelog\n\n## 空叶定位 v1.0.29 — 2026-12-31\n\n"
            "### 新功能\n\n- 分身命名。\n\n---\n\n## 空叶定位 v1.0.28\n\n旧版本。\n")

    def tearDown(self):
        self.temporary.cleanup()

    def test_tag_and_version_must_match(self):
        self.assertEqual(("1.0.29", 74), release.release_version(self.root, "v1.0.29"))
        for tag in ("v1.0.28", "main", "v1.0.29;command", "../v1.0.29", "v1.0"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                release.release_version(self.root, tag)

    def test_notes_include_only_this_version(self):
        notes = release.release_notes(self.root, "v1.0.29")
        self.assertIn("分身命名", notes)
        self.assertNotIn("旧版本", notes)
        self.assertNotIn("---", notes)
        self.assertTrue(notes.endswith("\n"))

    def test_empty_or_missing_release_notes_are_rejected(self):
        for text in ("# Changelog\n", "## 空叶定位 v1.0.29\n\n---\n"):
            (self.root / "docs/CHANGELOG.md").write_text(text)
            with self.assertRaises(ValueError):
                release.release_notes(self.root, "v1.0.29")

    def test_only_the_original_certificate_is_accepted(self):
        colon_digest = ":".join(release.CERTIFICATE_SHA256[i:i + 2] for i in range(0, 64, 2))
        self.assertEqual(release.CERTIFICATE_SHA256, release.certificate_digest("SHA256: " + colon_digest))
        self.assertEqual(release.CERTIFICATE_SHA256, release.certificate_digest(
            "Signer #1 certificate SHA-256 digest: " + release.CERTIFICATE_SHA256))
        for text in ("", "SHA256: " + "0" * 64, "SHA256: " + colon_digest + "\nSHA256: " + colon_digest):
            with self.assertRaises(ValueError):
                release.certificate_digest(text)

    def signing_environment(self):
        return {
            "KONGYE_RELEASE_KEYSTORE_BASE64": base64.b64encode(b"synthetic test key").decode(),
            "KONGYE_RELEASE_STORE_PASSWORD": "fixture-value",
            "KONGYE_RELEASE_KEY_ALIAS": "test-alias",
            "KONGYE_RELEASE_KEY_PASSWORD": "fixture-value",
        }

    def test_signing_file_is_private_and_never_overwritten(self):
        path = self.root / "signing/key.p12"
        certificate = "PrivateKeyEntry\nSHA256: " + release.CERTIFICATE_SHA256
        with patch.dict(os.environ, self.signing_environment(), clear=True), patch.object(release, "checked", return_value=certificate):
            release.prepare_signing(path)
            self.assertEqual(b"synthetic test key", path.read_bytes())
            self.assertEqual(0o600, path.stat().st_mode & 0o777)
            with self.assertRaises(ValueError):
                release.prepare_signing(path)
            self.assertEqual(b"synthetic test key", path.read_bytes())

    def test_wrong_signing_file_is_removed_and_missing_secrets_fail(self):
        path = self.root / "key.p12"
        with patch.dict(os.environ, self.signing_environment(), clear=True), patch.object(release, "checked", return_value="PrivateKeyEntry\nSHA256: " + "0" * 64):
            with self.assertRaises(ValueError):
                release.prepare_signing(path)
        self.assertFalse(path.exists())
        with patch.dict(os.environ, {}, clear=True), self.assertRaises(ValueError):
            release.prepare_signing(path)
        self.assertFalse(path.exists())

    def bundle(self):
        path = self.root / "bundle"
        path.mkdir()
        apk = path / "KongyeLocation-1.0.29.apk"
        apk.write_bytes(b"synthetic public artifact")
        digest = release.sha256(apk)
        metadata = {
            "tag": "v1.0.29", "applicationId": release.APPLICATION_ID,
            "certificateSha256": release.CERTIFICATE_SHA256,
            "apk": apk.name, "sha256": digest, "commit": "a" * 40,
        }
        (path / "release.json").write_text(json.dumps(metadata))
        (path / "SHA256SUMS-1.0.29.txt").write_text(f"{digest}  {apk.name}\n")
        (path / "release-notes.md").write_text("分身命名。\n")
        return path, metadata

    def test_valid_bundle_checksums_match(self):
        path, metadata = self.bundle()
        self.assertEqual(metadata, release.validate_bundle(path, "v1.0.29"))

    def test_bundle_cannot_swap_apk_or_production_identity(self):
        path, metadata = self.bundle()
        apk = path / metadata["apk"]
        apk.write_bytes(b"changed artifact")
        with self.assertRaises(ValueError):
            release.validate_bundle(path, "v1.0.29")
        apk.write_bytes(b"synthetic public artifact")
        for field, value in (("applicationId", "com.kongye.sandbox.debug"), ("apk", "../key.p12"),
                             ("certificateSha256", "0" * 64), ("commit", "main")):
            changed = dict(metadata)
            changed[field] = value
            (path / "release.json").write_text(json.dumps(changed))
            with self.subTest(field=field), self.assertRaises(ValueError):
                release.validate_bundle(path, "v1.0.29")


class PublishChecks(unittest.TestCase):
    def test_created_draft_waits_for_visibility_without_duplicate_creation(self):
        with tempfile.TemporaryDirectory(prefix="kongye-draft-delay-") as temporary:
            directory = Path(temporary)
            apk = directory / "KongyeLocation-1.0.29.apk"
            apk.write_bytes(b"verified release fixture")
            checksum = directory / "SHA256SUMS-1.0.29.txt"
            checksum.write_text(f"{release.sha256(apk)}  {apk.name}\n")
            (directory / "release-notes.md").write_text("Release fixture notes\n")
            metadata = {"commit": "a" * 40, "apk": apk.name}
            draft = {"draft": True, "assets": []}
            uploaded = {"draft": True, "assets": [
                {"name": path.name, "size": path.stat().st_size, "state": "uploaded",
                 "digest": "sha256:" + release.sha256(path)} for path in (apk, checksum)]}
            published = {"draft": False, "prerelease": False, "html_url": "https://example.invalid/release"}
            with patch.object(publisher, "validate_bundle", return_value=metadata), \
                    patch.object(publisher, "tag_commit", return_value="a" * 40), \
                    patch.object(publisher, "find_release", side_effect=[None, None, None, draft, uploaded, published]), \
                    patch.object(publisher, "gh", return_value="") as github, patch("time.sleep") as sleep:
                publisher.publish(directory, "v1.0.29", "owner/repository")
            commands = [call.args[:2] for call in github.call_args_list]
            self.assertEqual(1, commands.count(("release", "create")))
            self.assertEqual(2, commands.count(("release", "upload")))
            self.assertEqual(1, commands.count(("release", "edit")))
            self.assertEqual([2, 4], [call.args[0] for call in sleep.call_args_list])

    def test_created_draft_visibility_wait_is_bounded(self):
        with patch.object(publisher, "find_release", return_value=None) as lookup, patch("time.sleep") as sleep:
            with self.assertRaisesRegex(ValueError, "after 6 checks"):
                publisher.wait_for_created_release("owner/repository", "v1.0.29")
        self.assertEqual(6, lookup.call_count)
        self.assertEqual([2, 4, 8, 16, 30], [call.args[0] for call in sleep.call_args_list])
        self.assertEqual(60, sum(call.args[0] for call in sleep.call_args_list))

    def test_created_draft_lookup_errors_are_not_retried(self):
        for error in ("HTTP 403", "Malformed release response", "Ambiguous release drafts"):
            with self.subTest(error=error), \
                    patch.object(publisher, "find_release", side_effect=ValueError(error)) as lookup, \
                    patch("time.sleep") as sleep:
                with self.assertRaisesRegex(ValueError, error):
                    publisher.wait_for_created_release("owner/repository", "v1.0.29")
                self.assertEqual(1, lookup.call_count)
                sleep.assert_not_called()

    def test_public_release_found_after_creation_is_not_modified(self):
        metadata = {"commit": "a" * 40, "apk": "KongyeLocation-1.0.29.apk"}
        with patch.object(publisher, "validate_bundle", return_value=metadata), \
                patch.object(publisher, "tag_commit", return_value="a" * 40), \
                patch.object(publisher, "find_release", side_effect=[None, None, {"draft": False}]), \
                patch.object(publisher, "gh", return_value="") as github, patch("time.sleep") as sleep:
            with self.assertRaisesRegex(ValueError, "already public"):
                publisher.publish(Path("unused"), "v1.0.29", "owner/repository")
        self.assertEqual([("release", "create")], [call.args[:2] for call in github.call_args_list])
        sleep.assert_called_once_with(2)

    def test_unrelated_draft_assets_do_not_trigger_retries_or_uploads(self):
        metadata = {"commit": "a" * 40, "apk": "KongyeLocation-1.0.29.apk"}
        draft = {"draft": True, "assets": [{"name": "unrelated.txt"}]}
        with patch.object(publisher, "validate_bundle", return_value=metadata), \
                patch.object(publisher, "tag_commit", return_value="a" * 40), \
                patch.object(publisher, "find_release", side_effect=[None, draft]) as lookup, \
                patch.object(publisher, "gh", return_value="") as github, patch("time.sleep") as sleep:
            with self.assertRaisesRegex(ValueError, "unrelated assets"):
                publisher.publish(Path("unused"), "v1.0.29", "owner/repository")
        self.assertEqual(2, lookup.call_count)
        self.assertEqual([("release", "create")], [call.args[:2] for call in github.call_args_list])
        sleep.assert_not_called()

    def test_missing_release_is_not_confused_with_permission_failure(self):
        with patch.object(publisher.subprocess, "run", return_value=SimpleNamespace(returncode=1, stdout="", stderr="HTTP 404")):
            self.assertIsNone(publisher.gh("api", "release", missing_ok=True))
        with patch.object(publisher.subprocess, "run", return_value=SimpleNamespace(returncode=1, stdout="", stderr="HTTP 403")):
            with self.assertRaises(ValueError):
                publisher.gh("api", "release", missing_ok=True)

    def test_draft_is_found_in_the_release_list(self):
        draft = {"id": 123, "tag_name": "v1.0.29", "draft": True, "assets": []}
        with patch.object(publisher, "gh", return_value=json.dumps([draft])) as github:
            self.assertEqual(draft, publisher.find_release("owner/repository", "v1.0.29"))
            self.assertIn("releases?", github.call_args.args[1])
            self.assertNotIn("/tags/", github.call_args.args[1])
        with patch.object(publisher, "gh", return_value="[]"):
            self.assertIsNone(publisher.find_release("owner/repository", "v1.0.29"))

    def test_ambiguous_drafts_are_not_modified(self):
        draft = {"id": 123, "tag_name": "v1.0.29", "draft": True, "assets": []}
        with patch.object(publisher, "gh", return_value=json.dumps([draft, dict(draft, id=456)])):
            with self.assertRaises(ValueError):
                publisher.find_release("owner/repository", "v1.0.29")

    def test_tag_resolves_to_the_source_commit(self):
        responses = [json.dumps({"object": {"type": "tag", "sha": "b" * 40}}),
                     json.dumps({"object": {"type": "commit", "sha": "a" * 40}})]
        with patch.object(publisher, "gh", side_effect=responses):
            self.assertEqual("a" * 40, publisher.tag_commit("owner/repository", "v1.0.29"))

    def test_public_release_is_never_modified(self):
        metadata = {"commit": "a" * 40, "apk": "KongyeLocation-1.0.29.apk"}
        with patch.object(publisher, "validate_bundle", return_value=metadata), \
                patch.object(publisher, "tag_commit", return_value="a" * 40), \
                patch.object(publisher, "find_release", return_value={"draft": False}), \
                patch.object(publisher, "gh") as github:
            with self.assertRaises(ValueError):
                publisher.publish(Path("unused"), "v1.0.29", "owner/repository")
            github.assert_not_called()

    def test_mismatched_source_tag_never_uploads(self):
        metadata = {"commit": "a" * 40, "apk": "KongyeLocation-1.0.29.apk"}
        with patch.object(publisher, "validate_bundle", return_value=metadata), \
                patch.object(publisher, "tag_commit", return_value="b" * 40), \
                patch.object(publisher, "gh") as github:
            with self.assertRaises(ValueError):
                publisher.publish(Path("unused"), "v1.0.29", "owner/repository")
            github.assert_not_called()

    def test_uploaded_assets_have_complete_matching_content(self):
        with tempfile.TemporaryDirectory(prefix="kongye-upload-check-") as directory:
            asset = Path(directory) / "fixture.apk"
            asset.write_bytes(b"public fixture")
            valid = {"name": asset.name, "size": asset.stat().st_size, "state": "uploaded",
                     "digest": "sha256:" + release.sha256(asset)}
            publisher.verify_uploaded("owner/repository", "v1.0.29", [valid], [asset])
            for change in ({"size": 0}, {"state": "new"}, {"digest": "sha256:" + "0" * 64}, {"name": "other.apk"}):
                record = dict(valid, **change)
                with self.assertRaises(ValueError):
                    publisher.verify_uploaded("owner/repository", "v1.0.29", [record], [asset])
            with self.assertRaises(ValueError):
                publisher.verify_uploaded("owner/repository", "v1.0.29", [valid, valid], [asset])


class ResumeChecks(unittest.TestCase):
    def source(self):
        run = {"id": 123, "run_attempt": 1, "workflow_id": 456, "event": "push",
               "status": "completed", "head_sha": "a" * 40, "conclusion": "failure"}
        jobs = [{"name": "build", "conclusion": "success", "steps": [
            {"name": name, "conclusion": "success"} for name in resumer.REQUIRED_STEPS]}]
        return run, jobs

    def test_successful_build_can_resume_a_failed_publication(self):
        run, jobs = self.source()
        self.assertEqual("signed-release-123-1", resumer.artifact_name(run, 456, jobs))

    def test_pr_or_other_workflow_artifacts_are_rejected(self):
        run, jobs = self.source()
        for changed in (dict(run, event="pull_request"), dict(run, workflow_id=999), dict(run, status="in_progress")):
            with self.assertRaises(ValueError):
                resumer.artifact_name(changed, 456, jobs)

    def test_unverified_build_is_rejected(self):
        run, jobs = self.source()
        for changed in ([dict(jobs[0], conclusion="failure")], [dict(jobs[0], steps=[])], []):
            with self.assertRaises(ValueError):
                resumer.artifact_name(run, 456, changed)


if __name__ == "__main__":
    unittest.main(verbosity=2)
