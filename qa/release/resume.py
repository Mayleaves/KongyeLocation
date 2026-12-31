#!/usr/bin/env python3
"""Resume publication using an already verified build, without loading signing secrets."""

import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess

_spec = importlib.util.spec_from_file_location("kongye_publication_resume", Path(__file__).with_name("publish.py"))
publisher = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(publisher)

REQUIRED_STEPS = {
    "Verify certificate, package, version and both native architectures",
    "Upload only verified public release files",
}


def artifact_name(run, workflow_id, jobs):
    if (run.get("workflow_id") != workflow_id or run.get("event") not in ("push", "workflow_dispatch")
            or run.get("status") != "completed" or not re.fullmatch(r"[0-9a-f]{40}", run.get("head_sha", ""))):
        raise ValueError("Only completed, trusted release-workflow builds can be resumed")
    builds = [job for job in jobs if job.get("name") == "build"]
    if len(builds) != 1 or builds[0].get("conclusion") != "success":
        raise ValueError("The source run has no successful release build")
    completed = {step["name"] for step in builds[0].get("steps", []) if step.get("conclusion") == "success"}
    if not REQUIRED_STEPS <= completed:
        raise ValueError("Source build did not verify and upload the signed APK")
    run_id, attempt = run.get("id"), run.get("run_attempt")
    if not isinstance(run_id, int) or not isinstance(attempt, int) or run_id <= 0 or attempt <= 0:
        raise ValueError("Invalid source build identity")
    return f"signed-release-{run_id}-{attempt}"


def resume(run_id, tag, repository, directory):
    if not re.fullmatch(r"[0-9]+", run_id) or not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag):
        raise ValueError("Invalid build run or release tag")
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
        raise ValueError("Invalid GitHub repository")
    workflow = json.loads(publisher.gh("api", f"repos/{repository}/actions/workflows/release.yml"))
    run = json.loads(publisher.gh("api", f"repos/{repository}/actions/runs/{run_id}"))
    jobs = json.loads(publisher.gh("api", f"repos/{repository}/actions/runs/{run_id}/jobs"))["jobs"]
    name = artifact_name(run, workflow["id"], jobs)
    if run["id"] != int(run_id):
        raise ValueError("Source build identity does not match the request")
    source = subprocess.run(["git", "merge-base", "--is-ancestor", run["head_sha"], "origin/main"],
                            capture_output=True, text=True, timeout=30)
    if source.returncode:
        raise ValueError("Source release workflow commit is not in trusted main")
    directory.mkdir(parents=True, exist_ok=True)
    if any(directory.iterdir()):
        raise ValueError("Artifact download directory must be empty")
    publisher.gh("run", "download", run_id, "--repo", repository, "--name", name, "--dir", str(directory))
    metadata = publisher.validate_bundle(directory, tag)
    if publisher.tag_commit(repository, tag) != metadata["commit"]:
        raise ValueError("Downloaded APK source does not match the release tag")
    print(f"Resumed verified signed build {run_id}; no signing secrets loaded")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_id")
    parser.add_argument("--tag", required=True)
    parser.add_argument("--directory", type=Path, default=Path("build/release"))
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    arguments = parser.parse_args()
    try:
        resume(arguments.run_id, arguments.tag, arguments.repo, arguments.directory)
    except (ValueError, OSError, KeyError, subprocess.SubprocessError) as error:
        parser.exit(1, f"Release resume stopped: {error}\n")


if __name__ == "__main__":
    main()
