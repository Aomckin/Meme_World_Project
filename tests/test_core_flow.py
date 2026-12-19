import io
from contextlib import closing
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from world.app import COOKIE, create_app
from world.db import connect
from world.holdings import main as manage_holding
from world.media import MAX_BYTES, save_image


def login(client: TestClient, account="curator", password="gallery-a"):
    response = client.post("/login", data={"username": account, "password": password})
    assert response.status_code == 303, response.text
    assert "HttpOnly" in response.headers["set-cookie"]
    assert "SameSite=strict" in response.headers["set-cookie"]
    return client.cookies[COOKIE]


def image_bytes(kind, *, size=(81, 46), frames=1):
    stream = io.BytesIO()
    picture = Image.new("RGB", size, "purple")
    options = {}
    if kind == "GIF":
        options = {
            "save_all": True,
            "append_images": [Image.new("RGB", size, (index, 50, 120)) for index in range(frames - 1)],
            "duration": 60,
        }
    picture.save(stream, format=kind, **options)
    return stream.getvalue()


def post_upload(client, title, content, destination='public', **kwargs):
    fields = {'title': title}
    if destination:
        fields['destination'] = destination
    return client.post('/collection/upload', data=fields,
                       files={'image': ('test.jpg', content, 'image/jpeg')}, **kwargs)


def upload(client, title, *, content=None, destination='public'):
    response = post_upload(client, title, content or image_bytes('PNG'), destination)
    assert response.status_code == 303, response.text
    entry_id = int(response.headers['location'].split('#entry-')[1])
    return next(row for row in client.get('/api/collection').json() if row['id'] == entry_id)


def legacy_entry(data, title, *, username='curator', content=None, public=False):
    # Only historical databases can contain unconfirmed works on the server.
    stored = save_image(data / 'media', content or image_bytes('PNG'))
    with closing(connect(data / 'world.db')) as db, db:
        uid = db.execute('SELECT id FROM users WHERE username=?', (username,)).fetchone()[0]
        asset = db.execute('INSERT INTO assets VALUES (NULL, ?, ?, ?, ?, ?)',
                           (stored.key, stored.media_type, stored.width, stored.height, stored.byte_size)).lastrowid
        artifact = db.execute('INSERT INTO artifacts VALUES (NULL, ?, ?, ?, ?)',
                              (uid, asset, title, public)).lastrowid
        entry = db.execute('INSERT INTO collection_entries(user_id,artifact_id) VALUES (?,?)',
                           (uid, artifact)).lastrowid
        return dict(db.execute('SELECT * FROM collection_access WHERE id=?', (entry,)).fetchone())


def contribute(client, entry):
    return client.post(f"/collection/{entry['id']}/contribute",
                       data={'artifact_id': entry['artifact_id'], 'confirm': 'contribute'})


def seed_legacy_publication(data, entry):
    # Existing pre-holdings consent allowed display, not permanent contribution.
    with closing(connect(data / 'world.db')) as db, db:
        db.execute('UPDATE artifacts SET is_public=1 WHERE id=?', (entry['artifact_id'],))


def create_show(client, title="荒诞主义互联网艺术展"):
    response = client.post("/studio/exhibitions", data={"title": title, "introduction": "策展序言。"})
    assert response.status_code == 303, response.text
    return int(response.headers["location"].split("/")[-1])


def toggle(client, path, enabled):
    return client.post(f"{path}/visibility", data={"public": str(enabled).lower()})


def add(client, show, entry):
    return client.post(f"{show}/exhibits", data={"entry_id": entry["id"]})


@pytest.fixture
def clients(tmp_path, monkeypatch):
    monkeypatch.setenv("WORLD_CURATOR_PASSWORD", "gallery-a")
    monkeypatch.setenv("WORLD_VISITOR_PASSWORD", "gallery-b")
    app = create_app(tmp_path)
    with TestClient(app, base_url="http://127.0.0.1", follow_redirects=False) as a:
        with TestClient(app, base_url="http://127.0.0.1", follow_redirects=False) as b:
            login(a)
            login(b, "visitor", "gallery-b")
            yield a, b, tmp_path


