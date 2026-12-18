# Playlist v5 · find a title and play it

Use [CineStream 1.58 Preview](RELEASE-v1.58.md) and the [ten-title example](../eg-playlist-v5.json). Existing playlists still open. You can use search, filters, Jump and the YouTube controls without converting anything first.

## Try it in a minute

1. Choose **JSON Catalog → File** and select `eg-playlist-v5.json`, or choose **URL** and paste a raw JSON link. After publication the [tagged example](https://raw.githubusercontent.com/ajithvnr2001/cinistream/v1.58/eg-playlist-v5.json) is ready for the URL field. GitHub's `blob` page contains HTML.
2. Select **Collections**, open **Filters → Year → 2010**, then choose **Show 1 results**. The matching film in **Blender double feature** is **Sintel**. Open the collection to go to that film. **Back** returns to the filtered results.
3. Choose **Reset**, select **Series**, then search for `S1E2`. Open **Open Movies Showcase** to go to the second episode. Search inside the series to look across all seasons.
4. Choose **Reset** in the catalog and use **Filters → Language → Tamil**. Open the serial or the music playlist. The serial is sorted by episode number; the music playlist keeps the source order. YouTube supplies the available rows. With the public feed, older episodes may be outside the loaded set.

## Find your way around

| Action | Phone | Android TV or keyboard |
| --- | --- | --- |
| Open a title | Tap the row. | Focus a row and press **OK**. |
| Search | Tap the search field, enter words, then choose **Search**. | From a result press **Left** to reach Filters, then move left to the field. Choose **Search** on the keyboard, or dismiss the keyboard and press **Down** or physical **Enter**. The first result gets focus. Press **OK** separately to open it. |
| Choose a type or order | Swipe the horizontal chip row for more options. | Move up to the chip row and use **Left/Right**, then **OK**. **Sort** in the catalog is beside **Filters**. |
| Move through a long list | Select **Jump**. | From a result press **Right** for Jump. Page/Channel Up or Down moves a page; Home and End go to the endpoints when the device passes those keys to the app. |
| Return | Use system Back or the close icon. | **Back** first dismisses the keyboard or menu. Back from a detail opened through the catalog returns to its results. |

**Jump** uses rows in the current view. It offers **First**, **Last** and, when visible in that view, **Now playing**. Lists with at least 20 results include four intermediate positions. A filtered `Row 21` means the 21st matching row, regardless of its original place in the playlist.

### What matches?

- Combine a type (**Movies**, **Series**, **Collections**, **YouTube**, **YT Music**) with words and one choice per filter. Type counts describe the loaded catalog. **Show … results** previews the combined count. **Any** clears one filter, **Reset filters** clears the filter choices, and **Reset** in the catalog also clears search, type and sort.
- Matching is case-insensitive. Space-separated terms must all match. The catalog searches titles, metadata, films and episodes. When a match depends on a child, **Match:** shows the first matching film or episode. An English film from 2008 and a different Tamil film from 2012 do not make a match for Tamil + 2008.
- `Ep 4` or `Episode 04` finds an exact episode number. For YouTube, the title must include a recognizable number such as `Episode 04`, `Ep. 4` or `S01E04`. A date, view count or list position is not an episode number. Regular series use their episode field. `S2E1` narrows to season 2, episode 1.
- `#692` finds the original **List 692** position in a loaded YouTube queue. A video titled *Episode 04* can be at **List 692**. Those numbers answer different questions. Sorting does not renumber the source list. Keyless feed positions refer to the limited feed it returned.
- **Sort** orders the catalog by playlist order, title or year. Missing years sort last. The **Order** chips inside a series or playlist set the actual order for Previous, Next and continuous playback. **Ep ↑** puts numbered episodes in ascending season/episode order; **Ep ↓** reverses it. YouTube titles without a number follow the numbered ones.
- **Filter** inside the queue offers **All**, **Playable**, **Unwatched**, **In progress**, **Watched** and **Unavailable**. In progress starts at 2% and Watched at 95% of known duration. Availability reflects known metadata. YouTube can still refuse an embed. Unavailable rows can be inspected without starting playback. Search and these filters narrow the view; Next follows the full chosen order.

## Control playback quality

**Direct HLS, DASH and file playback:** open the audio/quality indicator. Choose Auto or an available resolution. For [two editions](RELEASE-v1.57.md), select the picture, soundtrack and subtitles separately.

**YouTube and YouTube Music:** YouTube draws the title, timeline and settings. CineStream's toolbar sits below the player.

1. Select **Quality**. On a phone, tap the video and open **Settings → Quality** if YouTube offers it. On TV this action focuses the embedded player. Use **Left/Right** to move between its controls and **OK** to select. Use **Back** or **Done** to return to the toolbar.
2. **Quality · 720p**, for example, means the last stream level reported by YouTube. A plain **Quality** button means no recognized level has been reported. YouTube may adapt the resolution or omit quality choices. The [IFrame API](https://developers.google.com/youtube/iframe_api_revision_history) no longer supports forcing a resolution or listing available levels. The [embedded player rules](https://developers.google.com/youtube/terms/required-minimum-functionality) require the player to remain unobscured.
3. **Full screen** hides the toolbar. **Back** restores it. **Queue** returns to the current playlist and **Catalog** opens the browser. Swipe the toolbar on a narrow phone to find more actions.
4. **Retry** opens a fresh player for the same selection. **Open in YouTube** hands off the video and the known whole-second position, when available. The receiving app controls whether it resumes there. Without a compatible app or browser, use the link or QR code. Embed refusals (101/150) keep the selected video in place. A missing video (100) can advance to the next available one.

### Load a longer YouTube playlist

The public feed can supply up to about 15 recent items. For a larger playlist, use the key icon and **Save & Refresh** with a current, restricted YouTube Data API v3 key. The app stores a runtime key encrypted on the device. **Clear Key** removes it. A key enables metadata pagination (up to 20 pages or 1,000 entries, subject to quota), duration and availability checks. It does not unlock private videos or quality settings. Keep keys out of JSON, chat, source control and distributed builds.

## Author a v5 file

Use UTF-8 JSON. Keep IDs stable and unique within their container. Start with an `items` array and optional `title` and `schemaVersion`. The example below is a complete one-title file:

```json
{
  "schemaVersion": 5,
  "title": "Open cinema",
  "items": [
    {
      "id": "sintel-2010",
      "type": "movie",
      "title": "Sintel",
      "group": "Short films",
      "year": 2010,
      "duration": "14:48",
      "genres": ["Animation", "Fantasy"],
      "languages": ["English"],
      "tags": ["Blender", "Short film"],
      "format": "MP4",
      "url": "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4"
    }
  ]
}
```

| Field | Meaning |
| --- | --- |
| `type` | `movie`, `collection` with `movies`, `series` with `seasons` and `episodes`, `youtube_video`, `youtube_playlist`, `youtube_music_track`, `youtube_music_playlist` or `youtube_series`. See [the complete example](../eg-playlist-v5.json). |
| `group`, `year` | Catalog grouping and release year. Collection films can have their own years. YouTube publication dates can contribute a year. |
| `genres`, `languages`, `tags`, `qualities` | Optional labels on titles, collection films and episodes. Prefer arrays of strings. Comma-separated strings and aliases `genre`, `language`, `audioLanguages`, `tag`, `quality` and `resolution` also work. Blank labels and case-insensitive duplicates are ignored. A `qualities` value like `4K` is a **Resolution label** for browsing, not a playback instruction. |
| `duration` | Optional display/runtime label on a movie, film or episode. Examples: `45s`, `12m`, `1h 38m`, `14:48`, `01:38:00`. Runtime filters group known values into under 30, 30–59, 60–119 and 120+ minutes. Unrecognized labels stay outside those buckets. `runtime` and `length` are aliases. |
| `format`, `mirrors`, `externalAudios`, `subtitleUrl` | Keep existing transport fields. Format and Features filters come from the parsed streams, backup URLs, external audio and subtitle files. Audio language metadata can contribute to Language. Only available filter categories appear. See [the media and CDN guide](PLAYLIST_AND_CDN_GUIDE.md). |
| `sortOrder` | `original`, `oldest`, `newest`, `title_asc`, `title_desc`, `episode_asc` or `episode_desc`. The default is `original`. Use dates for chronological order and episode numbers for a serial. |
| `importMode` | On a YouTube `watch?v=…&list=…` URL choose `video` for one video or `playlist` for the list. A playlist-only link is recognized even when an older export calls it a movie. |

## Convert an existing export offline

```sh
python3 -B scripts/upgrade_playlist_v5.py old.json new-v5.json
```

The [converter](../scripts/upgrade_playlist_v5.py) accepts a non-empty `items` catalog or a plain array of objects. It sets `schemaVersion` to 5, repairs playlist-only YouTube rows, adds missing grouping defaults and recognizes the two Tamil playlists in the example. It keeps nested media fields and authored order. It neither fetches remote data nor publishes the result. Use a **new** destination. Duplicate keys, newer schema versions and output exceeding 4 MiB are rejected. On POSIX the file is created with owner-only permissions.

Try the result with **File** first. If your feed uses relative URLs, test it at the original base path before switching clients. Keep a backup of the old feed and preserve its access controls. Personal exports may contain private links or headers. The GitHub release uses only `eg-playlist-v5.json`.
