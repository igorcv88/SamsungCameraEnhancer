"""Stable patch releases and install-compatible PR previews for the 0.5 series."""
import argparse
import os
import re
import subprocess

SERIES = "0.5"
BASE_CODE = 1000
STEP = 1000
MAX_ANDROID_CODE = 2_100_000_000
PATTERN = re.compile(r"v0\.5\.(0|[1-9][0-9]*)")


def resolve(tags, head_tags, preview=False, pr=0, sha=""):
    patches = [int(m.group(1)) for t in tags if (m := PATTERN.fullmatch(t))]
    existing = [int(m.group(1)) for t in head_tags if (m := PATTERN.fullmatch(t))]
    if len(existing) > 1:
        raise ValueError("Multiple stable release tags on this commit")
    patch = max(patches, default=-1) + 1
    if not preview and existing:
        patch = existing[0]  # Reruns must reuse the tag, never increment it.
    code = BASE_CODE + patch * STEP
    name = f"{SERIES}.{patch}"
    tag = f"v{name}"
    if preview:
        if pr < 1 or not re.fullmatch(r"[0-9a-f]{40}|[0-9a-f]{64}", sha):
            raise ValueError("Invalid preview PR number or SHA")
        code -= 1
        name += f"+pr{pr}.{sha[:12]}"
        tag = ""
    if not 0 < code <= MAX_ANDROID_CODE:
        raise ValueError("Android versionCode outside supported range")
    return dict(version_name=name, version_code=code, tag_name=tag)


def git_lines(*args):
    return subprocess.check_output(["git", *args], text=True).splitlines()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--preview", action="store_true")
    parser.add_argument("--pr", type=int, default=0)
    parser.add_argument("--sha", default="")
    args = parser.parse_args()
    values = resolve(git_lines("tag", "--list"), git_lines("tag", "--points-at", "HEAD"),
                     args.preview, args.pr, args.sha)
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
        for key, value in values.items():
            print(f"{key}={value}", file=out)
