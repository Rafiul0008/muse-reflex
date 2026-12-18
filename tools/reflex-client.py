#!/usr/bin/env python3
"""Fast Muse Reflex client: one persistent HTTP connection, reused.
Usage:
  reflex-client.py health|screen|ocr
  reflex-client.py watch [timeout_ms]        # v6+ long-poll, one trip
  reflex-client.py screenshot [outfile] [query]  # e.g. w=600&q=50 (v6+)
  reflex-client.py plan '<json steps>'       # e.g. '[{"type":"tap_xy","x":1,"y":2}]'
Prints elapsed seconds to stderr. Token from REFLEX_TOKEN env; host/port from REFLEX_HOST/REFLEX_PORT (defaults 127.0.0.1:8765)."""
import http.client, json, os, socket, sys, threading, time

TOKEN = os.environ["REFLEX_TOKEN"]
HOST = os.environ.get("REFLEX_HOST", "127.0.0.1")
PORT = int(os.environ.get("REFLEX_PORT", "8765"))

class Reflex:
    def __init__(self):
        self.conn = None
    def request(self, method, path, body=None):
        for attempt in (1, 2):
            try:
                if self.conn is None:
                    self.conn = http.client.HTTPConnection(HOST, PORT, timeout=130)
                headers = {"Authorization": f"Bearer {TOKEN}", "Connection": "keep-alive"}
                data = None
                if body is not None:
                    data = json.dumps(body).encode()
                    headers["Content-Type"] = "application/json"
                t0 = time.time()
                self.conn.request(method, path, body=data, headers=headers)
                resp = self.conn.getresponse()
                payload = resp.read()
                elapsed = time.time() - t0
                if resp.will_close:
                    self.conn.close(); self.conn = None
                return resp.status, payload, elapsed
            except Exception:
                if self.conn:
                    try: self.conn.close()
                    except Exception: pass
                    self.conn = None
                if attempt == 2:
                    raise


    # ---- Freefall-style streaming helpers ----
    def stream_frames(self, timeout_ms=12000, w=700, q=55, interval_ms=300,
                      max_frames=100, min_change=0.001):
        """Yield dicts {seq, ts, hash, changed, capture_ms, jpeg, recv_at}
        for change-gated frames only. Separate connection: the stream
        occupies it until timeout/max_frames, then the server closes."""
        conn = http.client.HTTPConnection(HOST, PORT, timeout=timeout_ms/1000 + 30)
        path = (f"/stream?w={w}&q={q}&interval_ms={interval_ms}"
                f"&timeout_ms={timeout_ms}&max_frames={max_frames}"
                f"&min_change={min_change}")
        conn.request("GET", path, headers={
            "Authorization": f"Bearer {TOKEN}", "Connection": "close"})
        resp = conn.getresponse()
        if resp.status != 200:
            raise RuntimeError(f"stream {resp.status}: {resp.read()[:200]}")
        try:
            while True:
                line = resp.readline()
                if not line:
                    break
                line = line.strip()
                if line == b"--reflexframe--":
                    break
                if line != b"--reflexframe":
                    continue
                headers = {}
                while True:
                    h = resp.readline()
                    if not h or h in (b"\r\n", b"\n"):
                        break
                    k, _, v = h.decode(errors="replace").partition(":")
                    headers[k.strip().lower()] = v.strip()
                length = int(headers.get("content-length", "0"))
                jpeg = resp.read(length)
                resp.readline()  # trailing CRLF
                yield {
                    "seq": int(headers.get("x-frame-seq", "0")),
                    "ts": int(headers.get("x-frame-ts", "0")),
                    "hash": headers.get("x-frame-hash", ""),
                    "changed": float(headers.get("x-changed", "0")),
                    "capture_ms": int(headers.get("x-capture-ms", "0")),
                    "jpeg": jpeg,
                    "recv_at": time.time(),
                }
        finally:
            conn.close()

    def lines(self, commands, continue_on_error=False, dry_run=False,
              confirm=False, endpoint="/lines", extra_query=None):
        """Duplex line streaming: each command is sent as its own chunk
        and executed on the tablet as soon as the line lands; results
        are yielded as NDJSON dicts as they arrive. `commands` may be
        an iterable/generator — line N+1 need not exist when line N runs."""
        query = []
        if continue_on_error: query.append("continue_on_error=1")
        if dry_run: query.append("dry_run=1")
        if confirm: query.append("confirm=1")
        if extra_query: query += extra_query
        path = endpoint + ("?" + "&".join(query) if query else "")
        sock = socket.create_connection((HOST, PORT), timeout=130)
        f = sock.makefile("rb")
        head = (f"POST {path} HTTP/1.1\r\nHost: {HOST}\r\n"
                f"Authorization: Bearer {TOKEN}\r\n"
                "Content-Type: text/plain; charset=utf-8\r\n"
                "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n")
        sock.sendall(head.encode())
        send_error = []
        def sender():
            try:
                for cmd in commands:
                    data = (cmd.rstrip("\n") + "\n").encode()
                    sock.sendall(f"{len(data):x}\r\n".encode() + data + b"\r\n")
                sock.sendall(b"0\r\n\r\n")
            except Exception as e:  # surfaced after results drain
                send_error.append(e)
        t = threading.Thread(target=sender, daemon=True)
        t.start()
        # status line + headers
        status = f.readline().decode(errors="replace").strip()
        if " 200 " not in status:
            raise RuntimeError(f"{endpoint} {status}")
        while True:
            h = f.readline()
            if not h or h in (b"\r\n", b"\n"):
                break
        buf = b""
        try:
            while True:
                size_line = f.readline()
                if not size_line:
                    break
                try:
                    size = int(size_line.split(b";")[0].strip(), 16)
                except ValueError:
                    break
                if size == 0:
                    break
                buf += f.read(size)
                f.readline()  # trailing CRLF
                while b"\n" in buf:
                    raw, buf = buf.split(b"\n", 1)
                    if raw.strip():
                        yield json.loads(raw)
        finally:
            t.join(timeout=5)
            sock.close()
        if send_error:
            raise send_error[0]

    def planner(self, commands, **kw):
        """Planner Mode: whole plan sent line-by-line, each line runs
        as it lands; wait_text/wait_changed readiness on-device."""
        return self.lines(commands, endpoint="/planner", **kw)

    def session(self, commands, frames=True, w=700, q=55,
                interval_ms=300, **kw):
        """Continuous Session: one connection; yields frame events
        ({event:frame, jpeg_b64,...}) interleaved with command results."""
        extra = [f"frames={1 if frames else 0}", f"w={w}", f"q={q}",
                 f"interval_ms={interval_ms}"]
        return self.lines(commands, endpoint="/session",
                          extra_query=extra, **kw)

    def wait_ready(self, text=None, since_hash=None, expect_package=None,
                   timeout_ms=5000, poll_ms=100):
        """Fast Wait: on-device readiness polling, no fixed sleep."""
        body = {"timeout_ms": timeout_ms, "poll_ms": poll_ms}
        if text: body["text"] = text
        if since_hash: body["since_hash"] = since_hash
        if expect_package: body["expect_package"] = expect_package
        status, payload, dt = self.request("POST", "/wait", body)
        return status, json.loads(payload), dt

    def instant(self, command, dry_run=False, confirm=False):
        status, payload, dt = self.request(
            "POST", "/instant",
            {"command": command, "dry_run": dry_run, "confirm": confirm})
        return status, json.loads(payload), dt

    def check(self, text=None, since_hash=None, expect_package=None):
        body = {}
        if text: body["text"] = text
        if since_hash: body["since_hash"] = since_hash
        if expect_package: body["expect_package"] = expect_package
        status, payload, dt = self.request("POST", "/check", body)
        return status, json.loads(payload), dt

    def stop(self):
        status, payload, dt = self.request("POST", "/stop", {})
        return status, json.loads(payload), dt