def test_gallery_roundtrip_and_independent_collection(clients):
    a, b, data = clients
    first = legacy_entry(data, '第一件')
    second = legacy_entry(data, '第二件', content=image_bytes('JPEG'))
    third = legacy_entry(data, '第三件', content=image_bytes('GIF', frames=2))
    assert len(a.get("/api/collection").json()) == 3
    assert b.get("/api/collection").json() == []

    artifact = first["artifact_id"]
    assert a.post(f"/collection/{first['id']}/details", data={"note": "只给A看", "tags": "私人关键词"}).status_code == 303

    show_id = create_show(a)
    show = f"/studio/exhibitions/{show_id}"
    public = f"/exhibitions/{show_id}"
    api = f"/api{public}"
    for entry in (first, second, third):
        assert add(a, show, entry).status_code == 303

    wall = a.get(api).json()["exhibits"]
    assert [item["artifact_id"] for item in wall] == [first["artifact_id"], second["artifact_id"], third["artifact_id"]]
    first_exhibit = wall[0]["id"]
    assert a.post(f"{show}/exhibits/{first_exhibit}/later", data={"frame": "wood"}).status_code == 303
    assert a.post(
        f"{show}/exhibits/{first_exhibit}/details",
        data={"title": "展墙标题", "plaque": "这是一条独立铭牌。", "frame": "brass"},
    ).status_code == 303
    assert [item["title"] for item in a.get(api).json()["exhibits"]] == ["第二件", "展墙标题", "第三件"]
    preview = a.get(public + "?preview=true")
    assert "这是一条独立铭牌。" in preview.text and "frame-brass" in preview.text

    rejected = toggle(a, show, True)
    assert rejected.status_code == 409 and "第一件" not in rejected.text and "展墙标题" in rejected.text
    assert b.get(api).status_code == 404
    for entry in (first, second, third):
        assert contribute(a, entry).status_code == 303
    assert toggle(a, show, True).status_code == 303
    shown = b.get(public)
    assert shown.status_code == 200 and "展墙标题" in shown.text
    assert "只给A看" not in shown.text and "私人关键词" not in shown.text
    assert "荒诞主义互联网艺术展" in b.get("/").text
    assert b.get(f"/artifacts/{artifact}").status_code == 200
    for _ in range(2):
        assert b.post(f"/artifacts/{artifact}/collect", data={"confirm": "yes"}).status_code == 303
    own = b.get("/api/collection").json()
    assert len(own) == 1
    saved = own[0]
    assert saved["id"] != first["id"] and saved["artifact_id"] == artifact
    assert saved["note"] == saved["tags"] == ""
    assert b.post(f"/collection/{saved['id']}/details", data={"note": "B 的描述"}).status_code == 303
    assert b.post(f"/collection/{saved['id']}/visibility", data={"public": "true"}).status_code == 403
    assert a.post(f"{show}/exhibits/{first_exhibit}/remove", data={"confirm": "yes"}).status_code == 303
    assert "展墙标题" not in b.get(public).text
    assert b.get(f"/media/{artifact}/original").status_code == 200
    assert b.get("/api/collection").json()[0]["note"] == "B 的描述"
    assert toggle(a, show, False).status_code == 303
    assert b.get(public).status_code == 404
    assert b.get(f"/media/{artifact}/thumbnail").status_code == 200


