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

def client_roots(adapter):
    versions = json.loads((ROOT / 'gradle/minecraft-versions.json').read_text())
    line = next(line for line in versions.values() if line['adapter'] == adapter.name)
    yield adapter / 'src/client'
    for binding in line['bindings']:
        yield ROOT / 'adapters' / binding
    yield ROOT / 'adapters/shared/src/client'


def client_path(relative):
    for root in client_roots(adapter_root()):
        if (root / relative).exists():
            return root / relative
    return ROOT / 'adapters/shared/src/client' / relative
