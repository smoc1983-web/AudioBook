import http.client
import threading
import unittest

from fixture import audio, server


class ChapterFixtureTest(unittest.TestCase):
    def test_seek_returns_exact_bytes_of_same_chapter(self):
        with server(0) as listener:
            threading.Thread(target=listener.serve_forever, daemon=True).start()
            try:
                connection = http.client.HTTPConnection(*listener.server_address, timeout=5)
                connection.request("GET", "/chapter.wav", headers={"Range": "bytes=123-234"})
                response = connection.getresponse()
                self.assertEqual(206, response.status)
                self.assertEqual(f"bytes 123-234/{len(audio)}", response.getheader("Content-Range"))
                self.assertEqual(audio[123:235], response.read())
                connection.close()
            finally:
                listener.shutdown()
