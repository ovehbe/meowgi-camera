"""Durable target allocation, resumable ingestion and capture index."""

import datetime as dt
import hashlib
import os
from pathlib import Path
import re
import shutil
import sqlite3
import threading
import time
from contextlib import contextmanager


def identifier(s):
    if not isinstance(s, str) or not re.fullmatch(r"[a-f0-9]{32}", s):
        raise ValueError("Invalid identifier")
    return s


def bounded(n, low, high):
    if type(n) is not int or not low <= n <= high:
        raise ValueError("Invalid number")
    return n


def sync_dir(path):
    fd = os.open(path, os.O_DIRECTORY | os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def file_hash(path):
    with open(path, "rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


class Store:
    def __init__(self, state, root):
        self.root = Path(root)
        self.lock = threading.RLock()
        self.busy = set()
        self.progress = {}
        self.db = sqlite3.connect(Path(state) / "captures.db", check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self.db.executescript("""
          PRAGMA journal_mode=WAL;
          PRAGMA synchronous=FULL;
          CREATE TABLE IF NOT EXISTS sessions (
            device TEXT, sid TEXT, folder TEXT UNIQUE, PRIMARY KEY(device,sid));
          CREATE TABLE IF NOT EXISTS media (
            device TEXT, id TEXT, sid TEXT, seq INTEGER, taken INTEGER,
            ext TEXT, size INTEGER, sha TEXT, path TEXT UNIQUE,
            done INTEGER DEFAULT 0, PRIMARY KEY(device,id));
          CREATE UNIQUE INDEX IF NOT EXISTS session_order ON media(device,sid,seq)
            WHERE sid != '';
        """)

    def reserve(self, device, m):
        key = identifier(m["id"])
        sid = identifier(m["session"]) if m.get("session") else ""
        seq = bounded(m["seq"], 1 if sid else 0, 999999999 if sid else 0)
        taken = bounded(m["taken"], 1, 32503680000000)
        size = bounded(m["size"], 4, 64 * 1024**3)
        sha, ext = m["sha"], m["ext"]
        if ext not in ("jpg", "mp4") or not re.fullmatch("[0-9a-f]{64}", sha):
            raise ValueError("Unknown format")
        if ext == "jpg" and size > 128 * 1024**2:
            raise ValueError("Photo too large")
        args = device, key, sid, seq, taken, ext, size, sha
        with self.lock, self.db:
            row = self.db.execute("SELECT * FROM media WHERE device=? AND id=?", args[:2]).fetchone()
            if row:
                if tuple(row)[:8] != args:
                    raise ValueError("ID already in use")
                return Path(row["path"]), bool(row["done"])
            folder = self.root.expanduser().resolve()
            folder.mkdir(mode=0o700, parents=True, exist_ok=True)
            if sid:
                session = self.db.execute(
                    "SELECT folder FROM sessions WHERE device=? AND sid=?", (device, sid)
                ).fetchone()
                if session:
                    folder = Path(session[0])
                    if folder.is_symlink() or not folder.is_dir():
                        raise ValueError("Restore the session folder")
                else:
                    stamp = dt.datetime.strptime(m["stamp"], "%Y-%m-%d_%H-%M-%S").strftime(
                        "%Y-%m-%d_%H-%M-%S"
                    )
                    sub = folder / stamp
                    if (
                        sub.exists()
                        or self.db.execute(
                            "SELECT 1 FROM sessions WHERE folder=?", (str(sub),)
                        ).fetchone()
                    ):
                        sub = folder / (stamp + "_" + sid[:10])
                    sub.mkdir(mode=0o700)
                    sync_dir(folder)
                    folder = sub
                    self.db.execute("INSERT INTO sessions VALUES(?,?,?)", (device, sid, str(folder)))
                dest = folder / f"{seq:03d}.{ext}"
            else:
                stamp = dt.datetime.fromtimestamp(taken / 1000).strftime("%Y-%m-%d_%H-%M-%S")
                dest = folder / f"{stamp}_{key[:12]}.{ext}"
            if dest.exists() or dest.is_symlink():
                raise FileExistsError("Destination in use")
            self.db.execute("INSERT INTO media VALUES(?,?,?,?,?,?,?,?,?,0)", args + (str(dest),))
            return dest, False

    @contextmanager
    def receive(self, device, m):
        key = device, identifier(m["id"])
        with self.lock:
            if key in self.busy:
                raise RuntimeError("Already receiving")
            self.busy.add(key)
        try:
            path, done = self.reserve(device, m)
            tmp = path.with_name(".meowgi-" + key[1] + ".part")
            if path.is_symlink() or tmp.is_symlink() or path.parent.is_symlink():
                raise ValueError("Unsafe target")
            if path.exists():
                if path.stat().st_size != m["size"] or file_hash(path) != m["sha"]:
                    raise FileExistsError("Stored file changed")
                tmp.unlink(missing_ok=True)
                sync_dir(path.parent)
                if not done:
                    self.complete(key)
                yield path, None, 0
                return
            if done:
                raise ValueError("Previously stored file missing")
            offset = tmp.stat().st_size if tmp.exists() else 0
            if offset > m["size"]:
                tmp.unlink()
                offset = 0
            if shutil.disk_usage(path.parent).free < m["size"] - offset + 16 * 1024**2:
                raise OSError("Disk full")
            self.progress[key] = [path.name, offset, m["size"]]
            with open(tmp, "ab") as out:
                yield path, out, offset
                out.flush()
                os.fsync(out.fileno())
            if tmp.stat().st_size != m["size"]:
                raise EOFError
            with open(tmp, "rb") as f:
                header = f.read(12)
            if (
                file_hash(tmp) != m["sha"]
                or (m["ext"] == "jpg" and not header.startswith(b"\xff\xd8\xff"))
                or (m["ext"] == "mp4" and header[4:8] != b"ftyp")
            ):
                tmp.unlink()
                raise ValueError("Integrity or media header check failed")
            t = m["taken"] / 1000
            os.utime(tmp, (t, t))
            # Atomic no-clobber publication. Retry after a crash verifies an existing target.
            import ctypes

            libc = ctypes.CDLL(None, use_errno=True)
            if libc.renameat2(-100, os.fsencode(tmp), -100, os.fsencode(path), 1) != 0:
                raise OSError(ctypes.get_errno(), "Cannot publish without overwriting")
            sync_dir(path.parent)
            self.complete(key)
        finally:
            with self.lock:
                self.busy.discard(key)
                self.progress.pop(key, None)

    def complete(self, key):
        with self.lock, self.db:
            self.db.execute("UPDATE media SET done=? WHERE device=? AND id=?", (time.time_ns(), *key))

    def items(self, limit=120, session="", device=""):
        with self.lock:
            if session:
                return [
                    dict(i)
                    for i in self.db.execute(
                        "SELECT * FROM media WHERE done>0 AND sid=? AND device=? ORDER BY seq",
                        (identifier(session), identifier(device)),
                    )
                ]
            sql = "SELECT * FROM media WHERE done>0"
            params = []
            if device:
                sql += " AND device=?"
                params.append(identifier(device))
            sql += " ORDER BY taken DESC,done DESC LIMIT ?"
            params.append(bounded(limit, 1, 10000))
            return [dict(i) for i in self.db.execute(sql, params)]

    def groups(self):
        with self.lock:
            return [
                dict(i)
                for i in self.db.execute(
                    "SELECT s.*, count(*) AS n, max(taken) AS latest FROM sessions s JOIN media m "
                    "USING(device,sid) WHERE done>0 GROUP BY device,sid ORDER BY latest DESC"
                )
            ]

    def lookup(self, key):
        with self.lock:
            row = self.db.execute(
                "SELECT * FROM media WHERE done>0 AND id=?", (identifier(key),)
            ).fetchone()
            if not row:
                raise KeyError("Unknown media")
            return dict(row)
