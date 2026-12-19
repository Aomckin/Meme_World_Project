import hashlib
import io
import json
import sqlite3
from contextlib import closing

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from world.backup import main
from world.db import SCHEMA, session_hash


KEY = "a" * 32


@pytest.fixture
def source(tmp_path):
    root = tmp_path / "模拟 World"
    media = root / "media"
    media.mkdir(parents=True)
    image = io.BytesIO()
    Image.new("RGB", (6, 8), "blue").save(image, format="PNG")
    for suffix in ("media", "png"):
        (media / f"{KEY}.{suffix}").write_bytes(image.getvalue())
    (media / "unreferenced.png").write_bytes(b"not in database")
    (root / "unrelated.txt").write_text("not part of backup")
    with closing(sqlite3.connect(root / "world.db")) as db, db:
        db.executescript(SCHEMA)
        db.execute("INSERT INTO users VALUES (1, 'curator', 'Test', '00', '00')")
        db.execute("INSERT INTO museums VALUES (1, 1, 'Test')")
        db.execute("INSERT INTO sessions VALUES (?, 1, 4102444800)", (session_hash('old-token'),))
        db.execute("INSERT INTO assets VALUES (1, ?, 'image/png', 6, 8, ?)", (KEY, len(image.getvalue())))
        db.execute("INSERT INTO artifacts VALUES (1, 1, 1, 'Test', 1)")
        db.execute("INSERT INTO collection_entries VALUES (1, 1, 1, 'private', 'tag')")
        db.execute("INSERT INTO exhibitions VALUES (1, 1, 'Show', 'Hello', 1)")
        db.execute("INSERT INTO exhibits VALUES (1, 1, 1, 0, 'Blue', 'Sky', 'brass')")
    return root


def run(action, source, target):
    main([action, str(source), str(target)])


def test_backup_restore_and_restart(source, tmp_path, monkeypatch):
    monkeypatch.setenv("WORLD_DATA_DIR", str(tmp_path / "unused"))
    monkeypatch.setenv("WORLD_VISITOR_PASSWORD", "fake-password")
    from world.app import COOKIE, create_app

    backup, restored = tmp_path / "backup", tmp_path / "restored"
    original = (source / "world.db").read_bytes()
    run("create", source, backup)
    assert (source / "world.db").read_bytes() == original
    assert {p.name for p in backup.iterdir()} == {"world.db", "media", "manifest.json"}
    manifest = json.loads((backup / "manifest.json").read_text(encoding="utf-8"))
    assert set(manifest["sha256"]) == {"world.db", f"media/{KEY}.media", f"media/{KEY}.png"}
    for name, digest in manifest["sha256"].items():
        assert hashlib.sha256((backup / name).read_bytes()).hexdigest() == digest
    run("restore", backup, restored)
    for root in (backup, restored):
        assert {p.name for p in (root / "media").iterdir()} == {f"{KEY}.media", f"{KEY}.png"}
        with closing(sqlite3.connect(root / "world.db")) as db:
            assert db.execute("SELECT * FROM sessions").fetchall() == []
            assert db.execute("SELECT note, tags FROM collection_entries").fetchone() == ("private", "tag")
    for _ in range(2):
        with TestClient(create_app(restored), base_url="http://127.0.0.1") as client:
            client.cookies.set(COOKIE, "old-token")
            assert client.get("/api/collection").status_code == 401
            assert client.get("/api/exhibitions/1").json()["exhibits"][0]["plaque"] == "Sky"
            for variant, ext in (("original", "media"), ("thumbnail", "png")):
                assert client.get(f"/media/1/{variant}").content == (source / "media" / f"{KEY}.{ext}").read_bytes()
    assert not (tmp_path / "unused").exists()


@pytest.mark.parametrize('prior_version', ['legacy', 'v0.0.3', 'holdings', 'fingerprints'])
def test_snapshot_preserves_publication_authority(source, tmp_path, prior_version):
    from world.app import create_app
    from world.related import preview

    indexed = prior_version in ('holdings', 'fingerprints')
    digest = hashlib.sha256((source / 'media' / f'{KEY}.media').read_bytes()).hexdigest()
    thumbnail = preview(source / 'media' / f'{KEY}.png')
    with closing(sqlite3.connect(source / 'world.db')) as db, db:
        db.execute('DROP VIEW available_versions')
        db.execute('DROP VIEW public_memberships')
        db.execute('DROP TABLE artifact_versions')
        db.execute('DROP TABLE meme_memberships')
        db.execute('DROP TABLE memes')
        if prior_version != 'fingerprints':
            db.execute('DROP TABLE holding_links')
            db.execute('DROP TABLE public_fingerprints')
        if indexed:
            db.execute('INSERT INTO public_holdings(artifact_id) VALUES (1)')
            if prior_version == 'fingerprints':
                db.execute('INSERT INTO public_fingerprints VALUES (1, ?, ?)', (digest, thumbnail))
        else:
            db.execute('DROP VIEW collection_access')
            db.execute('DROP TABLE public_holdings')
            if prior_version == 'legacy':
                db.execute('DROP TABLE museum_profiles')
    backup, restored = tmp_path / 'snapshot', tmp_path / 'restore'
    run('create', source, backup)
    run('restore', backup, restored)
    for _ in range(2):
        with TestClient(create_app(restored), base_url='http://127.0.0.1') as client:
            item = client.get('/api/artifacts/1').json()
            assert item['is_public'] and bool(item['is_holding']) == indexed
            assert len(client.get('/api/holdings').json()['items']) == int(indexed)
            assert client.get('/media/1/original').status_code == 200
            with closing(sqlite3.connect(restored / 'world.db')) as db:
                rows = db.execute('SELECT artifact_id, sha256, preview FROM public_fingerprints').fetchall()
                assert rows == ([(1, digest, thumbnail)] if indexed else [])
                assert db.execute('SELECT * FROM holding_links').fetchall() == []


