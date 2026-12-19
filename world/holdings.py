"""Accession public works and manage their availability from the server only."""

import argparse
import hashlib
import sqlite3
from contextlib import closing
from pathlib import Path

from world.media import paths
from world.related import preview


def original_digest(original: Path) -> str:
    with original.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def _index(db: sqlite3.Connection, artifact_id: int, digest: str, thumbnail: Path) -> None:
    db.execute('INSERT INTO public_fingerprints(artifact_id, sha256, preview) VALUES (?, ?, ?)',
               (artifact_id, digest, preview(thumbnail)))


def backfill(db: sqlite3.Connection, root: Path) -> None:
    # Include suspended holdings. Never inspect unconfirmed private or revocable
    # originals, nor skip a missing file and silently permit duplicate uploads.
    missing = db.execute('''
        SELECT h.artifact_id, s.storage_key FROM public_holdings h
        JOIN artifacts a ON a.id = h.artifact_id JOIN assets s ON s.id = a.asset_id
        LEFT JOIN public_fingerprints f ON f.artifact_id = h.artifact_id
        WHERE f.artifact_id IS NULL
    ''').fetchall()
    for artifact_id, key in missing:
        original, thumbnail = paths(root, key)
        _index(db, artifact_id, original_digest(original), thumbnail)


def contribute(db: sqlite3.Connection, artifact_id: int, digest: str, thumbnail: Path) -> None:
    # The enclosing upload/confirmation transaction also owns the collection entry.
    db.execute('INSERT INTO public_holdings(artifact_id) VALUES (?)', (artifact_id,))
    _index(db, artifact_id, digest, thumbnail)
    db.execute('UPDATE artifacts SET is_public = 1 WHERE id = ?', (artifact_id,))


def collect(db: sqlite3.Connection, user_id: int, artifact_id: int) -> int:
    db.execute('''INSERT INTO collection_entries(user_id, artifact_id) VALUES (?, ?)
                  ON CONFLICT(user_id, artifact_id) DO NOTHING''', (user_id, artifact_id))
    return db.execute('SELECT id FROM collection_entries WHERE user_id=? AND artifact_id=?',
                      (user_id, artifact_id)).fetchone()[0]


def main(argv=None) -> None:
    from world.db import connect

    parser = argparse.ArgumentParser(description='在 World 服务端下架或恢复公共馆藏，不操作私人藏品。')
    parser.add_argument('action', choices=('suspend', 'restore'))
    parser.add_argument('directory', type=Path, help='已启用公共馆藏的 World 数据目录')
    parser.add_argument('artifact_id', type=int, help='藏品编号，不是个人收藏编号')
    args = parser.parse_args(argv)
    path = args.directory / 'world.db'
    if not path.is_file() or (args.directory / 'meme_vault.db').exists():
        parser.error('请选择已有的 World 数据目录。')
    with closing(connect(path)) as db, db:
        if not db.execute("SELECT 1 FROM sqlite_schema WHERE type='table' AND name='public_holdings'").fetchone():
            parser.error('请先使用新版 World 初始化馆藏功能。')
        changed = db.execute('''UPDATE artifacts SET is_public = ? WHERE id = ?
                                AND EXISTS (SELECT 1 FROM public_holdings WHERE artifact_id = artifacts.id)''',
                             (args.action == 'restore', args.artifact_id))
        if not changed.rowcount:
            parser.error('此编号不属于公共馆藏。')
    print(f"公共馆藏 #{args.artifact_id} 已{'恢复' if args.action == 'restore' else '下架'}。")


if __name__ == '__main__':
    main()
