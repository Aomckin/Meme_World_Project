import io
from contextlib import closing
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from world.app import COOKIE, create_app
from world.db import connect
from world.holdings import main as manage_holding
from world.media import MAX_BYTES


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


def upload(client, title, *, kind="PNG", content=None, destination=None):
    data = image_bytes(kind) if content is None else content
    fields = {'title': title}
    if destination:
        fields['destination'] = destination
    response = client.post(
        "/collection/upload",
        data=fields,
        files={"image": ("test.jpg", data, "image/jpeg")},
    )
    assert response.status_code == 303, response.text
    return client.get("/api/collection").json()[0]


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
    a, b, _ = clients
    first = upload(a, "第一件")
    second = upload(a, "第二件", kind="JPEG")
    third = upload(a, "第三件", kind="GIF", content=image_bytes("GIF", frames=2))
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
    entry = upload(a, '秘密展品')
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
    a, b, _ = clients
    entry = upload(a, "私密藏品")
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
    entry = upload(a, "可撤回藏品")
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
    x, y = upload(a, 'CON'), upload(a, '月亮')
    foreign = upload(b, '别的展馆')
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
    private = upload(a, '同文件私人版', destination='private')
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
    replacement = upload(a, '新的私人作品')
    assert replacement['id'] == private['id']
    assert contribute(a, private).status_code == 409
    assert not a.get('/api/collection').json()[0]['is_public']


def test_public_catalog_paginates_without_legacy_private_or_suspended_items(clients):
    a, b, data = clients
    expected = [upload(a, f'公开作品 {i}', destination='public')['artifact_id'] for i in range(30)]
    for i in range(2):
        expected.append(upload(b, f'访客作品 {i}', destination='public')['artifact_id'])
    seed_legacy_publication(data, upload(b, '仅授权过展示'))
    upload(b, '仅自己可见', destination='private')
    manage_holding(['suspend', str(data), str(expected.pop(1))])
    assert a.post('/logout', data={'confirm':'yes'}).status_code == 303
    first = a.get('/api/holdings').json()
    assert len(first['items']) == 30 and first['next_before'] == first['items'][-1]['id']
    second = a.get('/api/holdings', params={'before':first['next_before']}).json()
    assert second['next_before'] is None
    assert [row['id'] for row in first['items']+second['items']] == expected[::-1]
    assert a.get('/api/holdings?before=-1').status_code == 422


def test_upload_validation_and_animated_original(clients):
    a, _, data = clients
    bad = a.post("/collection/upload", data={"title": "假图"}, files={"image": ("file.png", b"not an image")})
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
    second = a.post("/collection/upload", data={"title": "无额度"}, files={"image": ("file.png", image_bytes("PNG"))})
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
    assert contribute(a, entry).status_code == 303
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
