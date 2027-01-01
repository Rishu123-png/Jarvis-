"""Caller history: who JARVIS has talked to, and what was said.

SQLite via the standard library. This is the memory the call brain reads before
a conversation, so JARVIS talks to family like family — it remembers last time.
"""
import json
import sqlite3
import threading
import time
from dataclasses import dataclass


@dataclass
class Caller:
    phone: str
    name: str = ""
    relation: str = ""          # papa, mummy, bhai, customer, ...
    lang: str = "hinglish"
    notes: str = ""
    allow_brain: bool = False   # explicit opt-in to free AI conversation


class HistoryStore:
    def __init__(self, path=":memory:"):
        self._conn = sqlite3.connect(path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._lock = threading.Lock()
        with self._lock, self._conn:
            self._conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS callers(
                  phone TEXT PRIMARY KEY, name TEXT, relation TEXT,
                  lang TEXT, notes TEXT, allow_brain INTEGER DEFAULT 0);
                CREATE TABLE IF NOT EXISTS calls(
                  id INTEGER PRIMARY KEY AUTOINCREMENT, phone TEXT,
                  direction TEXT, script_id TEXT, summary TEXT,
                  transcript TEXT, outcome TEXT,
                  started_at REAL, ended_at REAL);
                """
            )

    # -- callers -----------------------------------------------------------
    def upsert_caller(self, c: Caller) -> Caller:
        with self._lock, self._conn:
            self._conn.execute(
                """INSERT INTO callers(phone, name, relation, lang, notes, allow_brain)
                   VALUES (?, ?, ?, ?, ?, ?)
                   ON CONFLICT(phone) DO UPDATE SET
                     name=excluded.name, relation=excluded.relation,
                     lang=excluded.lang, notes=excluded.notes,
                     allow_brain=excluded.allow_brain""",
                (c.phone, c.name, c.relation, c.lang, c.notes, 1 if c.allow_brain else 0),
            )
        return c

    def get_caller(self, phone: str):
        with self._lock:
            row = self._conn.execute(
                "SELECT * FROM callers WHERE phone = ?", (phone,)
            ).fetchone()
        if row is None:
            return None
        return Caller(
            phone=row["phone"], name=row["name"] or "", relation=row["relation"] or "",
            lang=row["lang"] or "hinglish", notes=row["notes"] or "",
            allow_brain=bool(row["allow_brain"]),
        )

    # -- calls -------------------------------------------------------------
    def add_call(self, phone, direction, script_id, summary, transcript, outcome,
                 started_at=None, ended_at=None) -> int:
        started_at = started_at or time.time()
        ended_at = ended_at or time.time()
        with self._lock, self._conn:
            cur = self._conn.execute(
                """INSERT INTO calls(phone, direction, script_id, summary,
                                     transcript, outcome, started_at, ended_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                (phone, direction, script_id, summary,
                 json.dumps(transcript, ensure_ascii=False), outcome,
                 started_at, ended_at),
            )
            return int(cur.lastrowid)

    def last_summaries(self, phone: str, n: int = 3):
        """Newest first: [{summary, outcome, when}, ...]"""
        with self._lock:
            rows = self._conn.execute(
                "SELECT summary, outcome, ended_at FROM calls WHERE phone = ? "
                "ORDER BY ended_at DESC LIMIT ?",
                (phone, n),
            ).fetchall()
        return [
            {"summary": r["summary"], "outcome": r["outcome"], "when": r["ended_at"]}
            for r in rows
        ]

    def recent_calls(self, phone: str, n: int = 20):
        with self._lock:
            rows = self._conn.execute(
                "SELECT * FROM calls WHERE phone = ? ORDER BY ended_at DESC LIMIT ?",
                (phone, n),
            ).fetchall()
        out = []
        for r in rows:
            out.append({
                "id": r["id"], "phone": r["phone"], "direction": r["direction"],
                "script_id": r["script_id"], "summary": r["summary"],
                "outcome": r["outcome"], "started_at": r["started_at"],
                "ended_at": r["ended_at"],
                "transcript": json.loads(r["transcript"] or "[]"),
            })
        return out

    def call_count(self, phone: str) -> int:
        with self._lock:
            row = self._conn.execute(
                "SELECT COUNT(*) AS n FROM calls WHERE phone = ?", (phone,)
            ).fetchone()
        return int(row["n"])
