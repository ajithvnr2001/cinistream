"""Exercise the offline converter against public and synthetic exports."""
import copy
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import upgrade_playlist_v5 as v5


class UpgradeTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.source = Path(folder.name) / 'catalog.json'
        self.output = self.source.with_name('new.json')

    def test_preserves_public_examples_including_combined_video_and_playlist_urls(self):
        for n in (4, 5):
            example = Path(__file__).resolve().parents[1] / f'eg-playlist-v{n}.json'
            before = json.loads(example.read_bytes())
            original = copy.deepcopy(before)
            after = v5.upgrade(before)
            self.assertEqual(before, original)
            self.assertEqual(5, after['schemaVersion'])
            self.assertEqual(after, v5.upgrade(after))
            self.assertEqual(len(original['items']), len(after['items']))
            for old, new in zip(original['items'], after['items']):
                for k, value in old.items():
                    self.assertEqual(value, new[k], k)

    def test_preserves_nested_transport_and_sidecars_while_repairing_playlist_only_rows(self):
        film = dict(id='part', part=1, url='https://example.org/item.m3u8?x=1&y=2',
                    mirrors=['https://example.org/b.m3u8'], subtitle='captions.vtt',
                    audios=[dict(label='Commentary', url='voice.m4a', delayMs=-20)])
        originals = [dict(type='collection', movies=[film], category='Library'),
                     dict(type='series', seasons=[{'episodes': [film]}], group='Series')]
        for domain, pid in [('www', 'PLKcGe9BTHkro47VkRPBnY9iixe9YRMrjX'),
                            ('music', 'PL4DBJO4oXOF06bm7ntRQgXioxhMCSFOW-')]:
            originals.append(dict(type='movie', title='தமிழ்', url=f'https://{domain}.youtube.com/playlist?list={pid}'))
        rows = v5.upgrade(originals)['items']
        self.assertEqual(originals[:2], rows[:2])
        self.assertEqual(['youtube_playlist', 'youtube_music_playlist'], [r['type'] for r in rows[2:]])
        self.assertEqual(['episode_asc', 'original'], [r['sortOrder'] for r in rows[2:]])
        self.assertEqual([r['url'] for r in originals[2:]], [r['url'] for r in rows[2:]])
        self.assertTrue(all(r['languages'] == ['Tamil'] for r in rows[2:]))

    def test_does_not_guess_video_or_non_youtube_media(self):
        url = 'https://www.youtube.com/playlist?list=PL6B3937A5D230E335'
        cases = [dict(url=url + '&v=aqz-KE-bpKQ'), dict(url=url, episodes=[{'title': 'Pilot'}]),
                 dict(url=url.replace('.com/', '.com.example.org/')), dict(url=url.split('=')[0] + '=x')]
        rows = v5.upgrade(cases + [dict(url=url, sortOrder='newest', tags=['Favorites'])])['items']
        self.assertEqual(cases, rows[:-1])
        self.assertEqual('newest', rows[-1]['sortOrder'])
        self.assertEqual(['Favorites'], rows[-1]['tags'])
        self.assertNotIn('languages', rows[-1])

    def test_rejects_empty_invalid_newer_or_lossy_inputs_before_creating_output(self):
        for bad in ['null', '[]', '{}', '[null]', '[{"id":1,"id":2}]', '[{"rating": NaN}]', '{'] + [
                json.dumps(dict(schemaVersion=v, items=[{}])) for v in (6, 5.5, -1, False, None)]:
            self.source.write_text(bad)
            with self.assertRaises(ValueError):
                v5.convert(self.source, self.output)
            self.assertFalse(self.output.exists())

    def test_private_output_bom_input_never_overwrites_source_or_existing_destination(self):
        data = json.dumps([{'title': 'தமிழ்', 'url': 'https://example.org/movie'}]).encode('utf-8-sig')
        self.source.write_bytes(data)
        self.assertEqual(1, v5.convert(self.source, self.output))
        result = self.output.read_bytes()
        self.assertIn('தமிழ்'.encode(), result)
        if os.name == 'posix':
            self.assertEqual(0, self.output.stat().st_mode & 0o077)
        for dest in (self.source, self.output):
            with self.assertRaises(FileExistsError):
                v5.convert(self.source, dest)
        self.assertEqual(self.source.read_bytes(), data)
        self.assertEqual(self.output.read_bytes(), result)

    def test_compacts_then_rejects_oversized_utf8_output(self):
        self.source.write_text('[{"title":"தமிழ்"}]', encoding='utf-8')
        with patch.object(v5, 'LIMIT', 60):
            v5.convert(self.source, self.output)
            self.assertLessEqual(self.output.stat().st_size, 60)
            self.output.unlink()
            self.source.write_text(json.dumps([dict(title='தமிழ்' * 3)]))
            with self.assertRaisesRegex(ValueError, '4 MiB'):
                v5.convert(self.source, self.output)
            self.assertFalse(self.output.exists())


if __name__ == '__main__':
    unittest.main()
