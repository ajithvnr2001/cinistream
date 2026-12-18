"""Exercise the complete publisher offline with tiny synthetic release files."""
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location('publisher', Path(__file__).with_name('publish-cinistream.py'))
pub = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pub)


def sha(data):
    return hashlib.sha256(data).hexdigest()


class PublisherTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(patch.dict(pub.PREVIOUS))
        self.enterContext(patch.dict(pub.PREVIEWS))
        self.enterContext(patch.dict(pub.os.environ, {}, clear=True))
        self.releases, self.available, self.downloads, self.runs = {}, {}, {}, {}
        self.writes = []
        bundle = self.root / 'cinistream-github.bundle'
        bundle.write_bytes(b'old bundle')
        self.enterContext(patch.object(pub, 'OLD_BUNDLE', sha(bundle.read_bytes())))
        self.enterContext(patch.object(pub, 'EXAMPLE_SHA', sha(pub.EXAMPLE.encode())))
        for n in (54, 55, 56, 57, 58):
            folder = self.root / f'cinistream-v{n}'
            folder.mkdir()
            names = [pub.apk_name(n), f'cinistream-v{n}-unsigned.apk', f'cinistream-v{n}.bundle',
                     f'cinistream-v{n}.patch', f'QA-v{n}.zip', f'RELEASE-v{n}.md']
            if n >= 56:
                names.append(f'cinistream-v{n}-source-docs.zip')
            if n == 58:
                names.append('eg-playlist-v5.json')
            contents = {name: name.encode() for name in names}
            raw = ''.join(f'{sha(data)}  {name}\n' for name, data in contents.items()).encode()
            if n >= 56:
                pub.PREVIEWS[n] = sha(contents[pub.apk_name(n)])
            if n == 58:
                self.lock = dict(commit='a' * 40, tag='b' * 40, manifest=sha(raw))
                (self.root / 'v1.58.json').write_text(json.dumps(self.lock))
            else:
                pub.PREVIOUS[n] = pub.PREVIOUS[n]._replace(manifest=sha(raw))
            contents[pub.SUMS] = raw
            self.available[n] = []
            for name, data in contents.items():
                (folder / name).write_bytes(data)
                url = pub.download(n, name)
                self.downloads[url] = data
                self.available[n].append(dict(name=name, state='uploaded', size=len(data),
                                              digest='sha256:' + sha(data), browser_download_url=url))
            if n < 58:
                block = pub.START + '\nOld downloads\n' + pub.END + '\n\n' if n >= 56 else ''
                self.releases[n] = dict(id=n, tag_name=f'v1.{n}', name=f'CineStream 1.{n} Preview',
                                        draft=False, prerelease=True, assets=self.available[n].copy(),
                                        body=block + 'Editor notes', html_url=f'{pub.WEB}/releases/tag/v1.{n}')
        self.targets = pub.read_targets(self.root)
        self.files = pub.validate_files(self.root, self.targets)
        self.expected = pub.refs(self.targets)
        self.remote = pub.refs(pub.PREVIOUS)
        for n, t in self.targets.items():
            self.runs[n] = dict(head_sha=t.head, head_branch=f'release/v1.{n}', event='push',
                                path='.github/workflows/android.yml', html_url=f'ci/{n}', status='completed',
                                conclusion='success')
        self.enterContext(patch.object(pub, 'remote_refs', side_effect=lambda _: dict(self.remote)))
        self.api = self.enterContext(patch.object(pub, 'api', side_effect=self.request))
        self.run = self.enterContext(patch.object(pub.subprocess, 'run', side_effect=self.command))
        self.fetch = self.enterContext(patch.object(pub, 'urlopen', side_effect=self.anonymous))
        self.enterContext(patch.object(pub.time, 'sleep', side_effect=AssertionError('unexpected CI wait')))

    def request(self, path='', *args):
        if not path:
            return dict(full_name=pub.PROJECT, permissions={'push': True})
        if path == 'actions/runs?event=push&per_page=100':
            return {'workflow_runs': list(self.runs.values())}
        if path.startswith('actions/runs?'):
            return {'workflow_runs': [r for r in self.runs.values() if r['head_sha'] in path]}
        if path == 'releases?per_page=100&page=1':
            return list(self.releases.values())
        if path == 'releases':
            self.assertNotIn(58, self.releases)
            for opt in ['POST', 'draft=true', 'prerelease=true', 'tag_name=v1.58', 'target_commitish=' + 'a' * 40]:
                self.assertIn(opt, args)
            self.writes.append('create')
            self.releases[58] = dict(id=58, tag_name='v1.58', name='CineStream 1.58 Preview',
                                     draft=True, prerelease=True, assets=[], target_commitish='a' * 40,
                                     html_url='release/58', body=next(a[5:] for a in args if a.startswith('body=')))
            return self.releases[58]
        self.assertTrue(path.startswith('releases/'), path)
        n = int(path[-2:])
        release = self.releases[n]
        if args:
            self.assertIn('PATCH', args)
            self.assertEqual(path, f'releases/{n}')
            self.assertEqual(len(release['assets']), 9 if n == 58 else 8 if n >= 56 else 7)
            self.writes.append(f'patch-{n}')
            if release['draft']:
                self.assertIn('draft=false', args)
                release['draft'] = False
            for a in args:
                if a.startswith('body='):
                    release['body'] = a[5:]
        return release

    def command(self, cmd, **kwargs):
        if cmd[0] == 'git':
            push = cmd[cmd.index('push'):]
            self.assertEqual(push[:4], ['push', '--atomic', '--no-follow-tags', 'origin'])
            additions = {sha + ':' + ref for ref, sha in self.expected.items() if ref not in self.remote}
            self.assertTrue(0 < len(additions) <= 2)
            self.assertTrue(all(s.endswith('/v1.58') for s in additions))
            self.assertCountEqual(push[4:], additions)
            self.writes.append('push')
            self.remote = self.expected.copy()
        else:
            self.assertEqual(cmd[1:6], ['release', 'upload', 'v1.58', '--repo', pub.PROJECT])
            names = {Path(arg.partition('#')[0]).name for arg in cmd[6:]}
            self.assertNotIn('--clobber', cmd)
            self.assertTrue(self.releases[58]['draft'])
            current = self.releases[58]['assets']
            self.assertEqual(names, set(self.files[58]) - {a['name'] for a in current})
            self.writes.append(f'upload-{len(names)}')
            current.extend(a for a in self.available[58] if a['name'] in names)

    def anonymous(self, request, timeout):
        self.assertFalse(request.has_header('Authorization'))
        url = request.full_url
        if url in self.downloads:
            data = self.downloads[url]
        else:
            path = url.removeprefix(f'https://api.github.com/repos/{pub.PROJECT}/')
            if path.startswith('git/matching-refs/'):
                prefix = 'refs/' + path.removeprefix('git/matching-refs/')
                value = [dict(ref=ref, object=dict(sha=oid, type='tag' if ref.startswith('refs/tags/') else 'commit'))
                         for ref, oid in self.remote.items() if ref.startswith(prefix)]
            elif path.startswith('git/tags/'):
                source, = [t.source for t in self.targets.values() if path.endswith(t.tag)]
                value = {'object': dict(type='commit', sha=source)}
            else:
                value = self.request(path)
            data = json.dumps(value).encode()
        response = io.BytesIO(data)
        response.status = 200
        response.geturl = lambda: url
        return response

    def sync(self):
        pub.sync(self.root, self.targets, self.files)

    def cli(self, mode):
        with patch('sys.argv', ['publish', '--assets', str(self.root), mode]), patch.object(pub, 'GH', __file__):
            pub.main()

    def test_one_hidden_prompt_full_publish_and_idempotent_rerun(self):
        with patch.object(pub, 'prepare'), patch.object(pub, 'prompt_token', return_value='test') as prompt:
            self.cli('--prompt')
        prompt.assert_called_once_with()
        self.assertNotIn('GH_TOKEN', pub.os.environ)
        self.assertEqual(self.writes, ['push', 'create', 'upload-9', 'patch-58', 'patch-57', 'patch-56', 'patch-55', 'patch-54'])
        self.assertEqual(sum(len(r['assets']) for r in self.releases.values()), 39)
        self.writes.clear()
        self.sync()
        self.assertEqual(self.writes, [])
        for n, release in self.releases.items():
            body = release['body']
            self.assertEqual(body.count('Editor notes'), int(n != 58))
            for v in (54, 55, 56, 57, 58):
                self.assertEqual(body.count(pub.download(v, pub.apk_name(v))), 1)
            self.assertNotIn('-unsigned.apk)', body)
            self.assertIn(pub.source_name(n) if n >= 56 else '/archive/' + self.targets[n].head + '.zip', body)
            if n != 58:
                self.assertIn('/blob/v1.58/docs/PREVIEW_RELEASES.md', body)
            else:
                self.assertIn(pub.download(58, pub.EXAMPLE), body)
                self.assertIn('docs/PLAYLIST-v5.md', body)

    def test_older_download_block_is_replaced_once_with_editorial_text_preserved(self):
        self.releases[55]['body'] = 'Intro\r\n' + pub.START + '\r\nOld links\r\n' + pub.END + '\r\nCredits'
        self.sync()
        self.writes.clear()
        self.sync()
        self.assertFalse(self.writes)
        notes = self.releases[55]['body']
        self.assertNotIn('Old links', notes)
        self.assertTrue(notes.endswith('Intro\n\nCredits'))
        self.assertEqual(notes.count(pub.download(57, pub.apk_name(57))), 1)
        self.assertEqual(notes.count(pub.download(58, pub.apk_name(58))), 1)

    def test_offline_check_uses_no_login_or_network(self):
        with patch.object(pub, 'prepare') as prepare, patch.object(pub, 'prompt_token') as prompt:
            self.cli('--check')
        prepare.assert_called_once()
        prompt.assert_not_called()
        self.api.assert_not_called()
        self.fetch.assert_not_called()

    def test_wrong_local_asset_stops_before_authorization_or_any_write(self):
        for n in (54, 55, 56, 57, 58):
            path = self.root / f'cinistream-v{n}' / pub.apk_name(n)
            old = path.read_bytes()
            path.write_bytes(b'wrong')
            with patch.object(pub, 'prompt_token') as prompt, self.assertRaisesRegex(SystemExit, 'checksum mismatch'):
                self.cli('--prompt')
            prompt.assert_not_called()
            path.write_bytes(old)
        self.api.assert_not_called()
        self.run.assert_not_called()

    def test_wrong_lock_or_manifest_or_rehashed_preview_is_rejected(self):
        (self.root / 'v1.58.json').write_text(json.dumps(dict(self.lock, tag='HEAD')))
        with self.assertRaisesRegex(SystemExit, 'Invalid'):
            pub.read_targets(self.root)
        for n in (56, 57, 58):
            raw = (self.root / f'cinistream-v{n}' / pub.SUMS).read_bytes()
            with self.assertRaisesRegex(SystemExit, 'manifest differs'):
                pub.manifest(n, raw + b'\n', sha(raw))
            changed = raw.replace(pub.PREVIEWS[n].encode(), b'0' * 64)
            with self.assertRaisesRegex(SystemExit, 'tested APK'):
                pub.manifest(n, changed, sha(changed))

    def test_missing_or_linked_manifest_stops_even_if_target_content_is_correct(self):
        manifest = self.root / 'cinistream-v58' / pub.SUMS
        other = manifest.rename(self.root / 'copy.txt')
        with self.assertRaisesRegex(SystemExit, 'invalid manifest'):
            self.cli('--prompt')
        manifest.symlink_to(other)
        with self.assertRaisesRegex(SystemExit, 'invalid manifest'):
            self.cli('--prompt')
        self.assertFalse(self.writes)
        self.api.assert_not_called()

    def test_divergent_ref_or_missing_historical_tag_blocks_all_writes(self):
        for ref in self.expected:
            with patch.dict(self.remote, {ref: '0' * 40}), self.assertRaisesRegex(SystemExit, 'remote ref'):
                self.sync()
        self.assertEqual(len(self.remote), 8)
        for ref in list(self.remote):
            with patch.dict(self.remote), self.assertRaisesRegex(SystemExit, 'remote ref'):
                del self.remote[ref]
                self.sync()
        self.assertFalse(self.writes)

    def test_historical_branches_are_frozen_even_at_former_ci_heads(self):
        for n, sha in pub.CI_HEADS.items():
            with patch.dict(self.remote, {f'refs/heads/release/v1.{n}': sha}), self.assertRaisesRegex(SystemExit, 'remote ref'):
                self.sync()
        self.remote.pop('refs/heads/release/v1.56')
        with self.assertRaisesRegex(SystemExit, 'remote ref'):
            self.sync()
        self.assertFalse(self.writes)

    def test_historical_public_releases_cannot_be_resumed_as_drafts(self):
        for n in (54, 55, 56, 57):
            with patch.dict(self.releases[n], draft=True), self.assertRaisesRegex(SystemExit, 'existing public'):
                self.sync()
            with patch.dict(self.releases), self.assertRaisesRegex(SystemExit, 'existing public'):
                self.releases.pop(n)
                self.sync()
        self.assertFalse(self.writes)

    def test_wrong_or_incomplete_public_assets_block_push(self):
        release = self.releases[54]
        for key, value in [('digest', 'sha256:wrong'), ('size', 1), ('browser_download_url', 'wrong'), ('state', 'starter')]:
            with patch.dict(release['assets'][0], {key: value}), self.assertRaises(SystemExit):
                self.sync()
        release['assets'].pop()
        with self.assertRaisesRegex(SystemExit, 'Incomplete public'):
            self.sync()
        self.assertFalse(self.writes)

    def draft(self):
        return self.request('releases', 'POST', 'draft=true', 'prerelease=true', 'tag_name=v1.58',
                            'target_commitish=' + 'a' * 40, 'body=' + pub.release_notes(58, 'head', self.files[58], None))

    def test_duplicate_or_unexpected_asset_rejected_even_in_draft(self):
        release = self.draft()
        for entries in [[self.available[58][0]] * 2, [{'name': 'extra.apk'}]]:
            release['assets'] = entries
            with self.assertRaisesRegex(SystemExit, 'duplicate'):
                self.sync()
        self.assertEqual(self.writes, ['create'])

    def test_resuming_a_draft_checks_its_target_and_immutable_status_before_push(self):
        release = self.draft()
        self.writes.clear()
        for invalid in [dict(target_commitish='main'), dict(target_commitish='c' * 40), dict(immutable=True)]:
            with patch.dict(release, invalid), self.assertRaisesRegex(SystemExit, 'draft target'):
                self.sync()
        self.assertFalse(self.writes)
        release.update(target_commitish='release/v1.58', assets=self.available[58][:3])
        self.sync()
        self.assertEqual(self.writes, ['push', 'upload-6', 'patch-58', 'patch-57', 'patch-56', 'patch-55', 'patch-54'])

    def test_conflicting_notes_do_not_overwrite_editorial_work(self):
        self.releases[55]['body'] = pub.START + '\nunfinished edit'
        with self.assertRaisesRegex(SystemExit, 'download section'):
            self.sync()
        self.assertFalse(self.writes)

    def test_any_failed_ci_stops_before_drafts_or_description_changes(self):
        for run in self.runs.values():
            with patch.dict(run, conclusion='failure'), self.assertRaisesRegex(SystemExit, 'verification failed'):
                self.sync()
        self.assertEqual(self.writes, ['push'])

    def test_ci_requires_correct_sha_branch_workflow_and_push_event(self):
        run = self.runs[58]
        for field, wrong in [('head_sha', 'other'), ('head_branch', 'main'), ('path', 'elsewhere'), ('event', 'workflow_dispatch')]:
            with patch.dict(run, {field: wrong}):
                self.assertIsNone(pub.android_run(self.request, 58, self.targets[58].head))

    def test_interrupted_upload_resumes_without_replacing_matching_files(self):
        def interrupt(cmd, **kwargs):
            if cmd[0] == 'git':
                return self.command(cmd)
            self.releases[58]['assets'] = self.available[58][:-1]
            raise OSError('interrupted')

        self.run.side_effect = interrupt
        with self.assertRaisesRegex(OSError, 'interrupted'):
            self.sync()
        self.assertTrue(self.releases[58]['draft'])
        self.assertEqual(self.writes, ['push', 'create'])
        self.run.side_effect = self.command
        self.sync()
        self.assertEqual(self.writes, ['push', 'create', 'upload-1', 'patch-58', 'patch-57', 'patch-56', 'patch-55', 'patch-54'])

    def test_changed_ref_during_upload_keeps_draft_private(self):
        def changed(cmd, **kwargs):
            self.command(cmd)
            if 'upload' in cmd:
                self.remote['refs/tags/v1.58'] = '0' * 40

        self.run.side_effect = changed
        with self.assertRaisesRegex(SystemExit, 'refs changed'):
            self.sync()
        self.assertTrue(self.releases[58]['draft'])
        self.assertEqual(self.writes, ['push', 'create', 'upload-9'])

    def test_anonymous_verification_checks_ci_links_and_apk_bytes_for_each_tag(self):
        self.sync()
        self.api.reset_mock()
        self.cli('--verify')
        for n in (54, 55, 56, 57, 58):
            with patch.dict(self.runs[n], event='pull_request'), self.assertRaisesRegex(SystemExit, 'push run'):
                self.cli('--verify')
            with patch.dict(self.releases[n], body=''), self.assertRaisesRegex(SystemExit, 'public links'):
                self.cli('--verify')
            url = pub.download(n, pub.apk_name(n))
            with patch.dict(self.downloads, {url: b'!' * len(self.downloads[url])}), self.assertRaisesRegex(SystemExit, 'APK checksum'):
                self.cli('--verify')
        self.api.assert_not_called()

    def test_anonymous_verification_checks_all_uploaded_source_archive_bytes(self):
        self.sync()
        self.api.reset_mock()
        for n in (56, 57, 58):
            url = pub.download(n, pub.source_name(n))
            with patch.dict(self.downloads, {url: b'!' * len(self.downloads[url])}), self.assertRaisesRegex(SystemExit, 'source checksum'):
                self.cli('--verify')
        self.api.assert_not_called()

    def test_only_the_reviewed_public_playlist_can_be_published(self):
        raw = self.downloads[pub.download(58, pub.SUMS)]
        for altered in (raw.replace(pub.EXAMPLE.encode(), b'other.json'), raw.replace(pub.EXAMPLE_SHA.encode(), b'0' * 64)):
            with self.assertRaises(SystemExit):
                pub.manifest(58, altered, sha(altered))
        (self.root / 'cinistream-v58' / 'extra.json').write_bytes(b'{}')
        self.sync()
        self.assertNotIn('extra.json', [a['name'] for a in self.releases[58]['assets']])
        url = pub.download(58, pub.EXAMPLE)
        self.downloads[url] = b'!' * len(self.downloads[url])
        with self.assertRaisesRegex(SystemExit, 'example checksum'):
            self.cli('--verify')

    def test_batched_verification_checks_exact_refs_and_has_a_low_request_budget(self):
        self.sync()
        self.cli('--verify')
        paths = [c.args[0].full_url for c in self.fetch.call_args_list]
        self.assertLessEqual(sum(url.startswith('https://api.github.com/') for url in paths), 9)
        for ref in self.expected:
            with patch.dict(self.remote, {ref: 'c' * 40}), self.assertRaisesRegex(SystemExit, 'public ref'):
                self.cli('--verify')

    def test_waiting_for_latest_ci_does_not_poll_completed_runs(self):
        self.runs[58].update(status='in_progress')
        with patch.object(pub.time, 'sleep', side_effect=lambda _: self.runs[58].update(status='completed')):
            pub.verify_ci(self.targets)
        self.assertEqual(self.api.call_count, 6)

    def test_prompt_requires_hidden_input(self):
        with patch.object(pub.sys.stdin, 'isatty', return_value=False), patch.object(pub.getpass, 'getpass') as read:
            with self.assertRaisesRegex(SystemExit, 'interactive terminal'):
                pub.prompt_token()
            read.assert_not_called()
        with patch.object(pub.sys.stdin, 'isatty', return_value=True), \
                patch.object(pub.getpass, 'getpass', side_effect=pub.getpass.GetPassWarning()):
            with self.assertRaisesRegex(SystemExit, 'unavailable'):
                pub.prompt_token()


if __name__ == '__main__':
    unittest.main()
