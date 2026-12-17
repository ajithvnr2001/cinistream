"""Check local Android build outputs and write a Markdown summary for CI or release notes."""
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET
from zipfile import ZipFile


BUILD = Path(__file__).resolve().parents[1] / 'app' / 'build'
PACKAGE = 'com.aistudio.cinestream.vqxkpm'
OPT_IN = {
    'com.example.S3StorageIntegrationTest.liveTigrisSmokeTest_whenEnvVarsProvided',
    'com.example.YouTubePlaylistIntegrationTest.liveSmokeTest_whenEnvVarsProvided',
}


def apk(variant, suffix=''):
    folder = BUILD / 'outputs' / 'apk' / variant
    metadata = json.loads((folder / 'output-metadata.json').read_text())
    if metadata['applicationId'] != PACKAGE + suffix:
        raise SystemExit(f'Unexpected package for {variant}')
    item, = metadata['elements']
    path = folder / item['outputFile']
    with ZipFile(path) as archive:
        archive.getinfo('assets/offline-demo.mp4')
        for abi in ('arm64-v8a', 'armeabi-v7a', 'x86_64'):
            archive.getinfo(f'lib/{abi}/libmedia3ext.so')
    version = item['versionName'], item['versionCode']
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    print(f"- `{path.name}`: {version[0]} ({version[1]}), {path.stat().st_size:,} bytes, SHA-256 `{digest}`")
    return version


def tests():
    reports = (BUILD / 'test-results' / 'testDebugUnitTest').glob('TEST-*.xml')
    suites = [ET.parse(report).getroot() for report in reports]
    cases = [case for suite in suites for case in suite.findall('testcase')]
    skipped = [f"{case.get('classname')}.{case.get('name')}" for case in cases if case.find('skipped') is not None]
    failed = sum(case.find('failure') is not None or case.find('error') is not None for case in cases)
    print(f'- Tests: {len(cases)} in {len(suites)} suites, {len(cases)-len(skipped)-failed} passed, '
          f'{len(skipped)} skipped, {failed} failed.')
    for name in sorted(skipped):
        print(f'  - Skipped: `{name}`')
    if not cases or failed or set(skipped) - OPT_IN:
        raise SystemExit('Missing test results, failure or unexpected skip')


def lint(variant):
    report = BUILD / 'reports' / f'lint-results-{variant}.xml'
    issues = ET.parse(report).findall('issue')
    errors = sum(issue.get('severity') in ('Error', 'Fatal') for issue in issues)
    warnings = sum(issue.get('severity') == 'Warning' for issue in issues)
    print(f'- Lint {variant}: {errors} errors, {warnings} warnings.')
    if errors:
        raise SystemExit('Lint failed')


if __name__ == '__main__':
    print('## CineStream build results\n')
    version, code = apk('sideload')
    if apk('preview', '.preview') != (version + '-preview', code):
        raise SystemExit('Version mismatch between Preview and Sideload')
    tests()
    for variant in ('debug', 'preview', 'sideload'):
        lint(variant)
