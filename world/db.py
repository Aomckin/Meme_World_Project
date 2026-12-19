import hashlib
import os
import secrets
import sqlite3
from contextlib import closing
from pathlib import Path

SCHEMA = """
CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY,
    username TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    salt TEXT NOT NULL,
    password_hash TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS museums (
    id INTEGER PRIMARY KEY,
    owner_id INTEGER NOT NULL UNIQUE REFERENCES users(id),
    name TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS museum_profiles (
    museum_id INTEGER PRIMARY KEY REFERENCES museums(id),
    introduction TEXT NOT NULL DEFAULT '',
    is_public INTEGER NOT NULL DEFAULT 0 CHECK (is_public IN (0, 1))
);
CREATE TABLE IF NOT EXISTS sessions (
    token_hash TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    expires_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS assets (
    id INTEGER PRIMARY KEY,
    storage_key TEXT NOT NULL UNIQUE,
    media_type TEXT NOT NULL,
    width INTEGER NOT NULL,
    height INTEGER NOT NULL,
    byte_size INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS artifacts (
    id INTEGER PRIMARY KEY,
    owner_id INTEGER NOT NULL REFERENCES users(id),
    asset_id INTEGER NOT NULL UNIQUE REFERENCES assets(id),
    title TEXT NOT NULL,
    is_public INTEGER NOT NULL DEFAULT 0 CHECK (is_public IN (0, 1))
);
CREATE TABLE IF NOT EXISTS collection_entries (
    id INTEGER PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id),
    artifact_id INTEGER NOT NULL REFERENCES artifacts(id),
    note TEXT NOT NULL DEFAULT '',
    tags TEXT NOT NULL DEFAULT '',
    UNIQUE (user_id, artifact_id)
);
-- owner_id records the original uploader, not control over a public holding.
-- No row is created retroactively: past permission to display was revocable.
CREATE TABLE IF NOT EXISTS public_holdings (
    artifact_id INTEGER PRIMARY KEY REFERENCES artifacts(id),
    contributed_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- Old public holdings can have identical originals. Keep every identity: only
-- subsequent contributions are deduplicated under the writer transaction.
CREATE TABLE IF NOT EXISTS public_fingerprints (
    artifact_id INTEGER PRIMARY KEY REFERENCES public_holdings(artifact_id),
    sha256 TEXT NOT NULL,
    preview BLOB NOT NULL
);
CREATE INDEX IF NOT EXISTS public_by_sha256 ON public_fingerprints(sha256);
CREATE TABLE IF NOT EXISTS holding_links (
    source_id INTEGER NOT NULL REFERENCES public_holdings(artifact_id),
    target_id INTEGER NOT NULL REFERENCES public_holdings(artifact_id),
    kind TEXT NOT NULL CHECK (kind IN ('version_candidate', 'derived_from', 'same_meme', 'related_to')),
    author_id INTEGER NOT NULL REFERENCES users(id),
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (source_id, target_id, author_id),
    CHECK (source_id != target_id)
);
-- A suspended holding has no privileged uploader. A private work is readable
-- only through its uploader's own, still-present collection entry.
CREATE VIEW IF NOT EXISTS collection_access AS
SELECT c.*, a.is_public, a.owner_id = c.user_id AS is_uploader,
       h.artifact_id IS NOT NULL AS is_holding,
       (a.is_public OR (h.artifact_id IS NULL AND a.owner_id = c.user_id)) AS can_read
FROM collection_entries c JOIN artifacts a ON a.id = c.artifact_id
LEFT JOIN public_holdings h ON h.artifact_id = a.id;
CREATE TABLE IF NOT EXISTS exhibitions (
    id INTEGER PRIMARY KEY,
    museum_id INTEGER NOT NULL REFERENCES museums(id),
    title TEXT NOT NULL,
    introduction TEXT NOT NULL,
    is_public INTEGER NOT NULL DEFAULT 0 CHECK (is_public IN (0, 1))
);
CREATE TABLE IF NOT EXISTS exhibits (
    id INTEGER PRIMARY KEY,
    exhibition_id INTEGER NOT NULL REFERENCES exhibitions(id) ON DELETE CASCADE,
    entry_id INTEGER NOT NULL REFERENCES collection_entries(id) ON DELETE CASCADE,
    position INTEGER NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    plaque TEXT NOT NULL DEFAULT '',
    frame TEXT NOT NULL DEFAULT 'wood' CHECK (frame IN ('wood', 'brass', 'ebony')),
    UNIQUE (exhibition_id, entry_id)
);
CREATE INDEX IF NOT EXISTS exhibits_by_exhibition ON exhibits(exhibition_id, position);
"""


def connect(path: Path) -> sqlite3.Connection:
    db = sqlite3.connect(path, check_same_thread=False)
    db.row_factory = sqlite3.Row
    db.execute("PRAGMA foreign_keys = ON")
    return db


def password_hash(password: str, salt: str) -> str:
    return hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), bytes.fromhex(salt), 600_000
    ).hex()


def session_hash(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def create_member(db: sqlite3.Connection, username: str, password: str, name: str, museum: str) -> tuple[int, int]:
    salt = secrets.token_hex(16)
    user_id = db.execute(
        'INSERT INTO users(username, name, salt, password_hash) VALUES (?, ?, ?, ?)',
        (username, name, salt, password_hash(password, salt)),
    ).lastrowid
    museum_id = db.execute('INSERT INTO museums(owner_id, name) VALUES (?, ?)', (user_id, museum)).lastrowid
    return user_id, museum_id


def initialize(data: Path) -> None:
    from world.holdings import backfill

    if (data / 'meme_vault.db').exists():
        raise ValueError('World 不能使用 Vault 的数据目录，请单独设置 WORLD_DATA_DIR。')
    data.mkdir(parents=True, exist_ok=True)
    (data / "media").mkdir(exist_ok=True)
    with closing(connect(data / "world.db")) as db, db:
        db.executescript(SCHEMA)
        db.execute('BEGIN IMMEDIATE')
        backfill(db, data / 'media')
        for username, name, museum, env, default in (
            ("curator", "策展人", "第一间画廊", "WORLD_CURATOR_PASSWORD", "gallery-a"),
            ("visitor", "访客", "访客的展馆", "WORLD_VISITOR_PASSWORD", "gallery-b"),
        ):
            if db.execute("SELECT 1 FROM users WHERE username = ?", (username,)).fetchone():
                continue
            create_member(db, username, os.getenv(env, default), name, museum)
