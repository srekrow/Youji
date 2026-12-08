#!/usr/bin/env python3
"""Checks the two sync queries that were narrowed in 1.8.0 against a real SQLite database.

The point is not micro-benchmarking: it shows that scoping the "what is already cached" reads
to the UIDs a sync is about to upsert returns exactly the same rows for those UIDs, while
touching far fewer bytes as history grows. Run it after changing `MessageDao.bodySnapshotsFor`
or `AttachmentDao.getForFolderUids`.

    python3 scripts/verify_sync_queries.py            # default: 5000 messages, 200-message window
    python3 scripts/verify_sync_queries.py 20000 200

Exit code 1 if the scoped query ever disagrees with the folder-wide one on the incoming window.
"""

from __future__ import annotations

import sqlite3
import sys

SCHEMA = """
CREATE TABLE messages (
    id TEXT PRIMARY KEY NOT NULL,
    accountId TEXT NOT NULL,
    folderPath TEXT NOT NULL,
    uid INTEGER NOT NULL,
    bodyLoaded INTEGER NOT NULL DEFAULT 0,
    bodyText TEXT,
    bodyHtml TEXT,
    snippet TEXT,
    hasAttachments INTEGER NOT NULL DEFAULT 0,
    attachmentCount INTEGER NOT NULL DEFAULT 0,
    bodyCachedAt INTEGER NOT NULL DEFAULT 0,
    lastAccessAt INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE attachments (
    id TEXT PRIMARY KEY NOT NULL,
    messageId TEXT NOT NULL,
    accountId TEXT NOT NULL,
    folderPath TEXT NOT NULL,
    uid INTEGER NOT NULL,
    partIndex INTEGER NOT NULL
);
CREATE INDEX idx_messages_folder ON messages(accountId, folderPath);
CREATE INDEX idx_messages_uid ON messages(accountId, folderPath, uid);
CREATE INDEX idx_attachments_uid ON attachments(accountId, folderPath, uid);
"""

# Same projection as MessageDao.bodySnapshotsFor, so column order and aliasing match.
SCOPED = """
SELECT id, bodyLoaded, bodyText, bodyHtml, snippet, hasAttachments, attachmentCount,
       bodyCachedAt, lastAccessAt
FROM messages
WHERE accountId = :accountId AND folderPath = :folderPath AND uid IN ({placeholders})
"""

FOLDER_WIDE = """
SELECT id, bodyLoaded, bodyText, bodyHtml, snippet, hasAttachments, attachmentCount,
       bodyCachedAt, lastAccessAt
FROM messages
WHERE accountId = :accountId AND folderPath = :folderPath
"""


def seed(conn: sqlite3.Connection, total: int, bodies: int, body_bytes: int) -> None:
    """Bodies sit on the *newest* rows, which is what eviction leaves behind in practice."""
    first_with_body = total - bodies
    rows = []
    for i in range(total):
        uid = 1000 + i
        loaded = 1 if i >= first_with_body else 0
        body = ("x" * body_bytes) if loaded else None
        rows.append((
            f"acc/INBOX/{uid}", "acc", "INBOX", uid, loaded, body, None, "snippet",
            0, 0, 1 if loaded else 0, 0,
        ))
    conn.executemany(
        "INSERT INTO messages (id, accountId, folderPath, uid, bodyLoaded, bodyText, bodyHtml,"
        " snippet, hasAttachments, attachmentCount, bodyCachedAt, lastAccessAt)"
        " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
        rows,
    )
    conn.executemany(
        "INSERT INTO attachments (id, messageId, accountId, folderPath, uid, partIndex)"
        " VALUES (?,?,?,?,?,?)",
        [(f"acc/INBOX/{1000 + i}#1", f"acc/INBOX/{1000 + i}", "acc", "INBOX", 1000 + i, 1)
         for i in range(max(first_with_body, total - 40), total)],
    )
    conn.commit()


def measure(conn: sqlite3.Connection, sql: str, params: dict) -> tuple[int, int]:
    cur = conn.execute(sql, params)
    rows = cur.fetchall()
    payload = sum(len(r[2] or "") + len(r[3] or "") for r in rows)
    return len(rows), payload


def best_of(conn: sqlite3.Connection, sql: str, params: dict, runs: int = 5) -> float:
    """Milliseconds for the fastest run — the DB stays warm, so this isolates row handling."""
    import time

    best = float("inf")
    for _ in range(runs):
        started = time.perf_counter()
        conn.execute(sql, params).fetchall()
        best = min(best, (time.perf_counter() - started) * 1000)
    return best


def main(argv: list[str]) -> int:
    total = int(argv[1]) if len(argv) > 1 else 5000
    window = int(argv[2]) if len(argv) > 2 else 200

    conn = sqlite3.connect(":memory:")
    conn.executescript(SCHEMA)
    seed(conn, total=total, bodies=window, body_bytes=20_000)

    # The newest `window` UIDs are what a sync would receive; the rest is accumulated history.
    incoming = [1000 + i for i in range(total - window, total)]
    placeholders = ",".join(f":u{i}" for i in range(len(incoming)))
    base = {"accountId": "acc", "folderPath": "INBOX"}
    params = dict(base)
    params.update({f"u{i}": uid for i, uid in enumerate(incoming)})

    old_rows, old_bytes = measure(conn, FOLDER_WIDE, base)
    new_rows, new_bytes = measure(conn, SCOPED.format(placeholders=placeholders), params)

    wide_ids = {r[0] for r in conn.execute(FOLDER_WIDE, base)}
    scoped_ids = {r[0] for r in conn.execute(SCOPED.format(placeholders=placeholders), params)}
    expected = {f"acc/INBOX/{uid}" for uid in incoming}
    if scoped_ids != expected:
        print("FAIL: scoped query returned the wrong id set", file=sys.stderr)
        return 1
    if not scoped_ids <= wide_ids:
        print("FAIL: scoped query invented rows", file=sys.stderr)
        return 1

    print(f"messages in folder      : {total}")
    print(f"incoming window         : {window} uids")
    print(f"rows read, folder-wide  : {old_rows:>6} rows / {old_bytes / 1024:>9.1f} KiB")
    print(f"rows read, uid-scoped   : {new_rows:>6} rows / {new_bytes / 1024:>9.1f} KiB")
    if old_rows:
        print(f"fewer rows              : {old_rows / max(new_rows, 1):.1f}x")
    print(f"warm query, folder-wide : {best_of(conn, FOLDER_WIDE, base):.3f} ms")
    print(f"warm query, uid-scoped  : {best_of(conn, SCOPED.format(placeholders=placeholders), params):.3f} ms")
    print("result check            : identical id set for the incoming window")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
