import io
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from world.app import COOKIE, create_app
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


def upload(client, title, *, kind="PNG", content=None):
    data = image_bytes(kind) if content is None else content
    response = client.post(
        "/collection/upload",
        data={"title": title},
        files={"image": ("test.jpg", data, "image/jpeg")},
    )
    assert response.status_code == 303, response.text
    return client.get("/api/collection").json()[0]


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
        assert toggle(a, f"/collection/{entry['id']}", True).status_code == 303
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
    a, b, _ = clients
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
    assert toggle(a, f"/collection/{entry['id']}", True).status_code == 303
    assert toggle(a, studio, True).status_code == 303
    shown = b.get(walk)
    assert shown.status_code == 200 and src in shown.text
    import json
    works = json.loads(shown.text.split('id="works">', 1)[1].split('</script>', 1)[0])
    assert works[0]['title'] == '秘密展品'
    assert '私密笔记' not in str(works) and '私密标签' not in str(works)
    assert 'no-store' in shown.headers['cache-control']
    assert b.get(walk + '?preview=true').status_code == 404
    assert toggle(a, f"/collection/{entry['id']}", False).status_code == 303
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
    assert toggle(a, f"/collection/{entry['id']}", True).status_code == 303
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
    a, b, _ = clients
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
    toggle(a, f"/collection/{x['id']}", True)
    assert b.get(download).status_code == 200
    toggle(a, f"/collection/{x['id']}", False)
    assert b.get(download).status_code == 404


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
    assert toggle(a, f"/collection/{entry['id']}", True).status_code == 303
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
