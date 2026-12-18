#!/usr/bin/env python3
"""Publish CineStream 1.58 and refresh the 1.54–1.57 download pages. See docs/PREVIEW_RELEASES.md."""

import argparse
import getpass
import hashlib
from http.client import HTTPException
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
from typing import NamedTuple
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
import warnings


PROJECT = 'ajithvnr2001/cinistream'
WEB = 'https://github.com/' + PROJECT
ORIGIN = WEB + '.git'
HERE = Path(__file__).resolve().parent
REPO = None  # Private, temporary bare repository. Never modify the user's checkout.
GH = shutil.which('gh') or str(Path.home() / '.local/bin/gh')
BASE = 'b96453bae38beb9ce23f688570a8f2e7797752f4'
SUMS = 'SHA256SUMS.txt'
CURRENT = 58
EXAMPLE = 'eg-playlist-v5.json'
EXAMPLE_SHA = '4401625b3ade7bac2f9a6185ca5c809ecafe334d17a450145359e3c0493a4b09'
PREVIEWS = {
    56: '8d47b2f07633ac9381b18abf123142e99defb4c7fc1fe3457f408185265ef4c7',
    57: 'c47ca8e35eea95d0252f84337971fa0279c5bf5ab1d8c26eb51b8315ae5537b7',
    58: 'fac68c156d6c5527c83d094f8e19208a63084b94fb9061f27eab8c62e16889ff',
}
SCRIPTS = {
    56: '77ec6746dc302a88c4b5094309b211a02b1cb12c724129c9fa8f11b5c43aaf65',
    57: 'c3af0e3497a63afd52b4a824b93a17d0b4a7eed9084395cc0241e9a5328ab56a',
}
OLD_BUNDLE = 'f28a81cfb08c7c4cc70b9d8629d680cf5f50e2cdaae79149dd1c76fa93555a20'
OLD_SCRIPT = 'e0ff97607f085bf0040883e733bc686b8c20a7d0c0b0ee225f48f35bdbfa4eea'
CI_HEADS = {54: 'f781bef8ee7d59c6832638cb232eb62f5bd77bdc', 55: 'aeee34a2ca6821cb71de802479d8bc7eb9f143d0'}


class Target(NamedTuple):
    head: str       # branch commit to push and check on Actions
    tag: str        # annotated tag object (not the commit)
    source: str     # tested app commit
    manifest: str   # SHA-256 of SHA256SUMS.txt


PREVIOUS = {
    54: Target('aa25ff4974f1aa75829bd69697dfebd1be96300e',
               'e41b818bbc6b7185148fac5656e6b021b0e84978',
               '9cb68ea6ba4f3f9579852c98680371f30eaf38b8',
               '4a728a155bf667406e03ce491a530b688eef1fb62786fefd8004a33b724a903d'),
    55: Target('391ad5712afc477c78f1385bf13b300ec232deec',
               '5c77f066c4b770dea9b527f8c4078c5b7dae3468',
               'e1d7f2ca7e68e1a27fb3f935e0992469ec448838',
               '041b0e9164293deb5a5d8714d69c3504c5a5806567f8127b21f79d7b416898b2'),
    56: Target('03c61887297e8feeba85adaf816f67bdfb282f68',
               'dd458aa3917d89beae9d6ececbb5e94bfa72cb68',
               '03c61887297e8feeba85adaf816f67bdfb282f68',
               'c8027e258f3d014a198cbdf8eee4f018b7850b951b7300adf912d26869b506b8'),
    57: Target('3f1de4976f7ac2300231c8fe4f464481d4f8a2a5',
               '2f52eb9bcaec09591116326d65b4b9e174c92612',
               '3f1de4976f7ac2300231c8fe4f464481d4f8a2a5',
               '02063a6de2072ca0eaec0868857b7333e7f248efe47b4b96ed2a2acb8c62a5e6'),
}
VERSIONS = (*PREVIOUS, CURRENT)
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