def test_immersive_walk_uses_exhibition_permissions(clients):
    a, b, data = clients
    entry = legacy_entry(data, '秘密展品')
    show_id = create_show(a)
    studio = f'/studio/exhibitions/{show_id}'
    walk = f'/exhibitions/{show_id}/walk'
    assert add(a, studio, entry).status_code == 303
    artifact = entry['artifact_id']
    src = f'/media/{artifact}/original'
    assert src in a.get(walk + '?preview=true').text
    assert b.get(walk).status_code == 404
    assert b.get(walk + '?preview=true').status_code == 404
    assert a.post(f"/collection/{entry['id']}/details", data={'note':'私密笔记','tags':'私密标签'}).status_code == 303
    assert contribute(a, entry).status_code == 303
    assert toggle(a, studio, True).status_code == 303
    shown = b.get(walk)
    assert shown.status_code == 200 and src in shown.text
    import json
    works = json.loads(shown.text.split('id="works">', 1)[1].split('</script>', 1)[0])
    assert works[0]['title'] == '秘密展品'
    assert '私密笔记' not in str(works) and '私密标签' not in str(works)
    assert 'no-store' in shown.headers['cache-control']
    assert b.get(walk + '?preview=true').status_code == 404
    assert toggle(a, f"/collection/{entry['id']}", False).status_code == 403
    manage_holding(['suspend', str(data), str(artifact)])
    assert src not in b.get(walk).text and b.get(src).status_code == 404
    assert toggle(a, studio, False).status_code == 303
    assert b.get(walk).status_code == 404


def test_private_reads_and_mutations_are_scoped_to_authenticated_user(clients):
    a, b, data = clients
    entry = legacy_entry(data, '私密藏品')
    artifact = entry["artifact_id"]
    show_id = create_show(a, "私人展览")
    edit = f"/studio/exhibitions/{show_id}"
    assert add(a, edit, entry).status_code == 303
    assert b.get("/api/collection", params={"user_id": entry["user_id"]}).json() == []
    assert b.get("/collection").status_code == 200
    for url in (
        f"/exhibitions/{show_id}", f"/exhibitions/{show_id}?preview=true",
        f"/api/exhibitions/{show_id}", edit, f"/artifacts/{artifact}", f"/api/artifacts/{artifact}",
        f"/media/{artifact}/original", f"/media/{artifact}/thumbnail",
    ):
        response = b.get(url)
        assert response.status_code == 404, url
        assert response.headers["cache-control"] == "private, no-store"
    assert b.post(f"/collection/{entry['id']}/remove", data={"confirm": "yes"}).status_code == 404
    assert b.post(f"/artifacts/{artifact}/collect", data={"confirm": "yes"}).status_code == 404
    assert toggle(b, edit, True).status_code == 404
    b_show = f"/studio/exhibitions/{create_show(b)}"
    assert add(b, b_show, entry).status_code == 404
    assert a.get(f"/media/{artifact}/original").status_code == 200


def test_artifact_revocation_blocks_old_routes_without_deleting_other_entry(clients):
    a, b, data = clients
    entry = legacy_entry(data, '可撤回藏品')
    artifact = entry["artifact_id"]
    show_id = create_show(a)
    edit = f"/studio/exhibitions/{show_id}"
    show = f"/exhibitions/{show_id}"
    assert add(a, edit, entry).status_code == 303
    seed_legacy_publication(data, entry)
    assert b.get('/api/holdings').json()['items'] == []
    assert toggle(a, edit, True).status_code == 303
    assert b.post(f"/artifacts/{artifact}/collect", data={"confirm": "yes"}).status_code == 303
    assert toggle(a, f"/collection/{entry['id']}", False).status_code == 303
    assert b.get("/api" + show).json()["exhibits"] == []
    assert "可撤回藏品" not in b.get(show).text
    for url in (f"/api/artifacts/{artifact}", f"/media/{artifact}/thumbnail", f"/media/{artifact}/original"):
        assert b.get(url).status_code == 404
    assert b.get("/api/collection").json()[0]["can_read"] == 0
    assert len(list((data / "media").iterdir())) == 2
    assert a.get(f"/media/{artifact}/original").status_code == 200
    assert a.post(f"/collection/{entry['id']}/remove", data={"confirm": "yes"}).status_code == 303
    assert "可撤回藏品" not in a.get(edit).text
    assert b.get("/api/collection").json()[0]["artifact_id"] == artifact


