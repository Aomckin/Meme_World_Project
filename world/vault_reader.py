"""Local, read-only projection of Vault works. No Vault imports or original paths."""

import os
import re
import sqlite3
import stat
from contextlib import closing, contextmanager
from pathlib import Path


class VaultReadError(Exception):
    """The library is unavailable or cannot be read consistently."""


class VaultThumbnailNotFound(VaultReadError):
    """No readable thumbnail for this subimage."""


_UNAVAILABLE = "无法安全读取收藏库。"
_MISSING = "缩略图不可用。"
_MAX_ID = 2**63 - 1


def _plain(path: Path, kind):
    info = path.lstat()
    if not kind(info.st_mode) or getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
        raise OSError("不支持链接或特殊文件。")
    return info


def _check_sidecars(path: Path) -> None:
    # immutable ignores recovery and uncheckpointed commits. Never fall back to
    # ordinary WAL access, which may create or update shared memory even in ro mode.
    for suffix in ("-wal", "-shm", "-journal"):
        try:
            path.with_name(path.name + suffix).lstat()
        except FileNotFoundError:
            continue
        raise VaultReadError("收藏库存在 WAL 或事务日志，暂时无法安全读取。")


def _version(path: Path):
    info = _plain(path, stat.S_ISREG)
    _check_sidecars(path)
    with path.open("rb") as source:
        header = source.read(100)  # includes the SQLite change counter
    if not header.startswith(b"SQLite format 3\0") or len(header) != 100:
        raise VaultReadError(_UNAVAILABLE)
    return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns, header


@contextmanager
def _snapshot(data_dir: Path):
    try:
        path = data_dir.resolve(strict=True) / "meme_vault.db"
        before = _version(path)
        uri = path.as_uri() + "?mode=ro&immutable=1"
        with closing(sqlite3.connect(uri, uri=True)) as db:
            db.execute("PRAGMA query_only=ON")
            db.execute("PRAGMA trusted_schema=OFF")
            db.execute("PRAGMA temp_store=MEMORY")
            db.execute("BEGIN")
            yield db
        # immutable does not take SQLite locks. Discard the whole result if a
        # concurrent commit, journal or database replacement was observed.
        if _version(path) != before:
            raise VaultReadError("收藏库在读取期间发生变化，请重试。")
        _check_sidecars(path)
    except (OSError, sqlite3.Error, ValueError, RuntimeError):
        raise VaultReadError(_UNAVAILABLE) from None


def pagination_tokens(current: int, pages: int) -> list[int | None]:
    # Adapted from Meme Vault frontend/src/pagination.ts (MIT, see docs/VAULT-LICENSE.txt).
    if pages <= 7:
        return list(range(1, pages + 1))
    middle = range(max(2, current - 2), min(pages, current + 3))
    tokens = [1]
    for number in (*middle, pages):
        if number - tokens[-1] > 1:
            tokens.append(None)
        tokens.append(number)
    return tokens


class VaultReader:
    def __init__(self, data_dir: str | Path):
        self.data_dir = Path(data_dir)

    def list_page(self, page: int = 1, page_size: int = 24) -> dict:
        if (type(page) is not int or type(page_size) is not int or page < 1
                or not 1 <= page_size <= 100 or (page - 1) * page_size > _MAX_ID):
            raise ValueError("分页参数无效。")
        with _snapshot(self.data_dir) as db:
            total = db.execute("SELECT count(*) FROM memes").fetchone()[0]
            rows = db.execute(
                """
                WITH works AS (
                    SELECT id, vault_id, title FROM memes ORDER BY id DESC LIMIT ? OFFSET ?
                )
                SELECT w.id, w.vault_id, w.title, i.id, i.position FROM works w
                LEFT JOIN meme_images i ON i.meme_id = w.id AND i.vault_id = w.vault_id
                ORDER BY w.id DESC, i.position, i.id
                """,
                (page_size, (page - 1) * page_size),
            )
            items = []
            for work, vault, title, image, position in rows:
                if not items or items[-1]["id"] != work:
                    items.append({"id": work, "vault_id": vault, "title": title, "images": []})
                if image is not None:
                    items[-1]["images"].append({"id": image, "position": position})
        return {"total": total, "page": page, "page_size": page_size, "items": items}

    def thumbnail(self, image_id: int) -> bytes:
        if type(image_id) is not int or not 1 <= image_id <= _MAX_ID:
            raise VaultThumbnailNotFound(_MISSING)
        with _snapshot(self.data_dir) as db:
            row = db.execute(
                """
                SELECT i.thumbnail_path, v.slug, v.storage_path FROM meme_images i
                JOIN memes m ON m.id = i.meme_id AND m.vault_id = i.vault_id
                JOIN vaults v ON v.id = m.vault_id
                WHERE i.id = ?
                """,
                (image_id,),
            ).fetchone()
        if not row or not isinstance(row[0], str):
            raise VaultThumbnailNotFound(_MISSING)

        # Vault saves uuid4().hex + '.png'. Legacy paths may predate a move:
        # use only the generated basename, never resolve the supplied directory.
        parts = row[0].replace("\\", "/").split("/")
        name = parts[-1]
        if (not re.fullmatch(r"[0-9a-f]{32}\.png", name) or ".." in parts
                or (len(parts) > 1 and parts[-2] != "thumbnails")):
            raise VaultThumbnailNotFound(_MISSING)
        try:
            base = self.data_dir.resolve(strict=True)
            if (row[2] or '').strip():
                # VaultStorageService: storage_path is a legacy flag, not a path to trust.
                slug = row[1]
                if not isinstance(slug, str) or not re.fullmatch(r'[a-z0-9][a-z0-9-]{0,63}', slug):
                    raise VaultThumbnailNotFound(_MISSING)
                _plain(base / 'vaults', stat.S_ISDIR)
                base = base / 'vaults' / slug
                _plain(base, stat.S_ISDIR)
            root = base / 'thumbnails'
            directory = _plain(root, stat.S_ISDIR)
            path = root / name
            info = _plain(path, stat.S_ISREG)
            if info.st_nlink != 1 or path.resolve(strict=True) != path:
                raise VaultThumbnailNotFound(_MISSING)
            with path.open("rb") as source:
                if (not os.path.samestat(info, os.fstat(source.fileno()))
                        or not os.path.samestat(directory, _plain(root, stat.S_ISDIR))):
                    raise VaultThumbnailNotFound(_MISSING)
                data = source.read(4 * 1024 * 1024 + 1)
            if len(data) > 4 * 1024 * 1024 or not data.startswith(b"\x89PNG\r\n\x1a\n"):
                raise VaultThumbnailNotFound(_MISSING)
            return data
        except (OSError, ValueError, RuntimeError):
            raise VaultThumbnailNotFound(_MISSING) from None