def output(*args, cwd=None):
    return subprocess.check_output(args, cwd=cwd or REPO, text=True, encoding='utf-8').strip()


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


def source_name(n):
    return f'cinistream-v{n}-source-docs.zip'


def download(n, name):
    return f'{WEB}/releases/download/v1.{n}/{name}'


def read_targets(root):
    # These IDs can only be recorded after the reviewed source has been tagged.
    path = root / f'v1.{CURRENT}.json'
    require(path.is_file() and not path.is_symlink(), f'Missing {path.name}. Use the complete kit or --assets.')
    lock = json.loads(path.read_bytes())
    lengths = {'commit': 40, 'tag': 40, 'manifest': 64}
    require(isinstance(lock, dict) and set(lock) == set(lengths) and
            all(isinstance(lock[k], str) and re.fullmatch('[0-9a-f]{%d}' % size, lock[k])
                for k, size in lengths.items()) and lock['commit'] != lock['tag'], f'Invalid {path.name}.')
    return {**PREVIOUS, CURRENT: Target(lock['commit'], lock['tag'], lock['commit'], lock['manifest'])}


def manifest(n, raw, checksum):
    require(hashlib.sha256(raw).hexdigest() == checksum, f'v1.{n} manifest differs')
    expected = {apk_name(n), f'cinistream-v{n}-unsigned.apk', f'QA-v{n}.zip', f'RELEASE-v{n}.md',
                f'cinistream-v{n}.bundle', f'cinistream-v{n}.patch'}
    if n >= 56:
        expected.add(source_name(n))
    if n == 58:
        expected.add(EXAMPLE)
    rows = raw.decode('utf-8').splitlines()
    files = {name: sha for sha, _, name in (line.partition('  ') for line in rows)}
    require(len(rows) == len(expected) and set(files) == expected and
            all(re.fullmatch('[0-9a-f]{64}', sha) for sha in files.values()), f'Unexpected v1.{n} assets.')
    if n in PREVIEWS:
        require(files[apk_name(n)] == PREVIEWS[n], f'The 1.{n} signed Preview differs from the tested APK.')
    if n == 58:
        require(files[EXAMPLE] == EXAMPLE_SHA, 'Expected the reviewed public v5 example.')
    files[SUMS] = checksum
    return files


def parse_refs(rows):
    return {ref: sha for sha, ref in (line.split() for line in rows.splitlines())}


def refs(targets):
    return {ref: sha for n, t in targets.items() for ref, sha in (
        (f'refs/heads/release/v1.{n}', t.head), (f'refs/tags/v1.{n}', t.tag))}


def validate_files(root, targets):
    bundle = root / 'cinistream-github.bundle'
    require(bundle.is_file() and not bundle.is_symlink() and digest(bundle) == OLD_BUNDLE,
            'Missing or changed cinistream-github.bundle. Use the complete kit.')
    assets = {}
    for n, target in targets.items():
        folder = root / f'cinistream-v{n}'
        require(folder.is_dir() and not folder.is_symlink(), f'Missing or invalid folder: {folder}')
        require((folder / SUMS).is_file() and not (folder / SUMS).is_symlink(),
                f'Missing or invalid manifest: {folder / SUMS}')
        files = manifest(n, (folder / SUMS).read_bytes(), target.manifest)
        for name, checksum in files.items():
            path = folder / name
            require(path.is_file() and not path.is_symlink() and digest(path) == checksum,
                    f'Missing file or checksum mismatch: {path}')
        assets[n] = files
    return assets


def import_bundle(path, expected):
    output('git', 'bundle', 'verify', str(path))
    require(parse_refs(output('git', 'bundle', 'list-heads', str(path))) == expected,
            'Unexpected release objects in ' + path.name)
    output('git', 'fetch', '--quiet', '--atomic', '--no-tags', str(path), *(f'{r}:{r}' for r in expected))


