#!/usr/bin/env python3
"""Upgrade an exported items catalog locally. No network access; does not overwrite files."""
import argparse
import json
import os
from pathlib import Path
import re
from urllib.parse import parse_qs, urlsplit

LIMIT = 4 * 1024 * 1024


def upgrade(doc):
    if isinstance(doc, list):
        doc = {'items': doc}
    if not isinstance(doc, dict) or not isinstance(doc.get('items'), list):
        raise ValueError('Expected an items array or a wrapped items catalog.')
    version = doc.get('schemaVersion', 4)
    if not re.fullmatch(r'[1-9][0-9]*', str(version)):
        raise ValueError('Expected an integer schemaVersion.')
    if int(version) > 5:
        raise ValueError('This is a newer playlist. No conversion made.')
    if not doc['items']:
        raise ValueError('Empty catalog. Supply a non-empty items array.')
    result = dict(doc, schemaVersion=5, items=[])
    for entry in doc['items']:
        if not isinstance(entry, dict):
            raise ValueError('Each entry in items must be an object.')
        row = entry.copy()
        url = urlsplit(str(row.get('url', '')).strip())
        args = parse_qs(url.query)
        host = url.hostname
        if (url.scheme in ('http', 'https') and host in {'youtube.com', 'www.youtube.com', 'music.youtube.com', 'm.youtube.com'}
                and url.path.rstrip('/') == '/playlist' and not args.get('v') and not row.get('videoId')
                and not any(row.get(k) for k in ('seasons', 'episodes', 'movies', 'tracks', 'items'))
                and re.fullmatch(r'WL|LL|[A-Za-z0-9_-]{10,64}', args.get('list', [''])[0])):
            music = (host == 'music.youtube.com' or row.get('isYouTubeMusic') is True
                     or row.get('type') == 'youtube_music_playlist')
            row.update(type='youtube_music_playlist' if music else 'youtube_playlist',
                       isYouTubeMusic=music, importMode='playlist')
            row.setdefault('sortOrder', 'original')
            # The two documented v4 example feeds. Do not infer languages from file names.
            if args['list'][0] == 'PLKcGe9BTHkro47VkRPBnY9iixe9YRMrjX':
                if not entry.get('sortOrder'):
                    row['sortOrder'] = 'episode_asc'
                row.setdefault('languages', ['Tamil'])
                row.setdefault('genres', ['Drama'])
                row.setdefault('tags', ['Serial'])
            elif args['list'][0] == 'PL4DBJO4oXOF06bm7ntRQgXioxhMCSFOW-':
                row.setdefault('languages', ['Tamil'])
                row.setdefault('genres', ['Music'])
        if not row.get('group') and not any(row.get(k) for k in ('groupTitle', 'category', 'genre', 'genres')):
            default = {'movie': 'Movies', 'series': 'Series', 'collection': 'Collections'}.get(row.get('type'))
            if default:
                row['group'] = default
        result['items'].append(row)
    return result


def unique_object(entries):
    obj = dict(entries)
    if len(obj) != len(entries):
        raise ValueError('Duplicate JSON key. Fix the input before converting.')
    return obj


def convert(source, destination):
    data = upgrade(json.loads(source.read_text(encoding='utf-8-sig'), object_pairs_hook=unique_object))
    output = (json.dumps(data, ensure_ascii=False, indent=2, allow_nan=False) + '\n').encode()
    if len(output) > LIMIT:
        output = json.dumps(data, ensure_ascii=False, separators=(',', ':'), allow_nan=False).encode()
    if len(output) > LIMIT:
        raise ValueError('Over the 4 MiB app limit. Split the catalog into smaller files first.')
    fd = os.open(destination, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        with os.fdopen(fd, 'wb') as file:
            file.write(output)
    except BaseException:
        destination.unlink(missing_ok=True)
        raise
    return len(data['items'])


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('source', type=Path)
    cli.add_argument('destination', type=Path)
    args = cli.parse_args()
    try:
        count = convert(args.source, args.destination)
    except FileExistsError:
        cli.error('Destination already exists. Choose a new name.')
    except (OSError, ValueError, TypeError, RecursionError) as exc:
        cli.error(str(exc) if type(exc) is ValueError else 'Check input JSON and file access.')
    print(f'Wrote a private v5 catalog with {count} titles.')


if __name__ == '__main__':
    main()
