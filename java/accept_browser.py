"""Edge 演练：只用于独立 Java 测试空库。结束后保留两件合成作品与测试收藏。"""

import argparse
from io import BytesIO
import os
from pathlib import Path
from uuid import UUID

from PIL import Image, ImageDraw
from playwright.sync_api import expect, sync_playwright


TITLE = "在月亮打烊以前"
NOTE_A = "A 的私人备注：第一个抵达月台。"
NOTE_B = "B 的私人备注：末班车还有两分钟。"
TARGET = Path(__file__).resolve().parent / "target"


def image_bytes():
    """Create one original, byte-identical upload for both collectors, in memory."""
    art = Image.new("RGB", (960, 660), "#15383d")
    pen = ImageDraw.Draw(art)
    pen.ellipse((438, 52, 832, 446), fill="#edb15f")
    for x, y in [(45, 140), (172, 210), (265, 67), (897, 101), (365, 170)]:
        pen.line((x, y - 6, x, y + 6), fill="#f8dcaa", width=3)
        pen.line((x - 6, y, x + 6, y), fill="#f8dcaa", width=3)
    pen.polygon([(0, 385), (230, 209), (533, 404), (960, 220), (960, 660), (0, 660)], fill="#55867c")
    pen.polygon([(0, 482), (357, 324), (960, 487), (960, 660), (0, 660)], fill="#2d5c59")
    pen.rectangle((0, 522, 960, 660), fill="#b8633c")
    pen.rectangle((0, 538, 960, 549), fill="#ffcd89")
    ink = "#172c30"
    pen.polygon([(585, 385), (573, 315), (613, 342), (656, 342), (691, 315), (686, 385)], fill=ink)
    pen.ellipse((577, 345, 690, 435), fill=ink)
    pen.ellipse((568, 398, 702, 530), fill=ink)
    pen.arc((658, 425, 783, 525), 315, 470, fill=ink, width=18)
    data = BytesIO()
    art.save(data, "PNG")
    return data.getvalue()


def button(scope, name):
    return scope.get_by_role("button", name=name, exact=True)


def ready(page, count):
    expect(page.locator("#count")).to_have_text(f"作品目录　·　{count} 件")
    expect(page.locator("#works article")).to_have_count(count)


def login(page, url, username, password):
    page.goto(url)
    expect(page.locator(".brand")).to_contain_text("JAVA")
    ready(page, 0)
    button(page, "登录").click()
    form = page.locator("#login-form")
    form.get_by_label("账号").fill(username)
    form.get_by_label("密码").fill(password)
    button(form, "登录").click()
    expect(page.locator("#identity")).to_have_text(username)
    ready(page, 0)


def contribute(page, url, art, title, *, blocked=False):
    requests = []

    def observe(request):
        if request.url == url + "/api/contributions":
            requests.append(request)

    page.on("request", observe)
    page.locator("#contribute").click()
    form = page.locator("#upload-form")
    form.get_by_label("作品标题").fill(title)
    form.get_by_label("图片文件").set_input_files({"name": "moon.png", "mimeType": "image/png", "buffer": art})
    expect(form.locator("#preview")).to_be_visible()
    submit = button(form, "确认公开入藏")
    submit.click()
    expect(form).to_be_visible()
    assert not requests, "选图或未确认时发起了上传"
    form.get_by_role("checkbox").check()
    with page.expect_response(url + "/api/contributions") as result:
        submit.click()
    response = result.value
    page.remove_listener("request", observe)
    assert len(requests) == 1
    assert response.request.headers["x-world-client"] == "java-mvp"
    # Chromium may omit multipart file bodies from its network inspector.
    key = UUID(page.evaluate('window.lastUploadId'))
    assert key.version == 4
    if blocked:
        assert 400 <= response.status < 500, response.status
        expect(form.get_by_role("alert")).to_contain_text(response.json()["message"])
        button(form, "关闭").click()
        return
    assert response.ok, (response.status, response.text())
    ready(page, 1)
    expect(page.locator("#title")).to_have_text("我的收藏")
    expect(page.locator("article h3")).to_have_text(TITLE)
    return response.json(), key


def save_note(page, value):
    field = page.get_by_label("私人备注")
    expect(field).to_have_value("")
    field.fill(value)
    button(page, "保存备注").click()
    expect(button(page, "已保存")).to_be_visible()
    page.locator("#refresh").click()
    expect(page.get_by_label("私人备注")).to_have_value(value)