def prepare(root, checkout, targets):
    # Work only in the temporary bare repository. A main-only clone is enough.
    require((checkout / '.git').exists(), 'Use --repo with a full CineStream checkout containing main.')
    require(output('git', 'remote', 'get-url', '--push', '--all', 'origin', cwd=checkout) == ORIGIN,
            'Expected the CineStream HTTPS origin. Check --repo.')
    require(output('git', 'rev-parse', '--is-shallow-repository', cwd=checkout) == 'false' and
            output('git', 'branch', '--list', 'main', '--format=%(refname)', cwd=checkout) == 'refs/heads/main',
            'Use a non-shallow checkout with a local main branch. See docs/PREVIEW_RELEASES.md.')
    expected = refs(targets)
    local = parse_refs(output('git', 'for-each-ref', '--format=%(objectname) %(refname)', *expected, cwd=checkout))
    for ref, sha in local.items():
        require(expected.get(ref) == sha, f'Local ref differs: {ref}. Use a clean main-only clone.')
    output('git', 'clone', '--quiet', '--bare', '--shared', '--no-tags', '--single-branch', '--branch', 'main',
           str(checkout), '.')
    output('git', 'merge-base', '--is-ancestor', BASE, 'refs/heads/main')
    output('git', 'remote', 'set-url', 'origin', ORIGIN)
    require(output('git', 'remote', 'get-url', '--push', '--all', 'origin') == ORIGIN,
            'Unexpected Git push destination.')
    import_bundle(root / 'cinistream-github.bundle', refs({n: targets[n] for n in (54, 55)}))
    for n in VERSIONS:
        if n >= 56:
            import_bundle(root / f'cinistream-v{n}/cinistream-v{n}.bundle', refs({n: targets[n]}))
    for ref, sha in expected.items():
        require(output('git', 'rev-parse', '--verify', ref) == sha, 'Unexpected kit ref: ' + ref)
    for n, target in targets.items():
        version = f'v1.{n}'
        require(output('git', 'cat-file', '-t', target.tag) == 'tag' and
                output('git', 'rev-parse', target.tag + '^{commit}') == target.source,
                'Unexpected annotated tag: ' + version)
        parents = output('git', 'show', '-s', '--format=%P', target.head).split()
        script = subprocess.check_output(['git', 'show', target.head + ':scripts/publish-cinistream.py'], cwd=REPO)
        if n >= 56:
            require(parents == [PREVIOUS[n - 1].head] and
                    not output('git', 'diff', '--name-only', parents[0], target.head, '--', '.github'),
                    f'Unexpected 1.{n} parent or workflow.')
            if n == CURRENT:
                require(script == Path(__file__).read_bytes(), f'Use publish-cinistream.py from the 1.{n} kit.')
                example = subprocess.check_output(['git', 'show', target.head + ':' + EXAMPLE], cwd=REPO)
                require(hashlib.sha256(example).hexdigest() == EXAMPLE_SHA, 'The tagged v5 example differs.')
            else:
                require(hashlib.sha256(script).hexdigest() == SCRIPTS[n], f'Unexpected historical 1.{n} script.')
        else:
            ci = CI_HEADS[n]
            require(output('git', 'diff', '--name-only', target.source, ci) == '.github/workflows/android.yml',
                    'Expected the tested CI change for ' + version)
            require(parents == ([ci] if n == 54 else [ci, PREVIOUS[54].head]), 'Unexpected history: ' + version)
            changed = output('git', 'diff', '--no-renames', '--name-only', ci, target.head).splitlines()
            require(set(changed) == DELIVERY_FILES and hashlib.sha256(script).hexdigest() == OLD_SCRIPT,
                    'Unexpected delivery files: ' + version)
    print('Verified 5 branches, 5 annotated tags and all 39 release files. 1.58:', targets[CURRENT].head, flush=True)


def remote_refs(expected):
    return parse_refs(output('git', '-c', 'credential.helper=', 'ls-remote', '--refs', ORIGIN, *expected))


