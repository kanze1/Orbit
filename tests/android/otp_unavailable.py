"""One-shot Android Emulator smoke fixture for the rejected OTP path.

Run with Python 3 while the Orbit emulator is open. Import the adjacent
otp_unavailable.png from Android's photo picker and confirm 10.0.2.2:47989.
Only synthetic data belongs in this test. No host certificate is returned.
"""

import hashlib
import re
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlsplit


INFO = b"""<root status_code="200">
<hostname>Orbit-Test</hostname>
<uniqueid>72f23390-2976-4f07-a4d1-4d3e26094e04</uniqueid>
<appversion>7.1.431.0</appversion>
<HttpsPort>47984</HttpsPort><ExternalPort>47989</ExternalPort>
<PairStatus>0</PairStatus><currentgame>0</currentgame>
<state>SUNSHINE_SERVER_FREE</state></root>"""
REJECTION = b'<root status_code="503" status_message="OTP auth not available."/>'
PIN = "0013"
PASSPHRASE = "0123456789ABCDEF0123456789ABCDEF"


def valid_request(query):
    args = parse_qs(query)
    salt = args.get("salt", [""])[0]
    if not re.fullmatch("[0-9A-Fa-f]{32}", salt):
        return False
    expected = hashlib.sha256((PIN + salt + PASSPHRASE).encode()).hexdigest().upper()
    return (
        args.get("phrase") == ["getservercert"]
        and args.get("otpauth") == [expected]
        and len(args.get("clientcert", [""])[0]) > 128
    )


class InviteStub(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        # Never log query strings, certificate material or device names.
        pass

    def do_GET(self):
        url = urlsplit(self.path)
        if url.path == "/serverinfo":
            print("GET serverinfo (unpaired)")
            data = INFO
        elif url.path == "/pair":
            self.server.valid = valid_request(url.query)
            data = REJECTION
        else:
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header("Content-Type", "application/xml")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


if __name__ == "__main__":
    with HTTPServer(("127.0.0.1", 47989), InviteStub) as server:
        print("Import otp_unavailable.png on the isolated Android Emulator.", flush=True)
        deadline = time.monotonic() + 120
        server.valid = None
        while server.valid is None and time.monotonic() < deadline:
            server.timeout = max(0, deadline - time.monotonic())
            server.handle_request()
        if server.valid is None:
            raise SystemExit("No pairing request within 120 s")
        if not server.valid:
            raise SystemExit("Unexpected pairing request")
        print("PASS getservercert, OTP digest matches synthetic QR, client certificate present")
        print("Mock OTP unavailable response only. No successful pairing or streaming.")
