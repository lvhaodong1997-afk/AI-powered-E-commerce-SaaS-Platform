import unittest
from unittest.mock import patch, MagicMock
from time import monotonic

from app import qwen_tts as tts


class QwenSpeechTests(unittest.TestCase):
    def test_segment_order_and_boundaries(self):
        text = 'First sentence. ' * 88 + '结束。' + '音' * 602
        parts = tts.split_text(text)
        self.assertEqual(text, ''.join(parts))
        self.assertTrue(all(0 < len(p) <= 600 for p in parts))
        self.assertTrue(parts[0].endswith('.'))

    def test_uses_beijing_profile_without_workspace(self):
        with patch.dict(tts.os.environ, {'QWEN_TTS_API_KEY': 'test', 'QWEN_TTS_ENDPOINT': 'qianwen-beijing'}, clear=True):
            self.assertEqual('https://cn-beijing.maas.qianwenaiapi.com', tts.credentials()[1])
        with patch.dict(tts.os.environ, {}, clear=True):
            self.assertRaises(tts.QwenTtsError, tts.credentials)

    def test_rate_limit_is_not_replayed(self):
        session = MagicMock()
        session.post.return_value.__enter__.return_value.status_code = 429
        with self.assertRaises(tts.QwenTtsError) as exc:
            tts._synthesize(session, 'test', 'https://example.org', {'voiceId': 'Cherry', 'language': 'en'}, 'Hello', monotonic()+3)
        self.assertEqual(429, exc.exception.status)
        session.post.assert_called_once()
        payload = session.post.call_args.kwargs['json']
        self.assertEqual('qwen3-tts-flash', payload['model'])
        self.assertEqual('English', payload['input']['language_type'])

    def test_rejects_untrusted_download(self):
        session = MagicMock()
        self.assertRaises(tts.QwenTtsError, tts._download, session, 'https://example.org/x', None, monotonic()+3, 100)
        session.get.assert_not_called()