def confirm_refs(expected):
    require(remote_refs(expected) == expected, 'Remote release refs changed. Review before continuing.')


def push(expected):
    current = remote_refs(expected)
    # All eight historical refs are already public. Only create the reviewed new pair.
    additions = {}
    for ref, sha in expected.items():
        if ref.endswith(f'/v1.{CURRENT}') and ref not in current:
            additions[ref] = sha
        else:
            require(current.get(ref) == sha, 'Unexpected or missing remote ref: ' + ref)
    if additions:
        print('Pushing the reviewed 1.58 refs atomically…', flush=True)
        helper = '!' + shlex.quote(GH) + ' auth git-credential'
        subprocess.run(['git', '-c', 'credential.helper=', '-c', 'credential.helper=' + helper,
                        'push', '--atomic', '--no-follow-tags', 'origin',
                        *(f'{sha}:{ref}' for ref, sha in additions.items())], cwd=REPO, check=True)
        confirm_refs(expected)
    print('Verified all 5 remote branches and annotated tags.', flush=True)


def matching_run(runs, n, head):
    return next((r for r in runs if r['head_branch'] == f'release/v1.{n}' and r['head_sha'] == head
                 and r['event'] == 'push' and r['path'] == '.github/workflows/android.yml'), None)


def android_run(get, n, head):
    runs = get(f'actions/runs?head_sha={head}&event=push&per_page=30')['workflow_runs']
    return matching_run(runs, n, head)


def verify_ci(targets):
    deadline = time.monotonic() + 50 * 60
    seen = {}
    remaining = dict(targets)
    print('Checking five Android verification push runs (up to 50 minutes)…', flush=True)
    while time.monotonic() < deadline:
        pending = []
        for n, target in list(remaining.items()):
            run = android_run(api, n, target.head)
            if run and run['html_url'] != seen.get(n):
                seen[n] = run['html_url']
                print(f'Android verification 1.{n}:', seen[n], flush=True)
            if not run or run['status'] != 'completed':
                pending.append(f'1.{n}')
            else:
                require(run['conclusion'] == 'success', 'Android verification failed: ' + run['html_url'])
                del remaining[n]
        if not pending:
            return
        time.sleep(15)
    raise SystemExit('Android verification still pending: ' + ', '.join(pending) + '. Rerun after CI finishes.')