def test_private_search_batch_hanging_and_original_download(clients):
    a, b, data = clients
    x, y = legacy_entry(data, 'CON'), legacy_entry(data, '月亮')
    foreign = legacy_entry(data, '别的展馆', username='visitor')
    a.post(f"/collection/{x['id']}/details", data={'tags':'Night', 'note':'私人%标记'})
    for query in ('night', '%', '月亮'):
        assert len(a.get('/api/collection', params={'q':query}).json()) == 1
        assert not b.get('/api/collection', params={'q':query}).json()
    download = f"/media/{x['artifact_id']}/download"
    assert b.get(download).status_code == 404
    assert '_CON.png' in a.get(download).headers['content-disposition']
    sid = create_show(a)
    editor = f'/studio/exhibitions/{sid}'
    url = f'/api/exhibitions/{sid}'
    assert a.post(editor+'/exhibits', data={'entry_id':[x['id'],foreign['id']]}).status_code == 404
    assert a.get(url).json()['exhibits'] == []
    assert a.post(editor+'/exhibits', data={'entry_id':[y['id'],x['id'],y['id']]}).status_code == 303
    assert [i['title'] for i in a.get(url).json()['exhibits']] == ['月亮','CON']
    assert contribute(a, x).status_code == 303
    assert b.get(download).status_code == 200
    manage_holding(['suspend', str(data), str(x['artifact_id'])])
    assert b.get(download).status_code == 404


def test_public_holding_survives_every_collector_and_their_exhibits(clients):
    a, b, data = clients
    original = upload(a, '公共原作', destination='public')
    artifact = original['artifact_id']
    url = f'/artifacts/{artifact}'
    assert original['is_public'] and original['is_holding']
    assert a.post(f"/collection/{original['id']}/details", data={'tags':'私藏分类'}).status_code == 303
    assert not b.get('/api/holdings').json()['next_before']
    public = b.get('/api/holdings').json()['items'][0]
    assert set(public) == {'id', 'title', 'contributor', 'contributed_at'}
    assert public['id'] == artifact and public['contributor'] == '策展人'
    assert public['contributed_at'] and '私藏分类' not in b.get('/holdings').text
    assert b.post(url+'/collect').status_code == 303
    saved = b.get('/api/collection').json()[0]
    assert not saved['is_uploader'] and not saved['tags']
    b.post(f"/collection/{saved['id']}/details", data={'note':'私藏记忆'})
    show = f'/exhibitions/{create_show(b)}'
    assert add(b, '/studio'+show, saved).status_code == 303
    assert toggle(b, '/studio'+show, True).status_code == 303
    assert a.post(f"/collection/{original['id']}/remove").status_code == 303
    assert a.get('/api/collection').json() == []
    assert a.get('/api'+show).json()['exhibits'][0]['artifact_id'] == artifact
    assert f'/media/{artifact}/original' in a.get(show+'/walk').text
    assert b.get('/api/collection').json()[0]['note'] == '私藏记忆'
    assert b.post(f"/collection/{saved['id']}/remove").status_code == 303
    assert a.get('/api'+show).json()['exhibits'] == []
    with TestClient(create_app(data), base_url='http://127.0.0.1') as visitor:
        assert visitor.get('/api/holdings').json()['items'] == [public]
        assert visitor.get(f'/media/{artifact}/original').status_code == 200
    assert a.post(url+'/collect').status_code == 303
    renewed = a.get('/api/collection').json()[0]
    assert renewed['tags'] == '' and renewed['is_holding']
    assert toggle(a, f"/collection/{renewed['id']}", False).status_code == 403


