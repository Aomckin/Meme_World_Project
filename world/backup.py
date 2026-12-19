"""Offline World snapshots. Both paths are explicit; never use the app's defaults."""

import argparse
import hashlib
import json
import re
import shutil
import sqlite3
import stat
import tempfile
from contextlib import closing
from pathlib import Path

from .db import SCHEMA


FORMAT = "meme-world-v1"


def _check_path(path: Path, *, directory: bool = False) -> None:
    info = path.lstat()
    expected = stat.S_ISDIR if directory else stat.S_ISREG
    if not expected(info.st_mode) or getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
        raise ValueError(f"拒绝链接或类型不符的路径：{path}")


def _digest(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def _check_world(db: sqlite3.Connection) -> None:
    # Compare against the local schema, not just a plausible database filename.
    columns = "SELECT m.name, p.name FROM sqlite_schema m, pragma_table_info(m.name) p WHERE m.type='table'"
    with closing(sqlite3.connect(":memory:")) as reference:
        reference.executescript(SCHEMA)
        current = set(reference.execute(columns))
        before_memes = {row for row in current if row[0] not in ('memes', 'meme_memberships', 'artifact_versions')}
        before_fingerprints = {row for row in before_memes if row[0] not in ('public_fingerprints', 'holding_links')}
        before_holdings = {row for row in before_fingerprints if row[0] != 'public_holdings'}
        legacy = {row for row in before_holdings if row[0] != 'museum_profiles'}
        if set(db.execute(columns)) not in (current, before_memes, before_fingerprints, before_holdings, legacy):
            raise ValueError("不是兼容的 World 数据库")
    if db.execute("PRAGMA integrity_check").fetchall() != [("ok",)] or db.execute("PRAGMA foreign_key_check").fetchone():
        raise ValueError("World 数据库完整性检查失败")


def _snapshot(source: Path, target: Path) -> None:
    with closing(sqlite3.connect(source.as_uri() + "?mode=ro", uri=True)) as db:
        _check_world(db)
        with closing(sqlite3.connect(target)) as snapshot:
            db.backup(snapshot)
            snapshot.execute("PRAGMA journal_mode=DELETE")
            snapshot.execute("DELETE FROM sessions")
            snapshot.commit()


def _transfer(source: Path, target: Path, *, restoring: bool) -> None:
    _check_path(source, directory=True)
    source = source.resolve(strict=True)
    _check_path(target.parent, directory=True)
    target = target.parent.resolve(strict=True) / target.name
    if target.is_relative_to(source) or target.exists() or target.is_symlink():
        raise ValueError("目标必须是来源目录之外、尚不存在的新目录")
    _check_path(source / "world.db")
    _check_path(source / "media", directory=True)

    # Only publish the directory after validating the actual bytes on disk.
    with tempfile.TemporaryDirectory(dir=target.parent, prefix=".world-") as temp:
        stage = Path(temp) / "snapshot"
        stage.mkdir(mode=0o700)
        (stage / "media").mkdir()
        database = stage / "world.db"
        if restoring:
            _check_path(source / "manifest.json")
            manifest = json.loads((source / "manifest.json").read_text(encoding="utf-8"))
            if not isinstance(manifest, dict) or not isinstance(manifest.get("sha256"), dict):
                raise ValueError("无效的 World 备份清单")
            shutil.copyfile(source / "world.db", database)
        else:
            _snapshot(source / "world.db", database)

        hashes = {"world.db": _digest(database)}
        if restoring and hashes["world.db"] != manifest["sha256"].get("world.db"):
            raise ValueError("world.db 校验失败")
        with closing(sqlite3.connect(database)) as db:
            _check_world(db)
            assets = db.execute("SELECT storage_key, byte_size FROM assets").fetchall()
            if restoring:
                db.execute("DELETE FROM sessions")
                db.commit()

        for key, size in assets:
            if not isinstance(key, str) or not re.fullmatch(r"[0-9a-f]{32}", key):
                raise ValueError("无效的 World 媒体键")
            for ext in ("media", "png"):
                name = f"media/{key}.{ext}"
                path = source / name
                _check_path(path)
                length = path.stat().st_size
                if not length or (ext == "media" and length != size):
                    raise ValueError(f"媒体大小错误：{name}")
                shutil.copyfile(path, stage / name)
                hashes[name] = _digest(stage / name)
                if not restoring and hashes[name] != _digest(path):
                    raise ValueError(f"媒体复制校验失败：{name}")

        expected = {"format": FORMAT, "sha256": hashes}
        if restoring:
            if manifest != expected:
                raise ValueError("媒体或清单校验失败")
        else:
            (stage / "manifest.json").write_text(json.dumps(expected, indent=2, sort_keys=True), encoding="utf-8")
        stage.rename(target)


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(description="离线备份或恢复 World；请先停止写入。")
    parser.add_argument("action", choices=("create", "restore"))
    parser.add_argument("source", type=Path, help="World 数据目录或备份目录")
    parser.add_argument("target", type=Path, help="父目录已存在的新目录")
    args = parser.parse_args(argv)
    try:
        _transfer(args.source, args.target, restoring=args.action == "restore")
    except (OSError, sqlite3.Error, ValueError) as error:
        parser.error(str(error))
    print(f"{args.action} OK: {args.target}")


if __name__ == "__main__":
    main()
