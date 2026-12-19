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


def versions(db: sqlite3.Connection, artifact_id: int) -> list[dict]:
    """Only expose files shared by two currently available public holdings."""
    rows = db.execute('''
        SELECT primary_id, source_id, primary_title, source_title, contributor, confirmed_at,
               media_type, width, height, byte_size
        FROM available_versions WHERE primary_id=:aid OR source_id=:aid ORDER BY source_id
    ''', {'aid': artifact_id})
    return [dict(row) for row in rows]


def manage_version(db: sqlite3.Connection, primary: int, source: int, *, detach: bool) -> None:
    if detach:
        removed = db.execute('''DELETE FROM artifact_versions WHERE artifact_id=?
                                AND asset_id=(SELECT asset_id FROM artifacts WHERE id=?)''', (primary, source))
        if not removed.rowcount:
            raise ValueError('这两件馆藏没有已确认的文件版本关系。')
        return
    if primary == source:
        raise ValueError('不能把主文件登记为自己的其他版本。')
    # Preserve all existing IDs, collections and links. No chains, cycles or silent reparenting.
    works = db.execute('''SELECT a.id FROM artifacts a JOIN public_holdings h ON h.artifact_id=a.id
                          WHERE a.is_public AND a.id IN (?, ?)''', (primary, source)).fetchall()
    if len(works) != 2:
        raise ValueError('只允许确认两件在架公共馆藏的文件。')
    candidate = db.execute('''SELECT 1 FROM holding_links WHERE kind='version_candidate'
                              AND source_id=? AND target_id=?''', (source, primary)).fetchone()
    if not candidate:
        raise ValueError('请先从候选作品向主作品标注版本候选，再由服务端核实。')
    conflict = db.execute('''SELECT 1 FROM artifact_versions v JOIN artifacts a ON a.asset_id=v.asset_id
                             WHERE a.id IN (?, ?) OR v.artifact_id=?''', (primary, source, source)).fetchone()
    if conflict:
        raise ValueError('文件已登记，或存在嵌套版本。请先核对现有版本关系。')
    db.execute('''INSERT INTO artifact_versions(artifact_id, asset_id)
                  SELECT ?, asset_id FROM artifacts WHERE id=?''', (primary, source))


def main(argv=None) -> None:
    from world.db import connect

    parser = argparse.ArgumentParser(description='World 服务端：管理公共馆藏上下架和文件版本。')
    parser.add_argument('action', choices=('suspend', 'restore', 'attach-version', 'detach-version'))
    parser.add_argument('directory', type=Path, help='已启用公共馆藏的 World 数据目录')
    parser.add_argument('artifact_id', type=int, help='主藏品编号，不是个人收藏编号')
    parser.add_argument('source_id', nargs='?', type=int, help='仅版本操作：候选文件的来源藏品编号')
    args = parser.parse_args(argv)
    version_action = args.action in ('attach-version', 'detach-version')
    if version_action != (args.source_id is not None):
        parser.error('上下架需要一个藏品编号；版本操作依次需要主藏品和候选藏品两个编号。')
    path = args.directory / 'world.db'
    if not path.is_file() or (args.directory / 'meme_vault.db').exists():
        parser.error('请选择已有的 World 数据目录。')
    with closing(connect(path)) as db, db:
        if not db.execute("SELECT 1 FROM sqlite_schema WHERE type='table' AND name='public_holdings'").fetchone():
            parser.error('请先使用新版 World 初始化馆藏功能。')
        if version_action:
            if not db.execute("SELECT 1 FROM sqlite_schema WHERE type='table' AND name='artifact_versions'").fetchone():
                parser.error('请先使用新版 World 初始化文件版本功能。')
            db.execute('BEGIN IMMEDIATE')
            detach = args.action == 'detach-version'
            try:
                manage_version(db, args.artifact_id, args.source_id, detach=detach)
            except ValueError as error:
                parser.error(str(error))
            message = f"公共馆藏 #{args.artifact_id} 已{'解除' if detach else '登记'}来自 #{args.source_id} 的文件版本。"
        else:
            changed = db.execute('''UPDATE artifacts SET is_public = ? WHERE id = ?
                                    AND EXISTS (SELECT 1 FROM public_holdings WHERE artifact_id = artifacts.id)''',
                                 (args.action == 'restore', args.artifact_id))
            if not changed.rowcount:
                parser.error('此编号不属于公共馆藏。')
            message = f"公共馆藏 #{args.artifact_id} 已{'恢复' if args.action == 'restore' else '下架'}。"
    print(message)


if __name__ == '__main__':
    main()
