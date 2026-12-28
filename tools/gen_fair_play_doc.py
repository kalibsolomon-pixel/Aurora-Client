"""Regenerate docs/FAIR_PLAY.md from feature/FeatureCatalog.java.

Run from the repository root after changing a feature's fair-play class or
note:  python tools/gen_fair_play_doc.py
FeatureCatalogTest fails when the document and the catalog disagree.
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CATALOG = ROOT / 'core/src/main/java/com/aurora/client/feature/FeatureCatalog.java'
DOC = ROOT / 'docs/FAIR_PLAY.md'

# The catalog decides which switches ship off. Spell out partial features so readers
# can tell, for example, that it is player dots that are covered by the minimap rule.
SWITCH_LABELS = {
    'shieldStatusShowOthers': 'Other Players’ Shields',
    'noFogEnabled': 'Distance Fog',
    'underwaterClarityEnabled': 'Underwater clarity',
    'lavaClarityEnabled': 'Lava clarity',
    'localTimeEnabled': 'Override Local Time',
    'localWeatherEnabled': 'Override Local Weather',
    'playerHealthIndicators': 'Show Above Entities',
    'playerHealthShowPlayers': 'Show Players',
    'playerHealthHudEnabled': 'Show on HUD',
    'totemShowOthers': 'Show Other Players',
    'nametagTotemPopsEnabled': 'Show Totem Pops',
    'minimapShowPlayers': 'Show Players',
}

TEMPLATE = '''# Fair play

This guide explains what Aurora Client shows players and which features may matter for server rules.
Check your server's rules before enabling a feature that gives extra information.

<!-- Generated from FeatureCatalog.java by python tools/gen_fair_play_doc.py. -->

## What Aurora never does

- It sends no custom packets and registers no plugin channels.
- It does not change the client's tick rate or the timing of anything sent to the server.
- It collects and sends no telemetry.

Aurora never sends chat messages or triggers extra settings updates.

## Aurora logos

By default, Aurora adds its name to the client brand Minecraft sends the server at login
and shares a badge with nearby players through Minecraft's skin settings. It leaves out
the Aurora version. Both signals are self-reported. Servers can change the skin flag and
other mods can set it, so a logo cannot verify someone's client.

Turn off **Nametags → Share Aurora Logo** to opt out across
profiles. The skin flag updates at the next Minecraft settings sync. Reconnect to change
the login brand too. **Show Aurora Logo** controls only what you see.

## Classes

| Class | Meaning |
|---|---|
%(classes)s

## Off in a fresh install

Aurora checks these defaults as part of its fair-play tests. Other optional features can also
start off. Existing players keep their saved preferences.

### Whole features

%(features)s

### Individual settings

| Feature | Settings that start off |
|---|---|
%(settings)s

## On in a fresh install, and worth knowing

- Hitboxes are drawn, as vanilla's F3+B draws them.

## Every feature

| Feature | Class | What it does |
|---|---|---|
%(rows)s
'''


def render(source):
    classes = re.findall(r'^\s+([A-Z_]+)\("([^"]+)",\s*"([^"]+)"\)[,;]', source, re.M)
    labels = {name: label for name, label, _ in classes}
    names = dict(re.findall(r'module\("([^"]+)", "([^"]+)",', source)
                 + re.findall(r'setting\("([^"]+)", "([^"]+)"\)', source))
    rows, features, settings = [], [], []
    pattern = r'classify\("([^"]+)",\s*FairPlay\.(\w+),\s*"([^"]*)"((?:,\s*"\w+")*)\s*\);'
    entries = re.findall(pattern, source)
    if len(entries) != len(names) or {fid for fid, *_ in entries} != names.keys():
        raise ValueError("Expected one classification per feature. Check the catalog syntax.")
    for fid, cls, note, switches in entries:
        name = names[fid]
        rows.append(f'| {name} | {labels[cls]} | {note} |')
        fields = re.findall(r'"(\w+)"', switches)
        if not fields:
            continue
        # Most whole-feature switches use the feature id in camelCase. Better
        # Hitreg kept its original field name. Never assume a lone sub-switch
        # disables a whole feature (e.g. minimapShowPlayers).
        feature_key = 'hitreg' if fid == 'better_hitreg' else fid.replace('_', '')
        if len(fields) == 1 and fields[0].removesuffix('Enabled').lower() == feature_key:
            features.append(f'- {name}')
        else:
            missing = set(fields) - SWITCH_LABELS.keys()
            if missing:
                raise ValueError(f'Add switch labels for {name} before generating the guide: {sorted(missing)}')
            controls = ', '.join(SWITCH_LABELS[field] for field in fields)
            settings.append(f'| {name} | {controls} |')
    return TEMPLATE % dict(classes='\n'.join('| %s | %s |' % (label, meaning) for _, label, meaning in classes),
                           features='\n'.join(sorted(features)), settings='\n'.join(sorted(settings)),
                           rows='\n'.join(rows))


def main():
    text = render(CATALOG.read_text(encoding='utf-8'))
    DOC.write_text(text, encoding='utf-8', newline='\n')
    print('wrote', DOC.relative_to(ROOT))


if __name__ == '__main__':
    main()
