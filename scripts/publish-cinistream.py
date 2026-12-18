#!/usr/bin/env python3
"""Publish and check the two signed CineStream previews. See docs/PREVIEW_RELEASES.md."""

import argparse
import getpass
import hashlib
from http.client import HTTPException
import json
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
import warnings


PROJECT = 'ajithvnr2001/cinistream'
WEB = 'https://github.com/' + PROJECT
ORIGIN = WEB + '.git'
HERE = Path(__file__).resolve().parent
REPO = Path('/root/cinistream') if Path('/root/cinistream/.git').exists() else Path.cwd()
GH = shutil.which('gh') or str(Path.home() / '.local/bin/gh')
# CI commit, annotated tag object, tested app commit and SHA-256 of the release manifest.
VERSIONS = {
    54: ('f781bef8ee7d59c6832638cb232eb62f5bd77bdc',
         'e41b818bbc6b7185148fac5656e6b021b0e84978',
         '9cb68ea6ba4f3f9579852c98680371f30eaf38b8',
         '4a728a155bf667406e03ce491a530b688eef1fb62786fefd8004a33b724a903d'),
    55: ('aeee34a2ca6821cb71de802479d8bc7eb9f143d0',
         '5c77f066c4b770dea9b527f8c4078c5b7dae3468',
         'e1d7f2ca7e68e1a27fb3f935e0992469ec448838',
         '041b0e9164293deb5a5d8714d69c3504c5a5806567f8127b21f79d7b416898b2'),
}
DELIVERY_FILES = {'.gitattributes', 'README.md', 'docs/PREVIEW_RELEASES.md', 'docs/RELEASE.md',
                  'scripts/publish-cinistream.py', 'scripts/test_publish_cinistream.py'}
START = '<!-- cinistream-downloads -->'
END = '<!-- /cinistream-downloads -->'


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def prompt_token():
    require(sys.stdin.isatty(), 'Open an interactive terminal to use --prompt.')
    try:
        with warnings.catch_warnings():
            # Abort rather than letting getpass fall back to visible input.
            warnings.simplefilter('error', getpass.GetPassWarning)
            value = getpass.getpass(f'New fine-grained GitHub token for {PROJECT} (hidden): ').strip()
    except (EOFError, KeyboardInterrupt, getpass.GetPassWarning):
        raise SystemExit('Hidden token entry cancelled or unavailable.') from None
    require(value.startswith('github_pat_') and not any(c.isspace() for c in value),
            'Use a fresh fine-grained token for ' + PROJECT + '.')
    return value


def output(*args):
    return subprocess.check_output(args, cwd=REPO, text=True, encoding='utf-8').strip()


def api(path='', *args):
    endpoint = 'repos/' + PROJECT + ('/' + path if path else '')
    return json.loads(output(GH, 'api', '--hostname', 'github.com', endpoint, *args))


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def apk_name(n):
    return f'cinistream-v{n}-preview.apk'


def download(n, name):
    return f'{WEB}/releases/download/v1.{n}/{name}'


def manifest(n, raw):
    checksum = VERSIONS[n][3]
    require(hashlib.sha256(raw).hexdigest() == checksum, f'v1.{n} manifest differs')
    files = {name: sha for sha, name in
             (line.split('  ', 1) for line in raw.decode('utf-8').splitlines())}
    require(apk_name(n) in files and len(files) == 6, f'Incomplete v1.{n} manifest')
    files['SHA256SUMS.txt'] = checksum
    return files


def parse_refs(rows):
    return {ref: sha for sha, ref in (line.split() for line in rows.splitlines())}


def validate(root):
    require(output('git', 'remote', 'get-url', '--push', '--all', 'origin') == ORIGIN,
            'Expected the CineStream HTTPS origin. Use --repo to select your checkout.')
    # The kit freezes the exact documentation/publisher commits. The APKs are from the tags.
    bundle = root / 'cinistream-github.bundle'
    require(bundle.is_file(), 'Missing cinistream-github.bundle. Use --assets for the release kit.')
    output('git', 'bundle', 'verify', str(bundle))
    refs = parse_refs(output('git', 'bundle', 'list-heads', str(bundle)))
    allowed = {f'refs/{kind}/v1.{n}' for n in VERSIONS for kind in ('heads/release', 'tags')}
    require(set(refs) == allowed, 'Expected exactly two release branches and two tags in the kit.')
    for ref, sha in refs.items():
        require(output('git', 'rev-parse', '--verify', ref) == sha, f'Import the kit ref: {ref}')

    assets = {}
    for n, (ci, tag, source, _) in VERSIONS.items():
        version = f'v1.{n}'
        head = refs['refs/heads/release/' + version]
        require(refs['refs/tags/' + version] == tag and
                output('git', 'rev-parse', tag + '^{commit}') == source, 'Unexpected tag: ' + version)
        require(output('git', 'diff', '--name-only', source, ci) == '.github/workflows/android.yml',
                'Expected the tested CI change for ' + version)
        parents = [ci] if n == 54 else [ci, refs['refs/heads/release/v1.54']]
        require(output('git', 'show', '-s', '--format=%P', head).split() == parents,
                'Unexpected release history: ' + version)
        changed = output('git', 'diff', '--no-renames', '--name-only', ci, head).splitlines()
        require(set(changed) == DELIVERY_FILES, 'Unexpected release changes: ' + version)
        require(output('git', 'show', head + ':scripts/publish-cinistream.py') ==
                Path(__file__).read_text(encoding='utf-8').strip(), 'Publisher differs from ' + version)
        folder = root / f'cinistream-v{n}'
        files = manifest(n, (folder / 'SHA256SUMS.txt').read_bytes())
        for name, checksum in files.items():
            path = folder / name
            require(path.is_file() and not path.is_symlink() and digest(path) == checksum,
                    f'Missing file or checksum mismatch: {path}')
        assets[n] = files
    print('Verified both branches, both annotated tags and all 14 release files.', flush=True)
    return refs, assets