def test_server_suspension_disables_all_access_including_contributor(clients):
    a, b, data = clients
    original = upload(a, '暂时下架的作品', destination='public')
    artifact = original['artifact_id']
    url = f'/artifacts/{artifact}'
    assert b.post(url+'/collect').status_code == 303
    saved = b.get('/api/collection').json()[0]
    assert b.post(f"/collection/{saved['id']}/details", data={'note':'保留笔记'}).status_code == 303
    show = f'/exhibitions/{create_show(b)}'
    assert add(b, '/studio'+show, saved).status_code == 303
    assert toggle(b, '/studio'+show, True).status_code == 303
    manage_holding(['suspend', str(data), str(artifact)])
    for client, entry in ((a, original), (b, saved)):
        assert client.get('/api/holdings').json()['items'] == []
        assert client.get('/api'+show).json()['exhibits'] == []
        assert client.get('/api/collection?q=暂时下架').json() == []
        row = client.get('/api/collection').json()[0]
        assert not row['can_read'] and row['title'] is None and row['width'] is None
        assert not row['is_public'] and row['is_holding']
        assert client.post(url+'/collect').status_code == 404
        assert toggle(client, f"/collection/{entry['id']}", True).status_code == 403
        assert contribute(client, entry).status_code == 403
        assert add(client, f'/studio/exhibitions/{create_show(client)}', entry).status_code == 404
        for path in (url, '/api'+url, *(f'/media/{artifact}/{v}' for v in ('thumbnail','original','download'))):
            assert client.get(path).status_code == 404
    assert '暂时下架的作品' not in b.get('/studio'+show).text
    assert '暂时下架的作品' not in b.get(show+'?preview=true').text
    assert b.get('/api/collection?q=保留笔记').json()[0]['note'] == '保留笔记'
    manage_holding(['restore', str(data), str(artifact)])
    assert b.get('/api'+show).json()['exhibits'][0]['artifact_id'] == artifact
    assert b.get(f'/media/{artifact}/download').status_code == 200


def test_private_cannot_spread_without_explicit_contribution(clients):
    a, b, data = clients
    public = upload(a, '同文件公开版', destination='public')
    private = legacy_entry(data, '同文件私人版')
    artifact = private['artifact_id']
    assert not private['is_public'] and not private['is_holding']
    path = f"/collection/{private['id']}"
    assert [row['id'] for row in b.get('/api/holdings').json()['items']] == [public['artifact_id']]
    assert b.get(f'/media/{artifact}/download').status_code == 404
    assert b.post(f'/artifacts/{artifact}/collect').status_code == 404
    assert contribute(b, private).status_code == 404
    assert toggle(a, path, True).status_code == 409
    assert a.post(path+'/contribute', data={'artifact_id':artifact}).status_code == 422
    assert a.post(path+'/contribute', data={'artifact_id':public['artifact_id'], 'confirm':'contribute'}).status_code == 409
    with pytest.raises(SystemExit, match='2'):
        manage_holding(['restore', str(data), str(artifact)])
    show = f'/exhibitions/{create_show(a)}'
    assert add(a, '/studio'+show, public).status_code == 303
    assert toggle(a, '/studio'+show, True).status_code == 303
    assert add(a, '/studio'+show, private).status_code == 409
    assert '同文件私人版' not in b.get(show+'/walk').text
    assert a.get(f'/media/{artifact}/download').status_code == 200
    assert a.post(path+'/remove').status_code == 303
    assert a.get(f'/media/{artifact}/original').status_code == 404
    replacement = legacy_entry(data, '新的私人作品')
    assert replacement['id'] == private['id']
    assert contribute(a, private).status_code == 409
    assert not a.get('/api/collection').json()[0]['is_public']


def test_public_catalog_paginates_without_legacy_private_or_suspended_items(clients):
    a, b, data = clients
    expected = [upload(a if i < 30 else b, f'公开作品 {i}', content=image_bytes('PNG', size=(80+i,46)))['artifact_id']
                for i in range(32)]
    legacy_entry(data, '仅授权过展示', username='visitor', public=True)
    legacy_entry(data, '仅自己可见', username='visitor')
    manage_holding(['suspend', str(data), str(expected.pop(1))])
    assert a.post('/logout', data={'confirm':'yes'}).status_code == 303
    first = a.get('/api/holdings').json()
    assert len(first['items']) == 30 and first['next_before'] == first['items'][-1]['id']
    second = a.get('/api/holdings', params={'before':first['next_before']}).json()
    assert second['next_before'] is None
    assert [row['id'] for row in first['items']+second['items']] == expected[::-1]
    assert a.get('/api/holdings?before=-1').status_code == 422


def test_nonpublic_upload_and_switched_account_never_create_assets(clients):
    a, b, data = clients
    other = b.get('/api/collection/account').json()['scope']
    assert other != a.get('/api/collection/account').json()['scope']
    for destination in (None, 'private', 'other'):
        assert post_upload(a, '仅本机', image_bytes('PNG'), destination).status_code == 422
    assert post_upload(a, '错账号', image_bytes('PNG'), headers={'X-World-Account':other}).status_code == 409
    assert not list((data / 'media').iterdir())
    assert not a.get('/api/collection').json()
    assert not b.get('/api/holdings').json()['items']


