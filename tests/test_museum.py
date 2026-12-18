from contextlib import closing

from fastapi.testclient import TestClient

from world.app import create_app
from world.db import connect, initialize


def test_local_registration_museum_and_legacy_restart(tmp_path):
    initialize(tmp_path)
    with closing(connect(tmp_path / 'world.db')) as db:
        db.execute('DROP TABLE museum_profiles')
    app = create_app(tmp_path)
    account = dict(username='Alice', password='local-test-only', name='夜猫子')
    with TestClient(app, base_url='http://localhost') as a, TestClient(app, base_url='http://localhost') as b:
        assert a.post('/register', data={**account, 'username':'///'}).status_code == 422
        assert a.post('/register', data={**account, 'password':'short'}).status_code == 422
        home = a.post('/register', data=account)
        assert home.status_code == 200 and '夜猫子' in home.text
        path = home.url.path
        assert b.get(path).status_code == 404
        assert b.post('/register', data={**account, 'username':'alice'}).status_code == 409
        assert b.post('/museum/profile', data={'name':'Bad'}).status_code == 401
        a.post('/studio/exhibitions', data={'title':'秘密草稿','introduction':'不能公开'})
        profile = dict(name='月球博物馆', introduction='月亮记录')
        a.post('/museum/profile', data={**profile, 'public':'true'})
        assert '月球博物馆' in b.get('/').text
        public = b.get(path).text
        assert '月亮记录' in public and '秘密草稿' not in public and '保存展馆' not in public
        b.post('/register', data={**account, 'username':'other'})
        b.post('/museum/profile', data={'name':'其他', 'museum_id':path.split('/')[-1]})
        assert '月亮记录' in b.get(path).text
        a.post('/museum/profile', data=profile)
        assert b.get(path).status_code == 404
        assert '月球博物馆' not in b.get('/').text
    with TestClient(create_app(tmp_path), base_url='http://localhost') as a:
        a.post('/login', data=account)
        assert '月亮记录' in a.get(path).text
        assert '秘密草稿' in a.get('/studio').text
