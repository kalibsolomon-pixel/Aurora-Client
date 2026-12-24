"""Parity release invariants: complete artifact sets and source-bound GPU gates."""
import copy
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from tools import parity_acceptance as acceptance
from tools.source_tree import client_roots
from tools import verify_release_artifact as release

ROOT = Path(__file__).resolve().parents[1]


def artifact(mc):
    return dict(schemaVersion=release.SCHEMA_VERSION, version='3.4.0', channel='stable', tag='v3.4.0',
                sourceSha='a' * 40, minecraftVersion=mc, fileName=f'aurora-3.4.0-mc{mc}.jar', sizeBytes=10,
                sha256='b' * 64)


def bundle():
    items = [artifact(mc) for mc in acceptance.versions(ROOT)]
    return dict(schemaVersion=3, version='3.4.0', channel='stable', tag='v3.4.0', sourceSha='a' * 40,
                minecraftVersions=[m['minecraftVersion'] for m in items], artifacts=items)


class ParityTest(unittest.TestCase):
    def test_ci_builds_the_entire_support_window(self):
        import ast
        workflow = (ROOT / '.github/workflows/build.yml').read_text(encoding='utf-8')
        matrix = next(line for line in workflow.splitlines() if line.strip().startswith('minecraft:'))
        versions = acceptance.versions(ROOT)
        self.assertCountEqual(versions, ast.literal_eval(matrix.split(':', 1)[1].strip()))
        self.assertTrue(versions['1.21.11']['remap'])

    def test_every_declared_adapter_has_native_manifest_and_feature_registry(self):
        catalog = (ROOT / 'core/src/main/java/com/aurora/client/feature/FeatureCatalog.java').read_text(encoding='utf-8')
        import re
        bindings = set(re.findall(r'\bmixin\("([^"]+)"', catalog))
        bindings.remove('hitreg.')
        hitreg = re.search(r'for \(String hitreg : List.of\((.*?)\)\)', catalog, re.S)[1]
        bindings.update('hitreg.' + name for name in re.findall(r'"([^"]+)"', hitreg))
        covered = set()
        registries = []
        for mc, line in acceptance.versions(ROOT).items():
            native = ROOT / 'adapters' / line['adapter'] / 'src/client'
            manifest = json.loads((native / 'resources/aurora.mixins.json').read_text())
            self.assertEqual(len(manifest['client']), len(set(manifest['client'])))
            for mixin in manifest['client']:
                self.assertIn(mixin, bindings)
                covered.add(mixin)
                relative = Path('com/aurora/client/mixin') / (mixin.replace('.', '/') + '.java')
                self.assertEqual(1, sum((root / 'java' / relative).is_file()
                                        for root in client_roots(native.parents[1])), mixin)
            metadata = json.loads((native / 'resources/fabric.mod.json').read_text())
            self.assertEqual(release.minecraft_requirement(mc), metadata['depends']['minecraft'].replace('${minecraft}', mc))
            registry = native / 'java/com/aurora/client/screen/FeatureRegistry.java'
            if not registry.exists(): registry = ROOT / 'adapters/shared/src/client/java/com/aurora/client/screen/FeatureRegistry.java'
            registries.append(registry.resolve())
        self.assertEqual(bindings, covered, 'Every native binding must ship on a supported line')
        self.assertTrue(all(r == registries[0] for r in registries))
        self.assertEqual(ROOT / 'adapters/shared/src/client/java/com/aurora/client/screen/FeatureRegistry.java', registries[0])

    def test_full_bundle_is_valid_and_historical_single_artifact_still_loads(self):
        self.assertEqual(6, len(release.artifact_entries(release.validate_metadata(bundle()))))
        self.assertEqual([artifact('26.3')], release.artifact_entries(release.validate_metadata(artifact('26.3'))))

    def test_missing_duplicate_and_mixed_source_artifacts_fail_closed(self):
        for change in ('missing', 'subset', 'duplicate', 'source', 'version'):
            value = bundle()
            if change == 'missing': value['artifacts'].pop()
            elif change == 'subset':
                value['artifacts'].pop()
                value['minecraftVersions'].pop()
            elif change == 'duplicate': value['artifacts'][1] = value['artifacts'][0]
            elif change == 'source': value['artifacts'][0]['sourceSha'] = 'c' * 40
            else: value['artifacts'][0]['version'] = '3.5.0'
            with self.subTest(change=change), self.assertRaises(release.ReleaseError):
                release.validate_metadata(value)

    def test_draft_asset_omission_and_extra_asset_fail_before_publication(self):
        value = bundle()
        for names in ([a['fileName'] for a in value['artifacts'][:-1]], [a['fileName'] for a in value['artifacts']] + ['unexpected.jar']):
            with self.assertRaises(release.ReleaseError):
                release.validate_release_state(dict(assets=[dict(name=n) for n in names]), value, draft=True)

    def test_all_draft_assets_are_individually_verified(self):
        value = bundle()
        state = dict(tag_name='v3.4.0', target_commitish='a'*40, draft=True, immutable=False, prerelease=False,
                     assets=[dict(name=a['fileName'], size=a['sizeBytes'], state='uploaded', digest='sha256:'+a['sha256']) for a in value['artifacts']])
        release.validate_release_state(state, value, draft=True)
        state['assets'][2]['digest'] = 'sha256:' + 'c'*64
        with self.assertRaises(release.ReleaseError): release.validate_release_state(state, value, draft=True)

    def test_handoff_rejects_an_extra_or_missing_jar(self):
        with tempfile.TemporaryDirectory() as temporary:
            with self.assertRaises(release.ReleaseError):
                release.verify_candidates(bundle(), Path(temporary), '3.4.0', 'stable', 'a'*40)

    def test_budget_and_warmups_are_unchanged(self):
        good = dict(mean=.25, p95=.40, fills=100, glass=0, verdict='within')
        runs = [dict(mean=5, p95=9, fills=0, glass=0, verdict='OVER')] * 2 + [good]*4
        acceptance.validate_runs(runs)
        for field, value in [('mean', .251), ('p95', .401), ('fills', 101), ('glass', 1), ('verdict', 'not judged'),
                             ('mean', float('nan')), ('p95', float('inf')), ('fills', -1)]:
            bad = copy.deepcopy(runs)
            bad[3][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): acceptance.validate_runs(bad)
        with self.assertRaises(ValueError): acceptance.validate_runs(runs[:-1])

    def test_fingerprint_order_is_the_same_on_every_host(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for name in ('build.gradle', 'settings.gradle', 'gradle.properties', 'core/build.gradle', 'ports/build.gradle',
                         'gradle/minecraft-versions.json', 'tools/parity_acceptance.py', 'tools/parity.py', 'tools/overhead_check.py'):
                (root / name).parent.mkdir(parents=True, exist_ok=True)
                (root / name).write_text(name)
            for directory in ('core/src/main', 'ports/src/main', 'tools/matrix'):
                (root / directory).mkdir(parents=True, exist_ok=True)
            (root / 'adapters/x').mkdir(parents=True)
            # Case-sensitive order puts "Zed" first; the Windows order the evidence used puts "a_b" first.
            (root / 'adapters/x/Zed.java').write_text('z')
            (root / 'adapters/x/a_b.java').write_text('a')
            fed = []

            class Recorder:
                def update(self, data):
                    fed.append(data)

                def hexdigest(self):
                    return ''

            real = hashlib.sha256
            with patch.object(acceptance.hashlib, 'sha256', side_effect=lambda *a: Recorder() if not a else real(*a)):
                acceptance.fingerprint(root)
            names = [d.rstrip(b'\0').decode() for d in fed if d.endswith(b'\0')]
            self.assertLess(names.index('adapters/x/a_b.java'), names.index('adapters/x/Zed.java'))

    def test_acceptance_rejects_stale_sources_and_missing_rows(self):
        with self.assertRaises(ValueError): acceptance.verify(ROOT, dict(sourceInputsSha256='old', rows=[]))
        with patch.object(acceptance, 'fingerprint', return_value='same'):
            with self.assertRaises(ValueError): acceptance.verify(ROOT, dict(sourceInputsSha256='same', rows=[]))

    def test_extended_coverage_follows_shared_and_native_sources(self):
        every = set(acceptance.versions(ROOT))
        for path, lines in [
            ('docs/MOD_MATRIX.md', set()),
            ('core/src/main/java/com/aurora/client/config/AuroraConfig.java', set()),
            ('adapters/minecraft-26.3/src/test/java/RendererTest.java', set()),
            ('adapters/minecraft-26.4/src/client/resources/aurora.mixins.json', {'26.4', '26.4.1'}),
            ('adapters/legacy/src/client/java/Renderer.java', {'1.21.11', '26.1.2', '26.2', '26.3'}),
            ('adapters/legacy/src/pre26.2/java/Renderer.java', {'1.21.11', '26.1.2'}),
            ('adapters/legacy/src/modern/java/Renderer.java', {'26.1.2', '26.2', '26.3'}),
            ('adapters/modern/src/client/java/Renderer.java', every - {'1.21.11'}),
            ('adapters/minecraft-1.21.11/names.tiny', {'1.21.11'}),
            ('tools/matrix/pins-26.2.json', {'26.2'}),
            ('gradle/minecraft-versions.json', every),
            ('tools/parity.py', every),
            ('tools/parity_acceptance.py', every),
            ('tools/overhead_check.py', every),
            ('core/src/main/java/com/aurora/client/feature/FeatureCatalog.java', every),
            ('adapters/shared/src/client/java/com/aurora/client/resourcepack/ProfilePacks.java', every),
            ('ports/src/main/java/Draw.java', every),
        ]:
            with self.subTest(path=path):
                self.assertEqual(lines, acceptance.extended_lines(ROOT, [path]))
        self.assertEqual({'26.1.2', '26.2'}, acceptance.extended_lines(ROOT, [
            'adapters/minecraft-26.1/src/client/java/mixin/Test.java', 'tools/matrix/pins-26.2.json']))

    def test_plan_includes_untracked_files_and_ignores_only_version_bumps(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / 'gradle').mkdir()
            (root / 'gradle/minecraft-versions.json').write_text(json.dumps(acceptance.versions(ROOT)))
            properties = root / 'gradle.properties'
            properties.write_text('mod_version=1.2.4\nloader_version=1\n')
            results = [b'false\n', b'\n', b'v1.2.3\n', b'gradle.properties\0',
                       b'adapters/minecraft-26.3/src/client/resources/shader.vsh\0', b'mod_version=1.2.3\nloader_version=1\n']
            with patch.object(acceptance.subprocess, 'check_output', side_effect=results):
                self.assertEqual({'26.3'}, acceptance.release_lines(root))
            properties.write_text('mod_version=1.2.4\nloader_version=2\n')
            with patch.object(acceptance.subprocess, 'check_output', side_effect=results):
                self.assertEqual(set(acceptance.versions(ROOT)), acceptance.release_lines(root))

    def test_tagged_release_compares_against_its_predecessor(self):
        def git(command, **kwargs):
            if 'rev-parse' in command:
                return b'false\n' if '--is-shallow-repository' in command else b'\n'
            if 'describe' in command:
                return b'v1.0.0\n' if command[-1] == 'HEAD^1' else b'v1.0.1\n'
            if 'diff' in command and 'v1.0.0' in command:
                return b'adapters/minecraft-26.2/src/client/Screen.java\0'
            return b''

        with patch.object(acceptance.subprocess, 'check_output', side_effect=git):
            # A comparison with HEAD gives no lines. A failed git command selects every line.
            self.assertEqual({'26.2'}, acceptance.release_lines(ROOT))

    def test_missing_history_never_reduces_coverage(self):
        for outcome in ([b'true\n'], OSError('no git')):
            with patch.object(acceptance.subprocess, 'check_output', side_effect=outcome):
                self.assertEqual(set(acceptance.versions(ROOT)), acceptance.release_lines(ROOT))

    def test_extended_pins_cannot_remove_the_baseline(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / 'tools/matrix').mkdir(parents=True)
            (root / 'gradle').mkdir()
            (root / 'gradle/minecraft-versions.json').write_text(json.dumps({'26.3': acceptance.versions(ROOT)['26.3']}))
            pins = root / 'tools/matrix/pins-26.3.json'
            for sets in ({}, {'baseline': ['iris']}):
                pins.write_text(json.dumps({'minecraft': '26.3', 'sets': sets}))
                with self.assertRaises(ValueError):
                    list(acceptance.required_rows(root, extended={'26.3'}))

    def test_changed_evidence_cannot_drop_a_world_or_affected_renderer(self):
        with tempfile.TemporaryDirectory() as temporary, patch.object(acceptance, 'fingerprint', return_value='same'):
            logs = Path(temporary)
            self._populate_valid_logs(logs, 'same')
            affected = {'26.1.2', '26.4', '26.4.1'}
            evidence = acceptance.record(ROOT, logs, extended=affected)
            expected = set(acceptance.required_rows(ROOT, baseline=True))
            expected.update(row for row in acceptance.required_rows(ROOT) if row[0] in affected)
            self.assertEqual(expected, {(r['minecraft'], r['backend'], r['set']) for r in evidence['rows']})
            for index in range(len(evidence['rows'])):
                bad = copy.deepcopy(evidence)
                bad['rows'].pop(index)
                with self.assertRaises(ValueError):
                    acceptance.verify(ROOT, bad, extended=affected)
            with self.assertRaises(ValueError):
                acceptance.verify(ROOT, acceptance.record(ROOT, logs, baseline=True), extended=affected)

    def test_release_checks_both_graphics_apis_and_rejects_incomplete_evidence(self):
        with tempfile.TemporaryDirectory() as temporary, patch.object(acceptance, 'fingerprint', return_value='same'):
            logs = Path(temporary)
            self._populate_valid_logs(logs, 'same')
            evidence = acceptance.record(ROOT, logs, release=True)
            expected = []
            for mc in acceptance.versions(ROOT):
                expected.append((mc, 'OPENGL', 'baseline'))
                expected.append((mc, 'VULKANMOD', 'C-vulkanmod') if mc in ('1.21.11', '26.1.2')
                                else (mc, 'VULKAN', 'baseline'))
            self.assertEqual(expected, [(r['minecraft'], r['backend'], r['set']) for r in evidence['rows']])
            for index in range(len(expected)):
                bad = copy.deepcopy(evidence)
                bad['rows'].pop(index)
                with self.assertRaises(ValueError):
                    acceptance.verify(ROOT, bad, release=True)
            with self.assertRaises(ValueError):
                acceptance.verify(ROOT, evidence)  # Full matrix still requires the other mod combinations.
            with self.assertRaises(ValueError):
                acceptance.verify(ROOT, acceptance.record(ROOT, logs, baseline=True), release=True)

    def test_release_rejects_missing_backend_and_incompatible_pins(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / 'gradle').mkdir()
            (root / 'tools/matrix').mkdir(parents=True)
            versions = root / 'gradle/minecraft-versions.json'
            pins = root / 'tools/matrix/pins-26.2.json'
            for backends, allowed in [(['OPENGL'], ['OPENGL']), (['OPENGL', 'VULKAN'], ['OPENGL'])]:
                versions.write_text(json.dumps({'26.2': {'backends': backends}}))
                pins.write_text(json.dumps({'minecraft': '26.2', 'sets': {'baseline': []},
                                            'set_backends': {'baseline': allowed}}))
                with self.assertRaises(ValueError):
                    list(acceptance.required_rows(root, release=True))

    def test_release_baseline_requires_one_healthy_world_on_each_version(self):
        with tempfile.TemporaryDirectory() as temporary, patch.object(acceptance, 'fingerprint', return_value='same'):
            logs = Path(temporary)
            self._populate_valid_logs(logs, 'same')
            evidence = acceptance.record(ROOT, logs, baseline=True)
            self.assertEqual([(mc, 'OPENGL', 'baseline') for mc in acceptance.versions(ROOT)],
                             [(row['minecraft'], row['backend'], row['set']) for row in evidence['rows']])
            with self.assertRaises(ValueError):
                acceptance.verify(ROOT, evidence)  # Full matrix remains opt-in and strict.
            for change in ('missing', 'duplicate', 'backend', 'set', 'health', 'budget', 'stale'):
                bad = copy.deepcopy(evidence)
                rows = bad['rows']
                if change == 'missing': rows.pop()
                elif change == 'duplicate': rows[-1] = rows[0]
                elif change == 'backend': rows[-1]['backend'] = 'VULKAN'
                elif change == 'set': rows[-1]['set'] = 'A-performance-stack'
                elif change == 'health': rows[-1]['healthy'] = False
                elif change == 'budget': rows[-1]['runs'][2]['mean'] = .26
                else: bad['sourceInputsSha256'] = 'old'
                with self.subTest(change=change), self.assertRaises(ValueError):
                    acceptance.verify(ROOT, bad, baseline=True)

    def _make_fake_log(self, mixins, renderer, vulkanmod=False):
        lines = []
        if vulkanmod:
            lines.append('\t- vulkanmod 0.6.8+26.1.2')
        lines.append(f'Renderer: {renderer} | Device: TestGPU')
        lines.append(f'All {mixins} Aurora mixins applied.')
        for i in range(1, 7):
            lines.append(f'[diagnostics] run {i} of 6')
            lines.append('Aurora CPU per frame: 0.050 ms mean, 0.045 ms median, 0.100 ms p95')
            lines.append('fills per frame: 10.0')
            lines.append('glass captures per frame: 0.0')
            lines.append('- overhead budget: within budget')
        return '\n'.join(lines) + '\n'

    def _populate_valid_logs(self, logs_dir, fp):
        for mc, backend, name in acceptance.required_rows(ROOT):
            row_dir = logs_dir / mc / backend
            row_dir.mkdir(parents=True, exist_ok=True)
            manifest = json.loads((ROOT / f'adapters/{acceptance.versions(ROOT)[mc]["adapter"]}/src/client/resources/aurora.mixins.json').read_text())
            count = len(manifest['client'])
            renderer = 'OpenGL' if backend == 'OPENGL' else (
                'not OpenGL (Vulkan or other)' if backend == 'VULKANMOD' else 'Vulkan'
            )
            is_vm = backend == 'VULKANMOD'
            log_path = row_dir / f'{name}-latest.log'
            log_bytes = self._make_fake_log(count, renderer, vulkanmod=is_vm).encode('utf-8')
            log_path.write_bytes(log_bytes)
            result = dict(
                minecraft=mc,
                set=name,
                requestedBackend=backend,
                backend=backend,
                observedRenderer=renderer,
                vulkanModLoaded=is_vm,
                logFile=log_path.name,
                logSha256=hashlib.sha256(log_bytes).hexdigest(),
                outcome='6 reports logged; closed normally',
                exitCode=0,
                sourceInputsSha256=fp,
            )
            (row_dir / f'{name}-result.json').write_text(json.dumps(result), encoding='utf-8')

    def test_record_validates_metadata_log_binding_and_vulkanmod_identity(self):
        fp = 'f' * 64
        with tempfile.TemporaryDirectory() as temporary:
            logs_dir = Path(temporary)
            self._populate_valid_logs(logs_dir, fp)
            with patch.object(acceptance, 'fingerprint', return_value=fp):
                evidence = acceptance.record(ROOT, logs_dir)
                self.assertEqual(len(list(acceptance.required_rows(ROOT))), len(evidence['rows']))

            # Negative case 1: swapped Minecraft version in result.json
            with tempfile.TemporaryDirectory() as d:
                p = Path(d)
                self._populate_valid_logs(p, fp)
                res_path = p / '26.1.2/OPENGL/baseline-result.json'
                res = json.loads(res_path.read_text(encoding='utf-8'))
                res['minecraft'] = '26.2'
                res_path.write_text(json.dumps(res), encoding='utf-8')
                with patch.object(acceptance, 'fingerprint', return_value=fp), self.assertRaises(ValueError):
                    acceptance.record(ROOT, p)

            # Negative case 2: swapped set name in result.json
            with tempfile.TemporaryDirectory() as d:
                p = Path(d)
                self._populate_valid_logs(p, fp)
                res_path = p / '26.3/VULKAN/baseline-result.json'
                res = json.loads(res_path.read_text(encoding='utf-8'))
                res['set'] = 'A-performance-stack'
                res_path.write_text(json.dumps(res), encoding='utf-8')
                with patch.object(acceptance, 'fingerprint', return_value=fp), self.assertRaises(ValueError):
                    acceptance.record(ROOT, p)

            # Negative case 3: stale/modified log no longer matches result.json logSha256
            with tempfile.TemporaryDirectory() as d:
                p = Path(d)
                self._populate_valid_logs(p, fp)
                log_path = p / '26.3/OPENGL/baseline-latest.log'
                log_path.write_text(log_path.read_text(encoding='utf-8') + '# modified\n', encoding='utf-8')
                with patch.object(acceptance, 'fingerprint', return_value=fp), self.assertRaises(ValueError):
                    acceptance.record(ROOT, p)

            # Negative case 4: native Vulkan log/result supplied to a VULKANMOD row
            with tempfile.TemporaryDirectory() as d:
                p = Path(d)
                self._populate_valid_logs(p, fp)
                manifest = json.loads((ROOT / 'adapters/minecraft-26.1/src/client/resources/aurora.mixins.json').read_text())
                log_path = p / '26.1.2/VULKANMOD/C-vulkanmod-latest.log'
                native_vulkan_log = self._make_fake_log(len(manifest['client']), 'Vulkan', vulkanmod=False).encode('utf-8')
                log_path.write_bytes(native_vulkan_log)
                res_path = p / '26.1.2/VULKANMOD/C-vulkanmod-result.json'
                res = json.loads(res_path.read_text(encoding='utf-8'))
                res['vulkanModLoaded'] = False
                res['logSha256'] = hashlib.sha256(native_vulkan_log).hexdigest()
                res_path.write_text(json.dumps(res), encoding='utf-8')
                with patch.object(acceptance, 'fingerprint', return_value=fp), self.assertRaises(ValueError):
                    acceptance.record(ROOT, p)


if __name__ == '__main__':
    unittest.main()