def test_concurrent_identical_contributions_create_only_one_holding(clients):
    from concurrent.futures import ThreadPoolExecutor
    from threading import Barrier

    a, b, data = clients
    ready = Barrier(2)
    content = image_bytes('PNG')

    def submit(client, title):
        ready.wait(timeout=5)
        return post_upload(client, title, content)

    with ThreadPoolExecutor(max_workers=2) as pool:
        first = pool.submit(submit, a, '一号题名')
        second = pool.submit(submit, b, '二号题名')
        responses = [first.result(), second.result()]
    assert all(response.status_code == 303 for response in responses)
    assert sum('matched=1' in response.headers['location'] for response in responses) == 1
    left, right = [client.get('/api/collection').json()[0] for client in (a, b)]
    assert left['artifact_id'] == right['artifact_id'] and left['title'] == right['title']
    assert left['is_uploader'] != right['is_uploader']
    assert len(list((data / 'media').iterdir())) == 2


def test_duplicate_reuses_public_work_preserves_notes_and_respects_suspension(clients):
    a, b, data = clients
    content = image_bytes('GIF', frames=3)
    first = upload(a, '第一份', content=content)
    other = upload(b, '改名副本', content=content)
    artifact = first['artifact_id']
    assert other['artifact_id'] == artifact and other['title'] == '第一份' and not other['is_uploader']
    b.post(f"/collection/{other['id']}/details", data={'note':'留给自己'})
    assert upload(b, '再试一次', content=content)['note'] == '留给自己'
    assert a.get('/api/collection').json()[0]['note'] == ''
    assert len(list((data / 'media').iterdir())) == 2
    with closing(connect(data / 'world.db')) as db:
        for table in ('public_holdings', 'public_fingerprints', 'assets', 'artifacts'):
            assert db.execute(f'SELECT COUNT(*) FROM {table}').fetchone()[0] == 1
    manage_holding(['suspend', str(data), str(artifact)])
    for client in (a, b):
        denied = post_upload(client, '换标题重传', content)
        assert denied.status_code == 409 and '第一份' not in denied.text
    assert not b.get('/api/holdings').json()['items']
    assert len(list((data / 'media').iterdir())) == 2


def test_legacy_private_excluded_until_explicit_contribution(clients):
    a, b, data = clients
    old = legacy_entry(data, '旧私人记录')
    legacy_entry(data, '旧版可撤回', public=True)
    a.post(f"/collection/{old['id']}/details", data={'tags':'仅私人'})
    new = upload(b, '独立公开版')
    assert new['artifact_id'] != old['artifact_id'] and new['is_uploader']
    response = contribute(a, old)
    assert 'matched=1' in response.headers['location']
    entries = a.get('/api/collection').json()
    assert len(entries) == 3 and entries[0]['artifact_id'] == new['artifact_id']
    assert not entries[0]['tags'] and entries[-1]['tags'] == '仅私人'
    assert b.get(f"/api/artifacts/{old['artifact_id']}").status_code == 404
    assert len(b.get('/api/holdings').json()['items']) == 1