def test_snapshot_includes_committed_wal_and_clears_sessions_again_on_restore(source, tmp_path):
    backup, restored = tmp_path / "backup", tmp_path / "restored"
    with closing(sqlite3.connect(source / "world.db")) as live:
        assert live.execute("PRAGMA journal_mode=WAL").fetchone() == ("wal",)
        live.execute("UPDATE exhibits SET plaque='Committed'")
        live.commit()
        run("create", source, backup)
        assert live.execute("SELECT COUNT(*) FROM sessions").fetchone() == (1,)
    with closing(sqlite3.connect(backup / "world.db")) as saved, saved:
        assert saved.execute("SELECT plaque FROM exhibits").fetchone() == ("Committed",)
        saved.execute("INSERT INTO sessions VALUES ('stale', 1, 4102444800)")
    manifest = backup / "manifest.json"
    data = json.loads(manifest.read_text(encoding="utf-8"))
    data["sha256"]["world.db"] = hashlib.sha256((backup / "world.db").read_bytes()).hexdigest()
    manifest.write_text(json.dumps(data), encoding="utf-8")
    run("restore", backup, restored)
    with closing(sqlite3.connect(restored / "world.db")) as db:
        assert db.execute("SELECT COUNT(*) FROM sessions").fetchone() == (0,)
    assert hashlib.sha256((backup / "world.db").read_bytes()).hexdigest() == data["sha256"]["world.db"]


@pytest.mark.parametrize("damage", ["database", "media", "missing", "invalid", "extra", "omitted"])
def test_restore_rejects_damaged_backup(source, tmp_path, damage):
    backup, restored = tmp_path / "backup", tmp_path / "restored"
    run("create", source, backup)
    manifest = backup / "manifest.json"
    thumb = backup / "media" / f"{KEY}.png"
    if damage == "database":
        with closing(sqlite3.connect(backup / "world.db")) as db, db:
            db.execute("UPDATE exhibits SET plaque='edited'")
    elif damage == "media":
        thumb.write_bytes(b"x" * thumb.stat().st_size)
    elif damage == "missing":
        thumb.rename(thumb.with_suffix(".missing"))
    elif damage == "invalid":
        manifest.write_text("{", encoding="utf-8")
    else:
        data = json.loads(manifest.read_text(encoding="utf-8"))
        if damage == "extra":
            data["sha256"]["../escape"] = "0" * 64
        else:
            del data["sha256"][f"media/{KEY}.png"]
        manifest.write_text(json.dumps(data), encoding="utf-8")
    with pytest.raises(SystemExit, match="2"):
        run("restore", backup, restored)
    assert not restored.exists() and not (tmp_path / "escape").exists()
    assert not list(tmp_path.glob(".world-*"))


def test_no_overwrites_or_nested_destinations(source, tmp_path):
    backup = tmp_path / "backup"
    run("create", source, backup)
    occupied = tmp_path / "occupied"
    occupied.mkdir()
    for action, root in (("create", source), ("restore", backup)):
        for target in (root, root / "child", occupied, source, backup):
            with pytest.raises(SystemExit, match="2"):
                run(action, root, target)
        assert not (root / "child").exists()
    assert not list(occupied.iterdir())


@pytest.mark.parametrize("problem", ["wrong-schema", "bad-key", "wrong-size", "missing-original", "broken-reference"])
def test_create_rejects_invalid_source(source, tmp_path, problem):
    with closing(sqlite3.connect(source / "world.db")) as db, db:
        if problem == "wrong-schema":
            db.execute("DROP TABLE exhibits")
        elif problem == "bad-key":
            db.execute("UPDATE assets SET storage_key='../escape'")
        elif problem == "wrong-size":
            db.execute("UPDATE assets SET byte_size=1")
        elif problem == "missing-original":
            db.execute("UPDATE assets SET storage_key=?", ("b" * 32,))
        else:
            db.execute("UPDATE exhibits SET entry_id=99")
    with pytest.raises(SystemExit, match="2"):
        run("create", source, tmp_path / "backup")
    assert not (tmp_path / "backup").exists()
