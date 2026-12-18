"""Resolve selected native sources plus the shared adapter sources."""
import json
import os
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
def adapter_root():
    properties = dict(line.split("=", 1) for line in (ROOT / "gradle.properties").read_text(encoding="utf-8").splitlines() if "=" in line and not line.startswith("#"))
    versions = json.loads((ROOT / 'gradle/minecraft-versions.json').read_text())
    minecraft = os.environ.get('AURORA_MINECRAFT', properties['minecraft_version'])
    return ROOT / "adapters" / versions[minecraft]['adapter']
def client_path(relative):
    adapter = adapter_root()
    native = adapter / "src/client" / relative
    if native.exists():
        return native
    legacy = ROOT / 'adapters/legacy/src/client' / relative
    if adapter.name in ('minecraft-26.1', 'minecraft-26.2', 'minecraft-26.3') and legacy.exists():
        return legacy
    return ROOT / 'adapters/shared/src/client' / relative
