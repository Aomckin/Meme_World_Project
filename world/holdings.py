"""Accession public works and manage their availability from the server only."""

import argparse
import sqlite3
from contextlib import closing
from pathlib import Path

from world.db import connect


def contribute(db: sqlite3.Connection, artifact_id: int) -> None:
    # The enclosing upload/confirmation transaction also owns the collection entry.
    db.execute('INSERT INTO public_holdings(artifact_id) VALUES (?)', (artifact_id,))
    db.execute('UPDATE artifacts SET is_public = 1 WHERE id = ?', (artifact_id,))


def main(argv=None) -> None:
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
