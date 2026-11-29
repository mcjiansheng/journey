#!/usr/bin/env python3
"""Add newly downloaded Android dependencies to the offline Maven cache.

The offline build (docs/设计文档/11-原生端功能对齐.md §3.1) reads only
<main>/.local/android-cached-maven, a Maven-layout view made of symlinks into the
Gradle cache at <main>/.local/gradle-home. After a package adds a dependency:

  1. build once online with GRADLE_USER_HOME=<main>/.local/gradle-home
     (without --offline and --init-script) so the artifacts land in that cache;
  2. run this script to link every cached artifact into the Maven view;
  3. rerun the offline build from §3.1 to confirm it resolves.

  python3 mobile/tools/sync-android-offline-cache.py           add missing links
  python3 mobile/tools/sync-android-offline-cache.py --check   exit 1 if any are missing

Works from the main checkout or any worktree (the main checkout is found via
`git rev-parse --git-common-dir`). Existing links are never changed.

Gradle deletes cache files it has not used for about 30 days. A link whose file
was deleted is "dangling": the offline build fails as soon as a task needs it.
--check reports dangling links too. Building online again with the same
GRADLE_USER_HOME downloads the files back to the same paths (the directory name
is the file's SHA-1), which repairs the links; §3.1 also turns that cleanup off.
"""
import argparse
import os
import subprocess
import sys
from pathlib import Path


def main_checkout() -> Path:
    common = subprocess.check_output(
        ["git", "rev-parse", "--path-format=absolute", "--git-common-dir"], text=True
    ).strip()
    return Path(common).parent


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="only report missing links")
    parser.add_argument("--root", type=Path, help="main checkout (default: from git)")
    args = parser.parse_args()

    root = args.root or main_checkout()
    files = root / ".local/gradle-home/caches/modules-2/files-2.1"
    repo = root / ".local/android-cached-maven"
    if not files.is_dir():
        print(f"Gradle cache not found: {files}", file=sys.stderr)
        return 2

    missing = []
    dangling = sorted(p for p in repo.rglob("*") if p.is_symlink() and not p.exists())
    # files-2.1/<group>/<module>/<version>/<sha1>/<file>
    for group in sorted(p for p in files.iterdir() if p.is_dir()):
        for module in sorted(p for p in group.iterdir() if p.is_dir()):
            for version in sorted(p for p in module.iterdir() if p.is_dir()):
                for digest in sorted(p for p in version.iterdir() if p.is_dir()):
                    for artifact in sorted(p for p in digest.iterdir() if p.is_file()):
                        link = repo.joinpath(*group.name.split("."), module.name, version.name, artifact.name)
                        if not link.exists() and not link.is_symlink():
                            missing.append((link, artifact))

    def report_dangling():
        for link in dangling:
            print(f"dangling: {link.relative_to(repo)}")
        print(f"{len(dangling)} link(s) in {repo} point to deleted cache files")

    if args.check:
        for link, _ in missing:
            print(f"missing: {link.relative_to(repo)}")
        print(f"{len(missing)} artifact(s) missing from {repo}")
        report_dangling()
        return 1 if missing or dangling else 0

    for link, artifact in missing:
        link.parent.mkdir(parents=True, exist_ok=True)
        os.symlink(artifact, link)
    print(f"linked {len(missing)} artifact(s) into {repo}")
    if dangling:
        report_dangling()
        print("Build online again with this GRADLE_USER_HOME (see §3.1) to download them back.")
    return 1 if dangling else 0


if __name__ == "__main__":
    sys.exit(main())