class ReflexPool:
    """Parallel keep-alive connections: OCR throughput scales ~4x
    (measured 2026-12-17: 1 conn ~39/min, 4 conns ~163/min)."""
    def __init__(self, n=4):
        import concurrent.futures, queue
        self.clients = queue.Queue()
        for _ in range(n): self.clients.put(Reflex())
        self.pool = concurrent.futures.ThreadPoolExecutor(n)
    def _run(self, method, path, body):
        c = self.clients.get()
        try: return c.request(method, path, body)
        finally: self.clients.put(c)
    def request(self, method, path, body=None):
        return self.pool.submit(self._run, method, path, body)
    def ocr_many(self, count):
        futs = [self.request("GET", "/ocr") for _ in range(count)]
        return [f.result() for f in futs]

if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "health"
    r = Reflex()
    if cmd in ("health", "screen", "ocr"):
        status, payload, dt = r.request("GET", "/" + cmd)
        print(payload.decode(errors="replace"))
    elif cmd == "watch":
        timeout = int(sys.argv[2]) if len(sys.argv) > 2 else 10000
        status, payload, dt = r.request("GET", f"/watch?timeout_ms={timeout}&interval_ms=300")
        print(payload.decode(errors="replace"))
    elif cmd == "screenshot":
        out = sys.argv[2] if len(sys.argv) > 2 else "/tmp/reflex-shot.jpg"
        query = ("?" + sys.argv[3]) if len(sys.argv) > 3 else ""
        status, payload, dt = r.request("GET", "/screenshot" + query)
        open(out, "wb").write(payload)
        print(f"{out} {len(payload)} bytes")
    elif cmd == "plan":
        steps = json.loads(sys.argv[2])
        status, payload, dt = r.request("POST", "/plan", {"steps": steps})
        print(payload.decode(errors="replace"))
    elif cmd == "stream":
        timeout = int(sys.argv[2]) if len(sys.argv) > 2 else 6000
        status, dt = 200, 0.0
        t0 = time.time()
        for fr in r.stream_frames(timeout_ms=timeout):
            print(f"seq={fr['seq']} ts={fr['ts']} changed={fr['changed']:.4f} "
                  f"capture_ms={fr['capture_ms']} bytes={len(fr['jpeg'])} "
                  f"at={fr['recv_at']-t0:.2f}s")
        dt = time.time() - t0
    elif cmd == "lines":
        status, dt = 200, 0.0
        t0 = time.time()
        cmds = sys.argv[2].split(";") if len(sys.argv) > 2 else sys.stdin.read().splitlines()
        for res in r.lines(cmds):
            print(json.dumps(res))
        dt = time.time() - t0
    elif cmd == "instant":
        status, res, dt = r.instant(" ".join(sys.argv[2:]))
        print(json.dumps(res))
    elif cmd == "check":
        status, res, dt = r.check(text=" ".join(sys.argv[2:]) or None)
        print(json.dumps(res))
    elif cmd == "stop":
        status, res, dt = r.stop()
        print(json.dumps(res))
    else:
        sys.exit(f"unknown command {cmd}")
    print(f"[{cmd} {status} {dt:.2f}s]", file=sys.stderr)