def release_notes(n, head, files, existing):
    tag = f'v1.{n}'
    body = (existing or '').replace('\r\n', '\n').strip()
    if (n >= 56 and body) or START in body or END in body:
        require(body.count(START) == body.count(END) == 1 and body.index(START) < body.index(END),
                'Inspect the existing download section for ' + tag)
        body = (body.split(START)[0].rstrip() + '\n\n' + body.split(END)[1].lstrip()).strip()
    name = apk_name(n)
    others = ' · '.join(f'[1.{v} Preview APK]({download(v, apk_name(v))})' for v in reversed(VERSIONS) if v != n)
    # Keep each source link pinned to its own build and link to the current publisher.
    guide = f'{head}/docs/RELEASE-v1.{n}.md' if n == CURRENT else f'v1.{CURRENT}/docs/PREVIEW_RELEASES.md'
    source = download(n, source_name(n)) if n >= 56 else f'{WEB}/archive/{head}.zip'
    feature = {54: 'Playback, recovery and Android TV fixes.',
               55: 'Mix video and audio from two editions of nearly equal length.',
               56: 'Mix either picture with any supported soundtrack, even for different running times. '
                   'Start the full movie as A. If B ends first, A continues. Rewind to restore the mix.\n\n'
                   'All 96 phone and TV emulator combinations passed. In two paused HLS checks on the phone, '
                   'the still preview advanced seven frames less than expected. The playback clock and resumed '
                   'tracks were correct. See the report below for the measurements.',
               57: 'Choose picture, audio and subtitles independently, including when the movies have '
                   'different lengths. Open **Mix editions**, attach B, then choose **Subtitles** to '
                   'select a track from A, a track from B or **Off**. A sets the running time. When '
                   'B ends first, A continues; rewind to restore the mix.',
               58: 'Search titles, films and episodes. Combine filters, jump to a row and return to your results '
                   'on phones and Android TV. **Ep 4** finds the episode; **#692** finds the list position. '
                   'YouTube keeps its own title and controls. Use **Quality** below the video for guidance '
                   'and the quality reported by YouTube. Availability depends on YouTube.\n\n'
                   f'[Public v5 example]({download(n, EXAMPLE)}) · '
                   f'[Playlist guide]({WEB}/blob/{head}/docs/PLAYLIST-v5.md)'}[n]
    return f'''{START}
## [Download CineStream 1.{n} Preview APK]({download(n, name)})

{feature}

Install **{name}** on Android 7+ phones and Android TV. Newer Previews update earlier matching Previews and install beside the original app. The unsigned build is for maintainers.

Other releases: {others}

[All checksums]({download(n, SUMS)}) · [Playback evidence]({download(n, f'QA-v{n}.zip')}) · [Report]({download(n, f'RELEASE-v{n}.md')})

[Installation, testing and publishing guide]({WEB}/blob/{guide}) · [Complete source and docs (ZIP)]({source}) · [Tested app source]({WEB}/tree/{tag})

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


def inspect_release(n, head, files, folder, release):
    if n in PREVIOUS:
        require(release and not release['draft'], f'Expected the existing public v1.{n} prerelease.')
    if not release:
        return {}
    if release['draft']:
        require(release.get('target_commitish') in (head, f'release/v1.{n}') and not release.get('immutable'),
                f'Review the existing 1.{n} draft target.')
    if n >= 56:
        require(START in (release.get('body') or ''), f'Review the existing 1.{n} release description.')
    release_notes(n, head, files, release.get('body'))  # Reject ambiguous managed sections before writing.
    missing = missing_assets(n, release, files, folder)
    require(not missing or release['draft'], f'Incomplete public release v1.{n}. Inspect the missing assets.')
    return missing


def list_releases(get):
    releases = []
    page = 1
    while True:
        batch = get(f'releases?per_page=100&page={page}')
        releases.extend(batch)
        if len(batch) < 100:
            return releases
        page += 1


def inventory(root, targets, assets):
    releases = list_releases(api)
    result = {}
    for n, target in targets.items():
        matches = [r for r in releases if r['tag_name'] == f'v1.{n}']
        require(len(matches) <= 1, f'Multiple releases found for v1.{n}. Inspect drafts.')
        result[n] = matches[0] if matches else None
        inspect_release(n, target.head, assets[n], root / f'cinistream-v{n}', result[n])
    return result


def stage_current(head, files, folder, release):
    n = CURRENT
    tag = f'v1.{n}'
    if not release:
        release = api('releases', '-X', 'POST', '-f', 'tag_name=' + tag, '-f', 'target_commitish=' + head,
                      '-f', f'name=CineStream 1.{n} Preview', '-f', 'body=' + release_notes(n, head, files, None),
                      '-F', 'draft=true', '-F', 'prerelease=true')
        require(release['draft'], f'Expected a new 1.{n} draft.')
    missing = inspect_release(n, head, files, folder, release)
    if missing:
        labels = {apk_name(n): ' (signed, install on Android)',
                  f'cinistream-v{n}-unsigned.apk': ' (maintainers, requires signing)'}
        for name, checksum in missing.items():
            require(digest(folder / name) == checksum, 'Changed since preflight: ' + name)
        uploads = [str(folder / name) + ('#' + name + labels[name] if name in labels else '')
                   for name in missing]
        print(f'Uploading to the 1.{n} draft:', ', '.join(missing), flush=True)
        subprocess.run([GH, 'release', 'upload', tag, '--repo', PROJECT, *uploads], cwd=REPO, check=True)
    return release


def check_public(n, head, files, live):
    require(not live['draft'] and not missing_assets(n, live, files), f'Incomplete public v1.{n}')
    body = (live.get('body') or '').replace('\r\n', '\n').strip()
    require(body == release_notes(n, head, files, body), f'Missing or changed public links for v1.{n}')


def publish(n, head, files, folder, expected, release_id):
    tag = f'v1.{n}'
    path = 'releases/' + str(release_id)
    # Read back uploads, and retain any editorial changes made during CI or upload.
    release = api(path)
    require(release['id'] == release_id and not inspect_release(n, head, files, folder, release),
            'Incomplete upload or release changed: ' + tag)
    notes = release_notes(n, head, files, release.get('body'))
    changed = (release.get('body') or '').replace('\r\n', '\n').strip() != notes
    if release['draft'] or changed:
        confirm_refs(expected)
        fields = ['-f', 'body=' + notes] if changed else []
        if release['draft']:
            fields.extend(['-F', 'draft=false', '-F', 'prerelease=true'])
        api(path, '-X', 'PATCH', *fields)
    live = api('releases/tags/' + tag)
    require(live['id'] == release_id, 'Release ID changed: ' + tag)
    check_public(n, head, files, live)
    print('Published and verified:', live['html_url'], flush=True)


def sync(root, targets, assets):
    project = api()
    require(project.get('full_name') == PROJECT and project.get('permissions', {}).get('push'),
            'GitHub write access is required for ' + PROJECT)
    print('Checking existing GitHub prereleases and uploads…', flush=True)
    inventory(root, targets, assets)  # Check all existing assets and notes before the Git push.
    expected = refs(targets)
    push(expected)
    verify_ci(targets)
    confirm_refs(expected)
    releases = inventory(root, targets, assets)
    releases[CURRENT] = stage_current(targets[CURRENT].head, assets[CURRENT], root / f'cinistream-v{CURRENT}',
                                      releases[CURRENT])
    # Make the new download available before linking it from the older release pages.
    for n in reversed(VERSIONS):
        publish(n, targets[n].head, assets[n], root / f'cinistream-v{n}', expected, releases[n]['id'])


def public_bytes(url, limit):
    # Deliberately use an anonymous browser request, not the authenticated API client.
    try:
        with urlopen(Request(url, headers={'User-Agent': 'CineStream-download-check'}), timeout=90) as r:
            require(r.status == 200 and r.geturl().startswith('https://'), 'Invalid response: ' + url)
            data = r.read(limit + 1)
    except HTTPError as exc:
        if exc.code in (403, 429) and url.startswith('https://api.github.com/'):
            raise SystemExit(f'GitHub API returned HTTP {exc.code}. Check the public release pages and retry '
                             '--verify later. Verification is read-only.') from None
        raise SystemExit(f'Public download returned HTTP {exc.code}: {url}') from None
    except (URLError, OSError, HTTPException):
        raise SystemExit('Public download interrupted. Retry with --verify: ' + url) from None
    require(len(data) <= limit, 'Oversized response: ' + url)
    return data


def verify_downloads(targets):
    def get(path):
        return json.loads(public_bytes(f'https://api.github.com/repos/{PROJECT}/{path}', 4 * 1024 * 1024))

    print('Verifying five releases and downloading signed APKs, source assets and the public v5 example anonymously…', flush=True)
    # Batch public reads; the anonymous API allowance is shared by the outgoing IP.
    objects = {row['ref']: row['object'] for prefix in ('heads/release/v1.', 'tags/v1.')
               for row in get('git/matching-refs/' + prefix)}
    releases = list_releases(get)
    recent = get('actions/runs?event=push&per_page=100')['workflow_runs']
    for n in reversed(VERSIONS):
        target = targets[n]
        for ref, sha in refs({n: target}).items():
            obj = objects.get(ref, {})
            kind = 'tag' if ref.startswith('refs/tags/') else 'commit'
            require(obj.get('sha') == sha and obj.get('type') == kind, 'Missing or unexpected public ref: ' + ref)
        tagged = get('git/tags/' + target.tag)['object']
        require(tagged['type'] == 'commit' and tagged['sha'] == target.source, f'Unexpected v1.{n} tag target.')
        run = matching_run(recent, n, target.head) or android_run(get, n, target.head)
        require(run and run['status'] == 'completed' and run['conclusion'] == 'success',
                f'Expected a successful 1.{n} Android push run.')
        print('Verified public refs and Android verification:', run['html_url'], flush=True)
        matches = [r for r in releases if r['tag_name'] == f'v1.{n}']
        require(len(matches) == 1, f'Expected one public release for 1.{n}.')
        live = matches[0]
        files = manifest(n, public_bytes(download(n, SUMS), 4096), target.manifest)
        check_public(n, target.head, files, live)
        for kind, name in [('APK', apk_name(n)), ('source', source_name(n)), ('example', EXAMPLE)]:
            if name not in files:
                continue
            size = next(a['size'] for a in live['assets'] if a['name'] == name)
            url = download(n, name)
            data = public_bytes(url, min(size, 32 * 1024 * 1024))
            require(len(data) == size and hashlib.sha256(data).hexdigest() == files[name],
                    f'Public {kind} checksum mismatch: {name}')
            print(f'Verified public {kind} ({size:,} bytes): {url}', flush=True)
    print('Verified all 5 public Preview APKs, 3 source assets, the v5 example and 39 GitHub asset digests.', flush=True)


def main():
    global REPO
    parser = argparse.ArgumentParser(description=__doc__, epilog='Without a mode flag, publish using existing gh authorization.')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--check', action='store_true', help='verify local inputs only, offline')
    mode.add_argument('--verify', action='store_true', help='check public refs, CI, assets, APKs and sources anonymously')
    mode.add_argument('--prompt', action='store_true', help='publish with a single hidden fine-grained token prompt')
    parser.add_argument('--assets', type=Path, default=HERE, help='release kit folder (default: beside this script)')
    parser.add_argument('--repo', type=Path, help='local CineStream checkout with main (no release ref import needed)')
    args = parser.parse_args()
    root = args.assets.resolve()
    targets = read_targets(root)
    if args.verify:
        return verify_downloads(targets)
    assets = validate_files(root, targets)
    candidates = (root / 'checkout', Path('/root/cinistream'), Path.cwd())
    checkout = args.repo or next((p for p in candidates if (p / '.git').exists()), Path.cwd())
    require(not any(os.environ.get(k) for k in ('GIT_DIR', 'GIT_WORK_TREE', 'GIT_COMMON_DIR')),
            'Use a normal shell outside a Git hook.')
    os.environ.update(GH_HOST='github.com', GH_PROMPT_DISABLED='1', GIT_TERMINAL_PROMPT='0',
                      GIT_NO_REPLACE_OBJECTS='1', GIT_NO_LAZY_FETCH='1')
    for key in list(os.environ):
        if key.startswith('GIT_TRACE') or key in ('GH_DEBUG', 'GIT_CURL_VERBOSE'):
            del os.environ[key]
    with TemporaryDirectory(prefix='cinistream-publish-') as temp:
        REPO = Path(temp)
        prepare(root, checkout.resolve(), targets)
        if args.check:
            return
        require(Path(GH).is_file(), 'Install the GitHub CLI (gh) first.')
        if args.prompt:
            os.environ['GH_TOKEN'] = prompt_token()
        try:
            sync(root, targets, assets)
        finally:
            if args.prompt:
                os.environ.pop('GH_TOKEN', None)
    verify_downloads(targets)


if __name__ == '__main__':
    try:
        main()
    except subprocess.CalledProcessError as exc:
        raise SystemExit(exc.returncode)
    except (OSError, ValueError, KeyError) as exc:
        raise SystemExit(str(exc))
    except KeyboardInterrupt:
        raise SystemExit('Interrupted. Inspect GitHub and rerun with the same verified kit.') from None
