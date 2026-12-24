import json
import re

import requests
from werkzeug.exceptions import BadGateway

BASEURL = 'https://www.googleapis.com/youtube/v3'
DURATION = re.compile(r'P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?')
# The API doesn't expose the eventual audio stream's byte length.
ESTIMATED_BYTES_PER_SECOND = 128_000 // 8


def duration_seconds(value):
    match = DURATION.fullmatch(value)
    if not match:
        return 0
    days, hours, minutes, seconds = map(int, match.groups('0'))
    return ((days * 24 + hours) * 60 + minutes) * 60 + seconds


class Fetcher:
    def __init__(self, config_file):
        with open(config_file) as f:
            config = json.load(f)
        self.api_key = config["api_key"]
        self.converturl = config["flask_root"].rstrip('/') + '/converter/file/'

    def _request(self, resource, **params):
        try:
            response = requests.get(
                f'{BASEURL}/{resource}', params=params,
                headers={'X-Goog-Api-Key': self.api_key}, timeout=15,
            )
            response.raise_for_status()
            return response.json()
        except requests.RequestException:
            raise BadGateway("YouTube Data API request failed.") from None

    def _podcast(self, resource, **params):
        channel = resource == 'channels'
        part = 'snippet,contentDetails' if channel else 'snippet'
        items = self._request(resource, part=part, **params).get('items')
        if not items:
            raise LookupError("YouTube returned no matching channel or playlist.")
        item = items[0]
        snippet = item['snippet']
        if channel:
            playlist_id = item['contentDetails']['relatedPlaylists']['uploads']
            url = 'https://www.youtube.com/channel/' + item['id']
        else:
            playlist_id = item['id']
            url = 'https://www.youtube.com/playlist?list=' + playlist_id
        return {
            'url': url,
            'thumbnail': snippet.get('thumbnails', {}).get('high', {}).get('url', ''),
            'title': snippet['title'],
            'description': snippet.get('description', ''),
        }, playlist_id

    def get_channel_data(self, channelId):
        return self._podcast('channels', id=channelId)

    def get_user_data(self, name):
        return self._podcast('channels', forUsername=name)

    def get_playlist_data(self, uploadPlaylist):
        return self._podcast('playlists', id=uploadPlaylist)

    def _durations(self, ids):
        if not ids:
            return {}
        data = self._request('videos', part='contentDetails',
                             id=','.join(dict.fromkeys(ids)),
                             fields='items(id,contentDetails(duration))')
        return {
            item['id']: duration_seconds(item['contentDetails'].get('duration', ''))
            for item in data.get('items', [])
        }

    def get_videos(self, playlist_id, limit=None):
        episodes = []
        token = None
        while limit is None or len(episodes) < limit:
            page = self._request('playlistItems', part='snippet', maxResults=50,
                                 playlistId=playlist_id, pageToken=token)
            snippets = [item['snippet'] for item in page.get('items', [])]
            ids = [s['resourceId']['videoId'] for s in snippets]
            durations = self._durations(ids)
            # Preserve playlist order and use the date added to the playlist.
            for video_id, snippet in zip(ids, snippets):
                seconds = durations.get(video_id)
                if not seconds:  # Removed, private or no recorded duration yet.
                    continue
                episodes.append({
                    'published_date': snippet['publishedAt'],
                    'title': snippet['title'],
                    'description': snippet.get('description', ''),
                    'file_url': self.converturl + video_id,
                    'url': 'https://www.youtube.com/watch?v=' + video_id,
                    'duration': seconds,
                    'length': seconds * ESTIMATED_BYTES_PER_SECOND,
                })
                if len(episodes) == limit:
                    break
            token = page.get('nextPageToken')
            if not token:
                break
        return episodes, max((e['published_date'] for e in episodes), default=None)
