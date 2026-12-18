import io
import sqlite3
from contextlib import closing

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from world import __main__ as launcher
from world.app import create_app
from world.vault_reader import VaultReader, VaultThumbnailNotFound, pagination_tokens


def seed(root):
    root.mkdir()
    name = 'a' * 32 + '.png'
    with closing(sqlite3.connect(root / 'meme_vault.db')) as db, db:
        db.executescript('''
            CREATE TABLE vaults (id INTEGER PRIMARY KEY, slug TEXT, storage_path TEXT);
            CREATE TABLE memes (id INTEGER PRIMARY KEY, vault_id INTEGER, title TEXT, description TEXT);
            CREATE TABLE meme_images (id INTEGER PRIMARY KEY, meme_id INTEGER, vault_id INTEGER, position INTEGER, thumbnail_path TEXT);
            INSERT INTO vaults VALUES (1,'legacy',NULL),(2,'blue-1','vaults/blue-1');
            INSERT INTO memes VALUES (1,1,'海边','private-note'),(2,2,'蓝星','secret');
        ''')
        db.executemany('INSERT INTO meme_images VALUES (?,?,?,?,?)', [(1,1,1,0,name),(2,2,2,1,name),(3,2,2,0,name),(4,1,1,1,'../'+name)])
    pictures = []
    for directory, color in [(root,'red'),(root / 'vaults/blue-1','blue')]:
        thumbs = directory / 'thumbnails'
        thumbs.mkdir(parents=True)
        buf = io.BytesIO()
        Image.new('RGB',(22,20),color).save(buf,'PNG')
        (thumbs / name).write_bytes(buf.getvalue())
        pictures.append(buf.getvalue())
    return pictures


def test_multi_vault_and_read_only(tmp_path):
    root = tmp_path / 'fixture'
    expected = seed(root)
    before = {p:p.stat().st_mtime_ns for p in root.rglob('*')}
    reader = VaultReader(root)
    assert reader.list_page(1,1)['items'][0]['images'] == [{'id':3,'position':0},{'id':2,'position':1}]
    assert reader.list_page(2,1)['items'][0]['title'] == '海边'
    assert [reader.thumbnail(1),reader.thumbnail(2)] == expected
    for bad in [4,999]:
        with pytest.raises(VaultThumbnailNotFound):
            reader.thumbnail(bad)
    assert before == {p:p.stat().st_mtime_ns for p in root.rglob('*')}
    assert pagination_tokens(9,479) == [1,None,7,8,9,10,11,None,479]
    assert pagination_tokens(1,2) == [1,2]


def test_owner_unlock_others_denied_and_disabled_by_default(tmp_path, monkeypatch):
    root = tmp_path / 'vault'
    red, blue = seed(root)
    app = create_app(tmp_path / 'world')
    monkeypatch.setattr(launcher, 'app', app)
    monkeypatch.setenv('WORLD_VAULT_DIR',str(root))
    monkeypatch.setattr('builtins.input',lambda _: 'curator')
    with TestClient(app,base_url='http://localhost') as a, TestClient(app,base_url='http://localhost') as b:
        assert a.post('/register',data={'username':'owner','password':'local-only-test','name':'AA'}).status_code == 200
        assert a.get('/vault').status_code == 404
        with pytest.raises(SystemExit):
            launcher.enable_vault()
        monkeypatch.setattr('builtins.input',lambda _: 'owner')
        monkeypatch.setattr(launcher.getpass,'getpass',lambda _: 'bad')
        with pytest.raises(SystemExit):
            launcher.enable_vault()
        assert app.state.vault is None
        monkeypatch.setattr(launcher.getpass,'getpass',lambda _: 'local-only-test')
        launcher.enable_vault()
        html = a.get('/vault')
        assert html.status_code == 200 and '蓝星' in html.text and '海边' in html.text
        assert 'private-note' not in html.text and 'secret' not in html.text
        assert a.get('/vault/thumb/2').content == blue
        assert a.get('/vault/thumb/1').headers['cache-control'] == 'private, no-store'
        assert a.get('/vault/thumb/4').status_code == 404
        assert a.get('/api/collection').json() == []
        for route in ['/vault','/vault/thumb/1']:
            assert b.get(route).status_code == 404
        b.post('/register',data={'username':'other','password':'local-only-test','name':'BB'})
        assert 'Vault 只读' not in b.get('/').text
        for route in ['/vault','/vault/thumb/2']:
            assert b.get(route).status_code == 404
        (root / 'meme_vault.db-wal').touch()
        assert a.get('/vault').status_code == 503
        assert a.get('/vault/thumb/1').status_code == 503
        a.post('/logout')
        assert a.get('/vault/thumb/1').status_code == 404
    with pytest.raises(ValueError), TestClient(create_app(root),base_url='http://localhost'):
        pass
    assert not (root / 'world.db').exists()