def push(refs):
    helper = '!' + shlex.quote(GH) + ' auth git-credential'
    subprocess.run(['git', '-c', 'credential.helper=', '-c', 'credential.helper=' + helper,
                    'push', '--atomic', 'origin', *(f'{sha}:{ref}' for ref, sha in refs.items())],
                   cwd=REPO, check=True)
    actual = parse_refs(output('git', 'ls-remote', '--refs', ORIGIN, *refs))
    require(actual == refs, 'GitHub did not return the expected branch and tag objects.')
    print('Verified both branches and annotated tags on GitHub.', flush=True)


def verify_ci(n, head):
    deadline = time.monotonic() + 50 * 60
    run_url = None
    while time.monotonic() < deadline:
        runs = api(f'actions/runs?head_sha={head}&event=push&per_page=30')['workflow_runs']
        current = next((r for r in runs if r['head_branch'] == f'release/v1.{n}' and
                        r['head_sha'] == head and r['path'] == '.github/workflows/android.yml'), None)
        if current:
            if current['html_url'] != run_url:
                run_url = current['html_url']
                print(f'Android verification 1.{n}: {run_url}', flush=True)
            if current['status'] == 'completed':
                require(current['conclusion'] == 'success', 'Android verification failed: ' + run_url)
                return
        time.sleep(15)
    raise SystemExit(f'No completed Android verification for 1.{n}. Run again after CI finishes.')


def release_notes(n, head, files, existing):
    tag = f'v1.{n}'
    if existing is None:
        existing = output('git', 'show', f'{tag}:docs/RELEASE-{tag}.md')
        existing = existing.replace('](RELEASE.md)', f']({WEB}/blob/{head}/docs/RELEASE.md)')
    body = existing.replace('\r\n', '\n').strip()
    if START in body or END in body:
        require(body.count(START) == body.count(END) == 1 and body.index(START) < body.index(END),
                'Inspect the existing download section for ' + tag)
        body = (body.split(START)[0] + body.split(END)[1]).strip()
    name = apk_name(n)
    other, = set(VERSIONS) - {n}
    return f'''{START}
## [Download CineStream 1.{n} Preview APK]({download(n, name)})

Signed for Android phones and Android TV (Android 7+). Install **{name}**.
1.55 upgrades the matching 1.54 Preview. Both install separately from the original app.
The unsigned APK is for maintainers and needs signing.

**[Also download 1.{other} Preview APK]({download(other, apk_name(other))})** · [All checksums]({download(n, 'SHA256SUMS.txt')}) · [Playback evidence]({download(n, f'QA-v{n}.zip')})

[Installation, testing and publishing guide]({WEB}/blob/{head}/docs/PREVIEW_RELEASES.md) · [Complete source and docs (ZIP)]({WEB}/archive/{head}.zip) · [Tested app source]({WEB}/tree/{tag})

APK SHA-256: `{files[name]}`
{END}

{body}'''.strip()


def missing_assets(n, release, files, folder=None):
    require(release['tag_name'] == f'v1.{n}' and release['prerelease'] and
            release['name'] == f'CineStream 1.{n} Preview', f'Unexpected release metadata for 1.{n}')
    missing = dict(files)
    for asset in release['assets']:
        name = asset['name']
        require(name in missing, f'Unexpected or duplicate remote asset: {name}')
        checksum = missing.pop(name)
        require(asset['state'] == 'uploaded' and asset.get('digest') == 'sha256:' + checksum and
                asset['size'] > 0 and (folder is None or asset['size'] == (folder / name).stat().st_size),
                f'GitHub asset verification failed: {name}')
        if not release['draft']:
            require(asset.get('browser_download_url') == download(n, name),
                    f'Unexpected public download URL: {name}')
    return missing