def confirm(page, action):
    page.once("dialog", lambda dialog: dialog.accept())
    button(page, action).click()


def check_layout(page, screenshot=None):
    image = page.locator(".frame img")
    expect(image).to_be_visible(timeout=20000)
    page.wait_for_function("document.querySelector('.frame img')?.naturalWidth > 0")
    assert image.evaluate("img => getComputedStyle(img).objectFit === 'contain'")
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), page.viewport_size
    if screenshot:
        TARGET.mkdir(exist_ok=True)
        page.screenshot(path=TARGET / screenshot, full_page=True)


def concurrent_uploads(url, a, b):
    """Release twenty HTTP clients together against a second, new synthetic image."""
    from concurrent.futures import ThreadPoolExecutor
    from threading import Barrier
    from urllib.request import Request, build_opener, ProxyHandler
    from uuid import uuid4
    import json

    data = BytesIO()
    second = Image.new('RGB', (560, 680), '#e4c895')
    sky = ImageDraw.Draw(second)
    sky.ellipse((110, 72, 450, 412), fill='#bd5d3d')
    sky.polygon([(0, 260), (350, 450), (560, 300), (560, 680), (0, 680)], fill='#4e7566')
    sky.polygon([(0, 420), (120, 363), (560, 522), (560, 680), (0, 680)], fill='#24413a')
    for x in [106, 175, 348, 453]:
        sky.polygon([(x, 425-x//4), (x-40, 560-x//4), (x+42, 560-x//4)], fill='#173031')
    second.save(data, 'PNG')
    cookies = ['; '.join(f"{c['name']}={c['value']}" for c in page.context.cookies(url)) for page in (a, b)]
    gate = Barrier(20, timeout=12)

    def send(i):
        boundary = uuid4().hex
        fields = {'requestId': str(uuid4()), 'title': '松林落日', 'destination': 'public'}
        payload = ''.join(f'--{boundary}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'
                          for k, v in fields.items()).encode()
        payload += (f'--{boundary}\r\nContent-Disposition: form-data; name="image"; filename="test.png"\r\n'
                    'Content-Type: image/png\r\n\r\n').encode() + data.getvalue() + f'\r\n--{boundary}--\r\n'.encode()
        req = Request(url + '/api/contributions', data=payload, headers={
            'Content-Type': f'multipart/form-data; boundary={boundary}',
            'X-World-Client': 'java-mvp', 'Cookie': cookies[i % 2]})
        client = build_opener(ProxyHandler({}))
        gate.wait()
        with client.open(req, timeout=20) as response:
            return json.load(response)

    with ThreadPoolExecutor(max_workers=20) as pool:
        results = list(pool.map(send, range(20)))
    assert sum(not item['matched'] for item in results) == 1, results
    ids = {item['artifactId'] for item in results}
    assert len(ids) == 1, results
    for page in (a, b):
        entries = page.request.get(url + '/api/collection').json()
        assert sum(row['id'] in ids for row in entries) == 1
    print('PASS HTTP: 20 并发贡献，1 次新建，19 次复用，两个账号均仅新增 1 条收藏。')
    return ids.pop()


def exhibition(a, b, admin, url, moon, forest, screenshots):
    # Reset A's first collection and leave B with a piece to collect from the wall.
    headers = {'X-World-Client': 'java-mvp'}
    assert a.request.post(f'{url}/api/collection/{moon}', headers=headers).ok
    assert a.request.put(f'{url}/api/collection/{moon}', headers=headers, data={'note': NOTE_A}).ok
    assert b.request.delete(f'{url}/api/collection/{forest}', headers=headers).ok
    button(a, '主题展览').click()
    a.locator('#new-exhibition').click()
    form = a.locator('#exhibition-form')
    form.locator('[name=title]').fill('等到月亮上山')
    form.locator('[name=intro]').fill('沿着暮色穿过松林，在最后一班车到来之前，看一眼天边。')
    for number in [forest, moon]:
        form.locator(f'#picker [data-id="{number}"]').click()
    night = form.locator(f'#lineup [data-id="{moon}"]')
    night.locator('.move-up').click()
    night.locator('[name=frame]').select_option('black')
    night.locator('[name=caption]').fill('月台上，第一位旅客在等谁？')
    day = form.locator(f'#lineup [data-id="{forest}"]')
    day.locator('[name=frame]').select_option('ivory')
    day.locator('[name=caption]').fill('山的另一边，太阳还没落下。')
    form.locator('#save-exhibition').click()
    view = a.locator('#exhibition-view')
    expect(view).to_contain_text('仅自己可见')
    sid = view.get_attribute('data-id')
    path = f'{url}/api/exhibitions/{sid}'
    assert b.request.get(path).status == 404
    assert not b.request.get(url + '/api/exhibitions').json()
    expect(a.locator('#wall .exhibit').first).to_have_attribute('data-id', str(moon))
    expect(a.locator('#wall .exhibit').first).to_have_attribute('data-frame', 'black')
    a.locator('#edit-exhibition').click()
    expect(night.locator('[name=caption]')).to_have_value('月台上，第一位旅客在等谁？')
    day.locator('[name=caption]').fill('另一边的太阳，还没落下。')
    form.locator('#save-exhibition').click()
    expect(view).to_contain_text('另一边的太阳，还没落下。')
    confirm(a, '公开展览')
    expect(a.locator('#withdraw-exhibition')).to_be_visible()
    assert NOTE_A not in b.request.get(path).text()
    link = a.locator('#exhibition-link').evaluate('link => link.href')
    guest = a.context.browser.new_page(viewport={'width': 390, 'height': 820})
    guest.goto(link)
    expect(guest.locator('#wall .exhibit')).to_have_count(2)
    expect(guest.locator('#withdraw-exhibition')).to_be_hidden()
    assert guest.request.get(url + '/api/me').status == 401
    button(b, '主题展览').click()
    b.locator(f'.exhibition-card[data-id="{sid}"] .visit-exhibition').click()
    expect(b.locator('#wall .exhibit')).to_have_count(2)
    expect(b.locator('#wall .plaque').first).to_have_text('月台上，第一位旅客在等谁？')
    expect(b.locator('#withdraw-exhibition')).to_be_hidden()
    b.wait_for_function("[...document.querySelectorAll('#wall img')].every(i => i.naturalWidth > 0)")
    assert b.evaluate('document.documentElement.scrollWidth <= innerWidth')
    if screenshots:
        b.screenshot(path=TARGET / 'exhibition-mobile.png', full_page=True)
        b.set_viewport_size({'width': 1440, 'height': 1024})
        b.screenshot(path=TARGET / 'exhibition.png', full_page=True)
    piece = b.locator(f'#wall .exhibit[data-id="{forest}"]')
    piece.locator('.collect').click()
    expect(piece.locator('.collect')).to_have_text('已收藏')
    assert len(b.request.get(url+'/api/collection').json()) == 2
    assert admin.request.post(f'{url}/api/admin/holdings/{moon}/suspend', headers=headers).ok
    b.locator('#refresh-exhibition').click()
    expect(b.locator('#wall .exhibit')).to_have_count(1)
    assert b.request.get(url + '/api/exhibitions').json()[0]['coverId'] == forest
    assert admin.request.post(f'{url}/api/admin/holdings/{moon}/restore', headers=headers).ok
    b.locator('#refresh-exhibition').click()
    expect(b.locator('#wall .exhibit')).to_have_count(2)
    confirm(a, '撤回展览')
    expect(a.locator('#publish-exhibition')).to_be_visible()
    assert b.request.get(path).status == 404
    guest.reload()
    expect(guest.locator('#message')).to_contain_text('找不到这场展览')
    expect(guest.locator('#wall')).to_have_count(0)
    guest.close()
    b.locator('#refresh-exhibition').click()
    expect(b.locator('#wall')).to_have_count(0)
    expect(b.locator('#message')).to_contain_text('找不到这场展览')
    entries = b.request.get(url+'/api/collection').json()
    assert {i['id']:i['note'] for i in entries} == {moon: NOTE_B, forest: ''}
    print('PASS Exhibition: 双图排序、私密编辑、发布、观展收藏、下架换封面、恢复与撤展。')


def exercise(browser, url, screenshots):
    errors = []
    a, b, admin = [browser.new_page(viewport={"width": 1440, "height": 960}, locale="zh-CN") for _ in range(3)]
    for page in (a, b, admin):
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.add_init_script('''
            const send = window.fetch;
            window.fetch = function(input, init) {
                if (input === '/api/contributions') window.lastUploadId = init.body.get('requestId');
                return send.apply(this, arguments);
            };
        ''')
    login(admin, url, "operator", "gallery-ops")
    expect(admin.locator("#title")).to_have_text("馆藏管理")
    login(a, url, "curator", "gallery-a")
    login(b, url, "visitor", "gallery-b")
    for page, path in [(admin, "/api/admin/holdings"), (a, "/api/collection"), (b, "/api/collection")]:
        response = page.request.get(url + path)
        if not response.ok or response.json() != []:
            raise RuntimeError(f"{path} 非空或无法访问，拒绝写入。请使用独立空库。")

    art = image_bytes()
    first, key_a = contribute(a, url, art, TITLE)
    assert first["matched"] is False, first
    number = first["artifactId"]
    save_note(a, NOTE_A)
    second, key_b = contribute(b, url, art, "同一张图，另一种解读")
    assert second["matched"] is True and second["artifactId"] == number, second
    assert key_a != key_b
    save_note(b, NOTE_B)
    for page, own, other in [(a, NOTE_A, NOTE_B), (b, NOTE_B, NOTE_A)]:
        collection = page.request.get(url + "/api/collection").json()
        assert len(collection) == 1 and collection[0]["id"] == number and collection[0]["note"] == own
        assert other not in str(collection)
    a.locator("#refresh").click()
    expect(a.get_by_label("私人备注")).to_have_value(NOTE_A)
    check_layout(a, "world-desktop.png" if screenshots else None)
    confirm(a, "移除收藏")
    ready(a, 0)
    button(a, "公共馆藏").click()
    ready(a, 1)
    expect(button(a, "加入收藏")).to_be_visible()
    public = a.request.get(url + "/api/holdings").json()
    assert len(public) == 1 and public[0]["id"] == number and public[0]["contributor"] == "curator"
    assert "note" not in public[0]
    media = [f"{url}/media/{number}/{kind}" for kind in ("original", "thumbnail", "download")]
    for address in media:
        response = b.request.get(address)
        assert response.ok, (address, response.status)
        if not address.endswith("thumbnail"):
            assert response.body() == art

    admin.locator("#refresh").click()
    ready(admin, 1)
    admin.locator('#queue summary').click()
    expect(admin.locator('#tasks')).to_contain_text('生成缩略图')
    expect(admin.locator('#tasks')).to_contain_text('清理副本')
    confirm(admin, "下架")
    expect(button(admin, "恢复")).to_be_visible()
    for page in (a, b):
        page.locator("#refresh").click()
        ready(page, 0)
        for address in media:
            status = page.request.get(address).status
            assert 400 <= status < 500, (address, status)
    contribute(a, url, art, TITLE, blocked=True)
    confirm(admin, "恢复")
    expect(button(admin, "下架")).to_be_visible()
    b.set_viewport_size({"width": 375, "height": 812})
    b.locator("#refresh").click()
    ready(b, 1)
    expect(b.get_by_label("私人备注")).to_have_value(NOTE_B)
    check_layout(b, "world-narrow.png" if screenshots else None)
    for address in media:
        assert b.request.get(address).ok, address
    a.locator("#refresh").click()
    ready(a, 1)
    button(a, "加入收藏").click()
    expect(a.get_by_label("私人备注")).to_have_value("")
    confirm(a, "移除收藏")
    ready(a, 0)
    forest = concurrent_uploads(url, a, b)
    exhibition(a, b, admin, url, number, forest, screenshots)
    button(b, "退出").click()
    expect(button(b, "登录")).to_be_visible()
    ready(b, 2)
    assert b.request.get(url + "/api/me").status == 401
    assert not errors, errors
    print(f"PASS Edge {browser.version}: 作品 #{number}，双账号同图、备注隔离、移除与再收藏、下架封锁与恢复、桌面与窄屏。")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default=os.getenv("WORLD_JAVA_URL", "http://127.0.0.1:8012"))
    parser.add_argument("--screenshots", action="store_true", help="将桌面与窄屏截图写到 java/target/")
    args = parser.parse_args()
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="msedge", headless=True)
        try:
            exercise(browser, args.url.rstrip("/"), args.screenshots)
        finally:
            browser.close()


if __name__ == "__main__":
    main()