def test_similar_images_are_only_suggestions_and_links_are_attributed(clients):
    a, b, data = clients
    original = upload(a, '独立原图')['artifact_id']
    variant = upload(b, '另一清晰度', content=image_bytes('JPEG', size=(162, 92)))['artifact_id']
    old = legacy_entry(data, '旧版图', public=True)['artifact_id']
    assert variant != original
    url = f'/artifacts/{variant}'
    initial = a.get(url).text
    assert '画面相近' in initial and '独立原图' in initial and '旧版图' not in initial
    assert '还没有人标注' in initial
    link = url + '/links'
    assert b.post(link, data={'target_id':variant, 'kind':'derived_from'}).status_code == 422
    assert b.post(link, data={'target_id':old, 'kind':'derived_from'}).status_code == 404
    assert b.post(link, data={'target_id':original, 'kind':'unknown'}).status_code == 422
    for kind in ('version_candidate', 'same_meme', 'related_to', 'derived_from'):
        assert b.post(link, data={'target_id':original, 'kind':kind}).status_code == 303
    source = a.get(f'/artifacts/{original}').text
    assert '访客 标注' in source and '改编自' in source and '另一清晰度' in source
    remove = link + f'/{original}/remove'
    assert a.post(remove).status_code == 404
    manage_holding(['suspend', str(data), str(original)])
    hidden = b.get(url).text
    assert '独立原图' not in hidden and '访客 标注' not in hidden and '画面相近' not in hidden
    assert b.post(link, data={'target_id':original,'kind':'same_meme'}).status_code == 404
    manage_holding(['restore', str(data), str(original)])
    assert b.post(remove).status_code == 303
    assert '还没有人标注' in a.get(url).text
    assert len(a.get('/api/holdings').json()['items']) == 2


def test_upload_validation_and_animated_original(clients):
    a, _, data = clients
    bad = post_upload(a, '假图', b'not an image')
    assert bad.status_code == 422
    too_large = a.post("/collection/upload", data={"title": "超限"}, files={"image": ("huge.png", b"x" * (MAX_BYTES + 128 * 1024))})
    assert too_large.status_code == 413
    gif = image_bytes("GIF", frames=3)
    item = upload(a, "检验动画", content=gif)
    assert len(list((data / "media").iterdir())) == 2
    with Image.open(io.BytesIO(a.get(f"/media/{item['artifact_id']}/original").content)) as original:
        assert original.format == "GIF" and original.n_frames == 3 and original.size == (81, 46)
    with Image.open(io.BytesIO(a.get(f"/media/{item['artifact_id']}/thumbnail").content)) as thumb:
        assert thumb.format == "PNG" and thumb.size == (81, 46)


def test_upload_quota(clients, monkeypatch):
    a, _, data = clients
    monkeypatch.setattr("world.app.MAX_UPLOADS", 1)
    upload(a, "有额度")
    assert 'matched=1' in post_upload(a, '命中不占额度', image_bytes('PNG')).headers['location']
    second = post_upload(a, '无额度', image_bytes('JPEG'))
    assert second.status_code == 409
    assert len(list((data / "media").iterdir())) == 2


def test_cross_origin_logout_and_restart(clients):
    a, _, data = clients
    entry = upload(a, "重启后仍在")
    show = create_show(a, "持久展览")
    assert add(a, f"/studio/exhibitions/{show}", entry).status_code == 303
    assert a.post(
        f"/collection/{entry['id']}/remove", data={"confirm": "yes"},
        headers={"Origin": "http://127.0.0.1:8002"},
    ).status_code == 403
    token = a.cookies[COOKIE]
    with TestClient(create_app(Path(data)), base_url="http://127.0.0.1", follow_redirects=False) as restarted:
        restarted.cookies.set(COOKIE, token)
        assert restarted.get("/api/collection").json()[0]["title"] == "重启后仍在"
        assert restarted.get(f"/api/exhibitions/{show}").json()["exhibits"][0]["artifact_id"] == entry["artifact_id"]
        assert restarted.post("/logout", data={"confirm": "yes"}).status_code == 303
    assert a.get("/api/collection").status_code == 401



def test_visitor_can_sign_in_from_a_public_artifact(clients):
    a, b, _ = clients
    entry = upload(a, "访客入口")
    item_url = f"/artifacts/{entry['artifact_id']}"
    assert b.post("/logout", data={"confirm": "yes"}).status_code == 303
    page = b.get(item_url)
    assert f'/login?artifact={entry["artifact_id"]}' in page.text
    assert 'name="return_artifact"' in b.get(f"/login?artifact={entry['artifact_id']}").text
    response = b.post("/login", data={
        "username": "visitor", "password": "gallery-b", "return_artifact": entry["artifact_id"],
    })
    assert response.headers["location"] == item_url
    assert "加入我的收藏" in b.get(item_url).text
