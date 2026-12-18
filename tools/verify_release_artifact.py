#!/usr/bin/env python3
"""Fail-closed Aurora release artifact checks used before and after publication."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path


REPO_ID = "kalibsolomon-pixel/Aurora-Client"
SCHEMA_VERSION = 2
VERSION_PATTERN = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z][0-9A-Za-z.-]*)?\Z")
SHA_PATTERN = re.compile(r"[0-9a-f]{40}\Z")
HASH_PATTERN = re.compile(r"[0-9a-f]{64}\Z")


class ReleaseError(ValueError):
    """An artifact or release cannot pass the publication gate."""


def require_version(version: str, channel: str) -> str:
    if not VERSION_PATTERN.fullmatch(version):
        raise ReleaseError("version must be X.Y.Z with an optional prerelease suffix")
    if channel == "stable" and "-" in version:
        raise ReleaseError("stable versions must not have a prerelease suffix")
    if channel == "beta" and not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+-beta\.[0-9]+", version):
        raise ReleaseError("beta versions must use X.Y.Z-beta.N")
    if channel == "nightly" and not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+-nightly\.[0-9]{8}", version):
        raise ReleaseError("nightly versions must use X.Y.Z-nightly.YYYYMMDD")
    if channel not in {"stable", "beta", "nightly"}:
        raise ReleaseError("channel must be stable, beta, or nightly")
    return "v" + version


def read_properties(path: Path) -> dict[str, str]:
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except OSError as error:
        raise ReleaseError(f"cannot read source version properties: {error}") from error
    values: dict[str, str] = {}
    for line in lines:
        line = line.strip()
        if not line or line.startswith(("#", "!")) or "=" not in line:
            continue
        key, value = (part.strip() for part in line.split("=", 1))
        if key in values:
            raise ReleaseError(f"duplicate Gradle property: {key}")
        values[key] = value
    return values


def find_runtime_jar(directory: Path, version: str, minecraft_version: str) -> Path:
    jars = sorted(directory.glob("*.jar"))
    expected = directory / f"aurora-{version}-mc{minecraft_version}.jar"
    if len(jars) != 1 or jars[0] != expected or not expected.is_file():
        raise ReleaseError(
            f"expected exactly one runtime JAR named {expected.name}; found {[p.name for p in jars]}"
        )
    return expected


def minecraft_requirement(version: str) -> str:
    return version if version in ("26.4", "26.4.1") else "~" + version


def inspect_jar(path: Path, version: str, minecraft_version: str | None = None) -> dict[str, str]:
    try:
        with zipfile.ZipFile(path) as archive:
            entries = archive.infolist()
            if len(entries) > 10_000 or sum(entry.file_size for entry in entries) > 512 * 1024 * 1024:
                raise ReleaseError("runtime JAR exceeds archive inspection limits")
            metadata_entries = [entry for entry in entries if entry.filename == "fabric.mod.json"]
            if len(metadata_entries) != 1:
                raise ReleaseError("JAR must contain exactly one root fabric.mod.json")
            if metadata_entries[0].file_size > 256 * 1024:
                raise ReleaseError("fabric.mod.json exceeds its inspection limit")
            if archive.testzip() is not None:
                raise ReleaseError("JAR contains a corrupt archive entry")
            raw = archive.read("fabric.mod.json")
    except (OSError, zipfile.BadZipFile, RuntimeError) as error:
        raise ReleaseError(f"runtime JAR is not a valid readable archive: {error}") from error
    try:
        mod = json.loads(raw.decode("utf-8"))
    except (UnicodeError, json.JSONDecodeError) as error:
        raise ReleaseError("fabric.mod.json is malformed") from error
    if not isinstance(mod, dict) or mod.get("id") != "aurora":
        raise ReleaseError("runtime JAR mod id must be aurora")
    if mod.get("version") != version:
        raise ReleaseError("runtime JAR version does not match the requested version")
    if mod.get("environment") != "client":
        raise ReleaseError("runtime JAR must declare the client environment")
    depends = mod.get("depends")
    if not isinstance(depends, dict):
        raise ReleaseError("runtime JAR has no dependency map")
    for key in ("minecraft", "fabricloader", "java", "fabric-api"):
        if not isinstance(depends.get(key), str) or not depends[key].strip():
            raise ReleaseError(f"runtime JAR is missing the {key} dependency")
    # Patch releases sharing the 26.4 adapter have distinct protocols and exact manifests.
    if minecraft_version is not None and depends["minecraft"] != minecraft_requirement(minecraft_version):
        raise ReleaseError("runtime JAR Minecraft requirement differs from gradle.properties")
    return {
        "modId": mod["id"],
        "minecraftRequirement": depends["minecraft"],
        "fabricLoaderRequirement": depends["fabricloader"],
        "fabricApiRequirement": depends["fabric-api"],
        "javaRequirement": depends["java"],
    }


def digest_and_size(path: Path) -> tuple[str, int]:
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
            size += len(chunk)
    if size == 0:
        raise ReleaseError("runtime JAR is empty")
    return digest.hexdigest(), size


def inspect_candidate(root: Path, jar_dir: Path, version: str, channel: str, source_sha: str,
                      minecraft: str | None = None) -> dict:
    tag = require_version(version, channel)
    if not SHA_PATTERN.fullmatch(source_sha):
        raise ReleaseError("source SHA must be a full lowercase commit SHA")
    properties = read_properties(root / "gradle.properties")
    if minecraft is not None:
        versions = json.loads((root / 'gradle/minecraft-versions.json').read_text(encoding='utf-8'))
        if minecraft not in versions:
            raise ReleaseError("unsupported Minecraft line")
        properties.update(minecraft_version=minecraft, fabric_api_version=versions[minecraft]['fabricApi'])
    if properties.get("mod_version") != version:
        raise ReleaseError("gradle.properties mod_version differs from the requested version")
    minecraft_version = properties.get("minecraft_version")
    if not minecraft_version:
        raise ReleaseError("gradle.properties is missing minecraft_version")
    for property_name in ("loader_version", "fabric_api_version"):
        if not properties.get(property_name):
            raise ReleaseError(f"gradle.properties is missing {property_name}")
    jar = find_runtime_jar(jar_dir, version, minecraft_version)
    identity = inspect_jar(jar, version, minecraft_version)
    sha256, size = digest_and_size(jar)
    return {
        "schemaVersion": SCHEMA_VERSION,
        "version": version,
        "channel": channel,
        "tag": tag,
        "sourceSha": source_sha,
        "fileName": jar.name,
        "sizeBytes": size,
        "sha256": sha256,
        "minecraftVersion": minecraft_version,
        "buildFabricLoaderVersion": properties["loader_version"],
        "buildFabricApiVersion": properties["fabric_api_version"],
        **identity,
    }


def load_metadata(path: Path) -> dict:
    try:
        value = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise ReleaseError("release metadata is unreadable or malformed") from error
    return validate_metadata(value)


def validate_metadata(value: dict) -> dict:
    if isinstance(value, dict) and type(value.get('schemaVersion')) is int and value.get('schemaVersion') == 3:
        artifacts = value.get('artifacts')
        versions = value.get('minecraftVersions')
        if not isinstance(artifacts, list) or not artifacts or not isinstance(versions, list):
            raise ReleaseError('parity metadata requires a complete artifact list')
        supported = json.loads((Path(__file__).resolve().parents[1] / 'gradle/minecraft-versions.json').read_text(encoding='utf-8'))
        if versions != list(supported):
            raise ReleaseError('parity metadata omits or changes a supported Minecraft line')
        for item in artifacts:
            validate_metadata(item)
            if item.get('schemaVersion') != SCHEMA_VERSION or any(item.get(k) != value.get(k) for k in ('version', 'channel', 'tag', 'sourceSha')):
                raise ReleaseError('parity artifacts must share one version, channel and exact source')
        actual = [item['minecraftVersion'] for item in artifacts]
        if actual != versions or len(set(actual)) != len(actual):
            raise ReleaseError('missing, duplicated or reordered parity artifacts')
        return value
    if (not isinstance(value, dict) or type(value.get("schemaVersion")) is not int
            or value["schemaVersion"] != SCHEMA_VERSION):
        raise ReleaseError("release metadata schema is unsupported")
    version, channel = value.get("version"), value.get("channel")
    if not isinstance(version, str) or not isinstance(channel, str):
        raise ReleaseError("release metadata lacks a version or channel")
    if value.get("tag") != require_version(version, channel):
        raise ReleaseError("release tag does not match the version")
    minecraft = value.get("minecraftVersion")
    if not isinstance(minecraft, str) or not re.fullmatch(r"[0-9]+(?:\.[0-9]+){1,2}", minecraft):
        raise ReleaseError("release metadata has an invalid Minecraft version")
    if value.get("fileName") != f"aurora-{version}-mc{minecraft}.jar":
        raise ReleaseError("release asset filename does not match the version")
    if not isinstance(value.get("sourceSha"), str) or not SHA_PATTERN.fullmatch(value["sourceSha"]):
        raise ReleaseError("release metadata has an invalid source SHA")
    if not isinstance(value.get("sha256"), str) or not HASH_PATTERN.fullmatch(value["sha256"]):
        raise ReleaseError("release metadata has an invalid SHA-256")
    if type(value.get("sizeBytes")) is not int or value["sizeBytes"] <= 0:
        raise ReleaseError("release metadata has an invalid size")
    return value


def inspect_parity_candidate(root: Path, version: str, channel: str, source_sha: str) -> dict:
    versions = json.loads((root / 'gradle/minecraft-versions.json').read_text(encoding='utf-8'))
    artifacts = [inspect_candidate(root, root / f'build/minecraft-{mc}/libs', version, channel, source_sha, mc)
                 for mc in versions]
    return validate_metadata(dict(schemaVersion=3, version=version, channel=channel,
                                  tag=require_version(version, channel), sourceSha=source_sha,
                                  minecraftVersions=list(versions), artifacts=artifacts))


def artifact_entries(metadata: dict) -> list[dict]:
    return metadata['artifacts'] if metadata['schemaVersion'] == 3 else [metadata]


def verify_candidates(metadata: dict, directory: Path, version: str, channel: str, source_sha: str) -> None:
    entries = artifact_entries(metadata)
    if {p.name for p in directory.glob('*.jar')} != {m['fileName'] for m in entries}:
        raise ReleaseError('bundle must contain exactly the complete expected runtime JAR set')
    for item in entries:
        verify_bundle(item, directory / item['fileName'], version, channel, source_sha)


def verify_bundle(metadata: dict, jar: Path, version: str, channel: str, source_sha: str) -> None:
    if (metadata["version"], metadata["channel"], metadata["sourceSha"]) != (
        version, channel, source_sha
    ):
        raise ReleaseError("handoff metadata does not match the requested release and source")
    if jar.name != metadata["fileName"]:
        raise ReleaseError("handoff JAR filename does not match the verified candidate")
    actual_hash, actual_size = digest_and_size(jar)
    if actual_hash != metadata["sha256"] or actual_size != metadata["sizeBytes"]:
        raise ReleaseError("handoff/public JAR SHA-256 or size differs from the verified candidate")
    identity = inspect_jar(jar, version, metadata["minecraftVersion"])
    if any(metadata.get(key) != value for key, value in identity.items()):
        raise ReleaseError("handoff/public JAR metadata differs from the verified candidate")


def github_value(repo: str, path: str, *, authenticated: bool, missing_ok: bool = False):
    if repo != REPO_ID:
        raise ReleaseError("release tooling is pinned to the canonical Aurora-Client repository")
    request = urllib.request.Request(
        f"https://api.github.com/repos/{repo}/{path}",
        headers={"Accept": "application/vnd.github+json", "User-Agent": "aurora-release-verifier"},
    )
    if authenticated:
        token = os.environ.get("GH_TOKEN")
        if not token:
            raise ReleaseError("GH_TOKEN is required for release API checks")
        request.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            body = response.read(2 * 1024 * 1024 + 1)
    except urllib.error.HTTPError as error:
        if missing_ok and error.code == 404:
            return None
        raise ReleaseError(f"GitHub API returned HTTP {error.code} for {path}") from error
    except urllib.error.URLError as error:
        raise ReleaseError(f"GitHub API unavailable for {path}") from error
    if len(body) > 2 * 1024 * 1024:
        raise ReleaseError("GitHub API response is too large")
    try:
        return json.loads(body)
    except json.JSONDecodeError as error:
        raise ReleaseError("GitHub API returned malformed JSON") from error


def github_json(repo: str, path: str, *, authenticated: bool, missing_ok: bool = False) -> dict | None:
    value = github_value(repo, path, authenticated=authenticated, missing_ok=missing_ok)
    if value is not None and not isinstance(value, dict):
        raise ReleaseError("GitHub API returned an unexpected response")
    return value


def github_json_list(repo: str, path: str, *, authenticated: bool) -> list:
    value = github_value(repo, path, authenticated=authenticated)
    if not isinstance(value, list) or any(not isinstance(item, dict) for item in value):
        raise ReleaseError("GitHub API returned an unexpected response")
    return value


def check_collision(repo: str, version: str, channel: str) -> None:
    tag = require_version(version, channel)
    encoded = urllib.parse.quote(tag, safe="")
    if github_json(repo, "git/ref/tags/" + encoded, authenticated=True, missing_ok=True) is not None:
        raise ReleaseError(f"tag {tag} already exists; published tags are never reused")
    if github_json(repo, "releases/tags/" + encoded, authenticated=True, missing_ok=True) is not None:
        raise ReleaseError(f"release {tag} already exists; published releases are never repaired automatically")


def find_draft_by_tag(repo: str, tag: str) -> dict:
    """Locate the single draft release intended for ``tag``.

    Drafts are NOT addressable through ``releases/tags/{tag}`` — that route
    only resolves published releases (the v2.1.4 incident's draft check could
    never have worked through it). The authenticated release listing is scanned
    instead, failing closed on ambiguity or on any published release already
    occupying the tag.
    """
    page = 1
    while True:
        releases = github_json_list(repo, f"releases?per_page=100&page={page}", authenticated=True)
        published = [item for item in releases if item.get("draft") is not True and item.get("tag_name") == tag]
        if published:
            raise ReleaseError(
                f"tag {tag} already has a published release; never repair or re-publish it automatically"
            )
        drafts = [item for item in releases if item.get("draft") is True and item.get("tag_name") == tag]
        if drafts:
            if len(drafts) > 1:
                raise ReleaseError(f"multiple drafts target tag {tag}; resolve the ambiguity manually")
            return drafts[0]
        if len(releases) < 100:
            raise ReleaseError(
                f"no draft release targets tag {tag}; create the draft with the exact target commit first"
            )
        page += 1


def validate_release_state(release: dict, metadata: dict, *, draft: bool) -> str | None:
    if metadata['schemaVersion'] == 3:
        assets = release.get('assets')
        expected = {m['fileName'] for m in metadata['artifacts']}
        if not isinstance(assets, list) or len(assets) != len(expected) or {a.get('name') for a in assets} != expected:
            raise ReleaseError('release must contain exactly every supported Minecraft artifact')
        for item in metadata['artifacts']:
            asset = next(a for a in assets if a['name'] == item['fileName'])
            validate_release_state({**release, 'assets': [asset]}, item, draft=draft)
        return None
    if release.get("tag_name") != metadata["tag"] or release.get("draft") is not draft:
        raise ReleaseError("release tag or draft state is wrong")
    if release.get("target_commitish") != metadata["sourceSha"]:
        raise ReleaseError("release target differs from the exact built source commit")
    if release.get("prerelease") is not (metadata["channel"] != "stable"):
        raise ReleaseError("release prerelease flag differs from the selected channel")
    if not draft and release.get("immutable") is not True:
        raise ReleaseError("published release is not immutable")
    if draft and release.get("immutable") is True:
        raise ReleaseError("draft release is already immutable; refuse to validate a wrong-state fetch")
    assets = release.get("assets")
    if not isinstance(assets, list) or len(assets) != 1:
        raise ReleaseError("release must contain exactly one runtime JAR asset before finalization")
    asset = assets[0]
    if not isinstance(asset, dict) or asset.get("name") != metadata["fileName"]:
        raise ReleaseError("release runtime JAR asset name is wrong")
    if asset.get("size") != metadata["sizeBytes"] or asset.get("state") != "uploaded":
        raise ReleaseError("release runtime JAR asset is incomplete or has the wrong size")
    github_digest = asset.get("digest")
    if github_digest and github_digest != "sha256:" + metadata["sha256"]:
        raise ReleaseError("GitHub asset digest differs from the verified candidate")
    url = asset.get("browser_download_url")
    expected = f"https://github.com/{REPO_ID}/releases/download/{metadata['tag']}/{metadata['fileName']}"
    # Draft assets legitimately expose no final URL until publication: GitHub
    # serves them under an "untagged-<id>/" path (or null). Only the filename
    # within this repository's download scope is meaningful at draft stage; the
    # exact immutable tag URL is enforced post-publication instead.
    if draft:
        if url is not None and not (
            url.startswith(f"https://github.com/{REPO_ID}/releases/download/")
            and url.rsplit("/", 1)[-1] == metadata["fileName"]
        ):
            raise ReleaseError("draft asset URL is outside the repository release-download scope")
    elif url != expected:
        raise ReleaseError("release asset URL is not the expected immutable tag asset URL")
    return url


def download_public(url: str, path: Path, size: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(url, headers={"User-Agent": "aurora-public-release-audit"})
    temporary = None
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            if response.status != 200:
                raise ReleaseError("public asset download did not return HTTP 200")
            with tempfile.NamedTemporaryFile(dir=path.parent, prefix="aurora-public-", suffix=".part", delete=False) as output:
                temporary = Path(output.name)
                remaining = size
                while chunk := response.read(min(1024 * 1024, remaining + 1)):
                    output.write(chunk)
                    remaining -= len(chunk)
                    if remaining < 0:
                        raise ReleaseError("public asset exceeded its recorded size")
        if remaining != 0:
            raise ReleaseError("public asset was shorter than its recorded size")
        temporary.replace(path)
    except (urllib.error.HTTPError, urllib.error.URLError) as error:
        raise ReleaseError("anonymous public asset download failed") from error
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    inspect = sub.add_parser("inspect")
    inspect.add_argument("--source-root", type=Path, required=True)
    inspect.add_argument("--jar-dir", type=Path, required=True)
    inspect.add_argument("--version", required=True)
    inspect.add_argument("--channel", required=True)
    inspect.add_argument("--source-sha", required=True)
    inspect.add_argument("--output", type=Path, required=True)
    inspect.add_argument('--parity', action='store_true', help='Inspect every pinned line from one source tree')
    verify = sub.add_parser("verify")
    verify.add_argument("--metadata", type=Path, required=True)
    verify.add_argument("--jar-dir", type=Path, required=True)
    verify.add_argument("--version", required=True)
    verify.add_argument("--channel", required=True)
    verify.add_argument("--source-sha", required=True)
    collision = sub.add_parser("collision")
    collision.add_argument("--repo", required=True)
    collision.add_argument("--version", required=True)
    collision.add_argument("--channel", required=True)
    draft = sub.add_parser("draft")
    draft.add_argument("--repo", required=True)
    draft.add_argument("--metadata", type=Path, required=True)
    public = sub.add_parser("public")
    public.add_argument("--repo", required=True)
    public.add_argument("--metadata", type=Path, required=True)
    public.add_argument("--download-dir", type=Path, required=True)
    args = parser.parse_args()

    if args.command == "inspect":
        metadata = (inspect_parity_candidate(args.source_root, args.version, args.channel, args.source_sha)
                    if args.parity else inspect_candidate(args.source_root, args.jar_dir, args.version, args.channel, args.source_sha))
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(metadata, sort_keys=True))
    elif args.command == "verify":
        metadata = load_metadata(args.metadata)
        verify_candidates(metadata, args.jar_dir, args.version, args.channel, args.source_sha)
        print(json.dumps(metadata, sort_keys=True))
    elif args.command == "collision":
        check_collision(args.repo, args.version, args.channel)
        print("requested tag and release are unused")
    elif args.command == "draft":
        metadata = load_metadata(args.metadata)
        release = find_draft_by_tag(args.repo, metadata["tag"])
        validate_release_state(release, metadata, draft=True)
        print("draft contains the complete expected runtime JAR and exact source target")
    elif args.command == "public":
        metadata = load_metadata(args.metadata)
        release = github_json(
            args.repo, "releases/tags/" + urllib.parse.quote(metadata["tag"], safe=""),
            authenticated=False,
        )
        if release is None:
            raise ReleaseError("published release does not exist; publication is a separate owner step")
        validate_release_state(release, metadata, draft=False)
        for item in artifact_entries(metadata):
            url = next(a['browser_download_url'] for a in release['assets'] if a['name'] == item['fileName'])
            jar = args.download_dir / item['fileName']
            download_public(url, jar, item['sizeBytes'])
            verify_bundle(item, jar, item['version'], item['channel'], item['sourceSha'])
            print(f"anonymous public JAR verified: {item['fileName']}, sha256:{item['sha256']}")


if __name__ == "__main__":
    try:
        main()
    except (ReleaseError, OSError, KeyError, TypeError) as error:
        print(f"release verification failed: {error}", file=sys.stderr)
        sys.exit(1)