def stage(n, head, files, folder, releases):
    tag = f'v1.{n}'
    matches = [r for r in releases if r['tag_name'] == tag]
    require(len(matches) <= 1, 'Multiple releases found for ' + tag)
    release = matches[0] if matches else None
    notes = release_notes(n, head, files, release.get('body') if release else None)
    if not release:
        release = api('releases', '-X', 'POST', '-f', 'tag_name=' + tag,
                      '-f', f'name=CineStream 1.{n} Preview', '-f', 'body=' + notes,
                      '-F', 'draft=true', '-F', 'prerelease=true')
    missing = missing_assets(n, release, files, folder)
    if missing:
        require(not release.get('immutable'), f'Cannot add files to immutable release {tag}')
        labels = {apk_name(n): ' (signed, install on Android)',
                  f'cinistream-v{n}-unsigned.apk': ' (maintainers, requires signing)'}
        uploads = [str(folder / name) + ('#' + name + labels[name] if name in labels else '')
                   for name in missing]
        subprocess.run([GH, 'release', 'upload', tag, '--repo', PROJECT, *uploads], cwd=REPO, check=True)
        release = api('releases/' + str(release['id']))
        require(not missing_assets(n, release, files, folder), 'Incomplete upload for ' + tag)
    return release, notes


def publish(n, files, release, notes):
    tag = f'v1.{n}'
    changed = (release.get('body') or '').replace('\r\n', '\n').strip() != notes
    if release['draft'] or changed:
        fields = ['-f', 'body=' + notes] if changed else []
        if release['draft']:
            fields.extend(['-F', 'draft=false', '-F', 'prerelease=true'])
        api('releases/' + str(release['id']), '-X', 'PATCH', *fields)
    live = api('releases/tags/' + tag)
    require(live['id'] == release['id'] and not live['draft'] and not missing_assets(n, live, files),
            'Incomplete release: ' + tag)
    require(all(download(v, apk_name(v)) in (live.get('body') or '') for v in VERSIONS),
            'Missing APK link in ' + tag)
    print('Published and verified:', live['html_url'], flush=True)


def public_bytes(url, limit):
    # Deliberately use an anonymous browser request, not the authenticated API client.
    try:
        with urlopen(Request(url, headers={'User-Agent': 'CineStream-download-check'}), timeout=90) as r:
            require(r.status == 200 and r.geturl().startswith('https://'), 'Invalid response: ' + url)
            data = r.read(limit + 1)
    except HTTPError as exc:
        raise SystemExit(f'Public download returned HTTP {exc.code}: {url}') from None
    except (URLError, OSError, HTTPException):
        raise SystemExit('Public download interrupted. Retry with --verify: ' + url) from None
    require(len(data) <= limit, 'Oversized response: ' + url)
    return data


def verify_downloads():
    for n in VERSIONS:
        endpoint = f'https://api.github.com/repos/{PROJECT}/releases/tags/v1.{n}'
        live = json.loads(public_bytes(endpoint, 1024 * 1024))
        files = manifest(n, public_bytes(download(n, 'SHA256SUMS.txt'), 4096))
        require(not live['draft'] and not missing_assets(n, live, files), f'Incomplete public v1.{n}')
        name = apk_name(n)
        size = next(a['size'] for a in live['assets'] if a['name'] == name)
        url = download(n, name)
        data = public_bytes(url, min(size, 32 * 1024 * 1024))
        require(len(data) == size and hashlib.sha256(data).hexdigest() == files[name],
                f'Public APK checksum mismatch: {name}')
        print(f'Verified public APK ({size:,} bytes): {url}', flush=True)


def main():
    global REPO
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--check', action='store_true', help='verify local inputs only, offline')
    mode.add_argument('--verify', action='store_true', help='check public assets and download both APKs anonymously')
    mode.add_argument('--prompt', action='store_true', help='publish using a hidden fine-grained token prompt')
    parser.add_argument('--assets', type=Path, default=HERE, help='release kit folder (default: beside this script)')
    parser.add_argument('--repo', type=Path, default=REPO, help='local Git checkout')
    args = parser.parse_args()
    if args.verify:
        verify_downloads()
        return
    REPO = args.repo.resolve()
    root = args.assets.resolve()
    refs, assets = validate(root)
    if args.check:
        return
    require(Path(GH).is_file(), 'Install the GitHub CLI (gh) first.')
    os.environ.update(GH_HOST='github.com', GH_PROMPT_DISABLED='1', GIT_TERMINAL_PROMPT='0')
    os.environ.pop('GH_DEBUG', None)
    if args.prompt:
        os.environ['GH_TOKEN'] = prompt_token()
    require(api().get('permissions', {}).get('push'), 'GitHub write access is required.')
    push(refs)
    heads = {n: refs[f'refs/heads/release/v1.{n}'] for n in VERSIONS}
    for n, head in heads.items():
        verify_ci(n, head)
    releases = api('releases?per_page=100')
    staged = {n: stage(n, head, assets[n], root / f'cinistream-v{n}', releases)
              for n, head in heads.items()}
    for n in VERSIONS:
        publish(n, assets[n], *staged[n])
    verify_downloads()


if __name__ == '__main__':
    try:
        main()
    except subprocess.CalledProcessError as exc:
        raise SystemExit(exc.returncode)
    except (OSError, json.JSONDecodeError) as exc:
        raise SystemExit(str(exc))
