import json
import os
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import Mock, patch
from xml.etree import ElementTree as ET

import requests

from youtuberss import app


def response(**data):
    result = Mock()
    result.json.return_value = data
    return result


def entry(video_id):
    return {'snippet': {'resourceId': {'videoId': video_id},
                        'title': 'A & B', 'description': ']]>',
                        'publishedAt': '2024-01-01T00:00:00Z'}}


def video(video_id, duration):
    return {'id': video_id, 'contentDetails': {'duration': duration}}


class FeedTests(TestCase):
    def setUp(self):
        directory = self.enterContext(TemporaryDirectory())
        path = os.path.join(directory, 'conf.json')
        with open(path, 'w') as config:
            json.dump(dict(api_key='test', flask_root='https://rss.example/'), config)
        self.enterContext(patch.dict(os.environ, YOUTUBERSS_CONFIG=path))
        self.get = self.enterContext(patch('youtuberss.fetcher.requests.get'))
        self.extract = self.enterContext(patch('youtuberss.converter.get_video_info'))
        self.client = app.test_client()
        self.playlist = response(items=[dict(id='p', snippet=dict(title='Example'))])

    def test_feed_preserves_order_and_skips_missing(self):
        self.get.side_effect = [
            self.playlist,
            response(items=[entry(i) for i in 'abcd'], nextPageToken='next'),
            response(items=[video('c', 'PT2M'), video('b', 'PT0S'), video('a', 'PT1S')]),
            response(items=[entry('e'), entry('f')], nextPageToken='unused'),
            response(items=[video('e', 'P1DT1H'), video('f', 'PT1M')]),
        ]
        result = self.client.get('/list/p?limit=3')
        self.assertEqual(result.status_code, 200)
        self.extract.assert_not_called()
        self.assertEqual(self.get.call_count, 5)
        self.assertEqual(self.get.call_args_list[2].kwargs['params']['id'], 'a,b,c,d')
        self.assertEqual(self.get.call_args_list[3].kwargs['params']['pageToken'], 'next')
        root = ET.fromstring(result.data)
        self.assertEqual([x.text for x in root.findall('.//{*}duration')], ['1', '120', '90000'])
        self.assertEqual([x.get('url') for x in root.iter('enclosure')],
                         ['https://rss.example/converter/file/' + i for i in 'ace'])
        self.assertEqual(root.find('.//enclosure').get('length'), '16000')

    def test_empty(self):
        self.get.side_effect = [self.playlist, response(items=[])]
        root = ET.fromstring(self.client.get('/list/p').data)
        self.assertIsNone(root.find('.//item'))
        self.extract.assert_not_called()

    def test_api_failure(self):
        self.get.side_effect = requests.Timeout('sensitive details')
        result = self.client.get('/list/p')
        self.assertEqual(result.status_code, 502)
        self.assertNotIn(b'sensitive details', result.data)

    def test_playback_redirect(self):
        self.extract.return_value = 'https://example.org/audio'
        result = self.client.get('/converter/file/a')
        self.assertEqual(result.status_code, 302)
        self.assertEqual(result.location, self.extract.return_value)
        self.get.assert_not_called()
