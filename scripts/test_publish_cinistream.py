"""Offline contract tests for the two-release publisher. No GitHub access or APKs required."""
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
        self.enterContext(patch.dict(pub.VERSIONS))
        self.releases, self.files, self.content = {}, {}, {}
        for n in pub.VERSIONS:
            folder = self.root / f'cinistream-v{n}'
            folder.mkdir()
            contents = {name: name.encode() for name in (pub.apk_name(n), f'cinistream-v{n}-unsigned.apk',
                        'code.bundle', 'code.patch', f'QA-v{n}.zip', f'RELEASE-v{n}.md')}
            raw = ''.join(f'{sha(data)}  {name}\n' for name, data in contents.items()).encode()
            pub.VERSIONS[n] = (*pub.VERSIONS[n][:3], sha(raw))
            contents['SHA256SUMS.txt'] = raw
            assets = []
            for name, data in contents.items():
                (folder / name).write_bytes(data)
                url = pub.download(n, name)
                self.content[url] = data
                assets.append(dict(name=name, state='uploaded', size=len(data), digest='sha256:' + sha(data),
                                   browser_download_url=url))
            self.files[n] = pub.manifest(n, raw)
            self.releases[n] = dict(id=n, tag_name=f'v1.{n}', name=f'CineStream 1.{n} Preview',
                                    draft=False, prerelease=True, assets=assets, body='Editor notes',
                                    html_url=f'{pub.WEB}/releases/tag/v1.{n}')

    def test_refresh_existing_release_links_without_reupload_or_losing_notes(self):
        for n, release in self.releases.items():
            def api(path, *args):
                if args:
                    self.assertEqual(path, f'releases/{n}')
                    self.assertIn('PATCH', args)
                    release['body'] = next(arg[5:] for arg in args if arg.startswith('body='))
                return release

            with patch.object(pub, 'api', side_effect=api) as requests, patch.object(pub.subprocess, 'run') as run:
                for _ in range(2):
                    staged = pub.stage(n, 'head', self.files[n], self.root / f'cinistream-v{n}', [release])
                    pub.publish(n, self.files[n], *staged)
                self.assertEqual(sum('PATCH' in req.args for req in requests.call_args_list), 1)
                run.assert_not_called()
            body = release['body']
            self.assertEqual(body.count('Editor notes'), 1)
            self.assertIn('PREVIEW_RELEASES.md', body)
            self.assertIn('/archive/head.zip', body)
            for v in (54, 55):
                self.assertEqual(body.count(f'/download/v1.{v}/cinistream-v{v}-preview.apk'), 1)
            self.assertNotIn('-unsigned.apk)', body)

    def test_resume_draft_uploads_only_the_missing_signed_apk(self):
        release = self.releases[55]
        release['draft'] = True
        missing = release['assets'].pop(0)

        def upload(cmd, **kwargs):
            self.assertEqual(cmd[1:6], ['release', 'upload', 'v1.55', '--repo', pub.PROJECT])
            file, = cmd[6:]
            self.assertEqual(Path(file.partition('#')[0]).name, 'cinistream-v55-preview.apk')
            release['assets'].append(missing)

        with patch.object(pub, 'api', return_value=release), patch.object(pub.subprocess, 'run', side_effect=upload):
            staged, _ = pub.stage(55, 'head', self.files[55], self.root / 'cinistream-v55', [release])
        self.assertTrue(staged['draft'])
        self.assertEqual(len(staged['assets']), 7)

    def test_wrong_asset_digest_or_download_target_stops_publication(self):
        for key, wrong in [('digest', 'sha256:wrong'), ('browser_download_url', pub.download(54, pub.apk_name(54)))]:
            with self.subTest(key=key), patch.dict(self.releases[55]['assets'][0], {key: wrong}), \
                    patch.object(pub, 'api') as api, patch.object(pub.subprocess, 'run') as run:
                with self.assertRaises(SystemExit):
                    pub.stage(55, 'head', self.files[55], self.root / 'cinistream-v55', [self.releases[55]])
                api.assert_not_called()
                run.assert_not_called()

    def test_public_download_checks_actual_bytes_without_authentication(self):
        def fetch(request, timeout):
            self.assertFalse(request.has_header('Authorization'))
            url = request.full_url
            if url.startswith('https://api.github.com/'):
                data = json.dumps(self.releases[int(url[-2:])]).encode()
            else:
                data = self.content[url]
            result = io.BytesIO(data)
            result.status = 200
            result.geturl = lambda: url
            return result

        with patch.object(pub, 'urlopen', side_effect=fetch):
            pub.verify_downloads()
            url = pub.download(55, pub.apk_name(55))
            self.content[url] = b'!' * len(self.content[url])
            with self.assertRaisesRegex(SystemExit, 'APK checksum mismatch'):
                pub.verify_downloads()

    def test_failed_ci_stops_before_staging(self):
        run = dict(head_sha='head', head_branch='release/v1.54', html_url='offline-ci',
                   path='.github/workflows/android.yml', status='completed', conclusion='failure')
        refs = {f'refs/heads/release/v1.{n}': 'head' for n in (54, 55)}
        with patch.object(pub.sys, 'argv', ['publish']), patch.object(pub, 'GH', __file__), \
                patch.object(pub, 'validate', return_value=(refs, self.files)), patch.object(pub, 'push'), \
                patch.object(pub, 'api', side_effect=[{'permissions': {'push': True}}, {'workflow_runs': [run]}]), \
                patch.object(pub, 'stage') as stage, patch.dict(pub.os.environ):
            with self.assertRaisesRegex(SystemExit, 'Android verification failed'):
                pub.main()
            stage.assert_not_called()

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
