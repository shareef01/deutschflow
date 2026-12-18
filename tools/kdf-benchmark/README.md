# KDF benchmark

Open `index.html` in the phone's browser (serve it with `python3 -m http.server` from this folder and
browse to the computer's LAN address, or `adb push` it and open it as a file; WebCrypto needs a secure
context, and `localhost` or `file://` qualify, a bare LAN IP over http does not, so prefer
`adb reverse tcp:8000 tcp:8000` and open `http://localhost:8000`).

Tap Run, copy the JSON. The backup format stays at 210,000 iterations unless `meets600kRule` is true on a
physical phone of the target class. Headless-Chromium numbers from a development machine do not count.
