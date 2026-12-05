"""One reproducible PCM chapter, served with HTTP Range and a fixed bandwidth cap."""
import array
import io
import re
import sys
import time
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def chapter():
    samples = array.array("h", (int(i % 64 - 32) * 64 for i in range(16000)))
    if sys.byteorder != "little":
        samples.byteswap()
    output = io.BytesIO()
    with wave.open(output, "wb") as wav:
        wav.setparams((1, 2, 16000, 0, "NONE", ""))
        wav.writeframes(samples.tobytes() * 40)
    return output.getvalue()


audio = chapter()


class Chapter(BaseHTTPRequestHandler):
    def send_chapter(self, body):
        if self.path != "/chapter.wav":
            self.send_error(404)
            return
        start, end = 0, len(audio) - 1
        requested = self.headers.get("Range")
        if requested:
            match = re.fullmatch(r"bytes=(\d+)-(\d*)", requested)
            if not match:
                self.send_error(416)
                return
            start = int(match[1])
            end = min(end, int(match[2])) if match[2] else end
            if start > end:
                self.send_error(416)
                return
        self.send_response(206 if requested else 200)
        if requested:
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(audio)}")
        self.send_header("Content-Type", "audio/wav")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        if body:
            try:
                for pos in range(start, end + 1, 16384):
                    self.wfile.write(audio[pos:min(pos + 16384, end + 1)])
                    time.sleep(0.0625)  # 256 KiB/s per request for both engines
            except (BrokenPipeError, ConnectionResetError):
                pass

    def do_GET(self):
        self.send_chapter(True)

    def do_HEAD(self):
        self.send_chapter(False)


def server(port):
    return ThreadingHTTPServer(("127.0.0.1", port), Chapter)


if __name__ == "__main__":
    with server(8765) as httpd:
        httpd.serve_forever()
