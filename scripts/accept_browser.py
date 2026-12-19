"""Exercise the real browser flow against a fresh local World data directory."""
from pathlib import Path
import os

from playwright.sync_api import expect, sync_playwright

from demo_art import build

ROOT = Path(__file__).resolve().parent.parent
URL = f"http://127.0.0.1:{os.getenv('WORLD_PORT', '8011')}"
TITLE = "荒诞主义互联网艺术展"
WORKS = [
    ("月球便利店", "月球便利店", "月面永远营业。橱窗出售饥饿、失眠和一只不能寄存的猫。", "wood"),
    ("情绪缓冲中", "情绪缓冲中", "一台还在等信号的旧电视。猫已读取画面，情绪仍在传输。", "brass"),
    ("请勿投喂算法", "请勿投喂算法", "一只鸽子在等待手里的面包屑，也在等待下一条推荐。", "ebony"),
]


def enter(page, username, password):
    page.goto(URL + "/login")
    page.get_by_label("账号", exact=True).fill(username)
    page.get_by_label("密码", exact=True).fill(password)
    page.get_by_role("button", name="登录", exact=True).click()
    expect(page.get_by_role("heading", name="我的收藏", exact=True)).to_be_visible()


def goto(page, path, status=200):
    response = page.goto(URL + path)
    assert response is not None and response.status == status, (path, response.status if response else None)


def check_wall(page, expected_count):
    frames = page.locator(".gallery-wall img")
    expect(frames).to_have_count(expected_count)
    for frame in frames.all():
        expect(frame).to_be_visible()
        geometry = frame.evaluate("""el => ({
          w: el.naturalWidth, h: el.naturalHeight,
          displayed: el.getBoundingClientRect().width / el.getBoundingClientRect().height,
          rect: el.getBoundingClientRect().toJSON(),
          viewport: innerWidth, fit: getComputedStyle(el).objectFit
        })""")
        assert geometry["w"] > 0 and geometry["h"] > 0, geometry
        assert abs(geometry["displayed"] - geometry["w"] / geometry["h"]) < 0.035, geometry
        assert geometry["fit"] == "contain", geometry
        assert geometry["rect"]["left"] >= 0 and geometry["rect"]["right"] <= geometry["viewport"], geometry
    assert page.evaluate("document.documentElement.scrollWidth === innerWidth")


def main():
    photos = ROOT / '.runtime' / 'acceptance'
    art = build(ROOT / ".runtime/demo-originals")
    photos.mkdir(exist_ok=True)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="msedge", headless=True)
        a_context = browser.new_context(viewport={"width": 1440, "height": 960}, locale="zh-CN")
        b_context = browser.new_context(viewport={"width": 1440, "height": 960}, locale="zh-CN")
        a, b = a_context.new_page(), b_context.new_page()
        errors = []
        for page in (a, b):
            page.on("pageerror", lambda error: errors.append(str(error)))
        enter(a, "curator", os.getenv("WORLD_CURATOR_PASSWORD", "gallery-a"))
        enter(b, "visitor", os.getenv("WORLD_VISITOR_PASSWORD", "gallery-b"))
        assert a.request.get(URL + "/api/collection").json() == [], "请对空的 World 演示数据目录运行"
        assert b.request.get(URL + "/api/collection").json() == []

        a.set_default_timeout(9000)
        b.set_default_timeout(9000)
        local = a.locator('#local-list .entry')
        expect(a.locator('#keep-local')).to_be_enabled()
        traffic = []
        def record(request):
            if request.url.startswith(('http:', 'https:')):
                traffic.append(request.url)
        a.on('request', record)
        a.get_by_label('藏品名称').fill('取消公开的图片')
        a.get_by_label('图片文件').set_input_files(art[0])
        a.once('dialog', lambda d: d.dismiss())
        a.get_by_role('button', name='贡献给公共馆藏').click()
        expect(a.locator('#donate')).to_be_enabled()
        a_context.set_offline(True)
        for (title, _, _, _), original in zip(WORKS, art, strict=True):
            a.get_by_label('藏品名称').fill(title)
            a.get_by_label('图片文件').set_input_files(original)
            a.get_by_label('藏品名称').press('Enter')
            a.get_by_role('button', name='仅存本机').click()
            expect(local.filter(has_text=title)).to_be_visible()
        cached = local.filter(has_text=WORKS[0][0])
        cached.get_by_label('本机标签').fill('仅本机搜索')
        cached.get_by_label('本机描述').fill('不随文件发送')
        cached.get_by_role('button', name='保存本机记录').click()
        expect(cached.get_by_role('status')).to_contain_text('已保存')
        a.get_by_label('搜索本机私藏').fill('仅本机搜索')
        expect(a.locator('#local-list .entry:visible')).to_have_count(1)
        assert cached.locator('img').get_attribute('src').startswith('blob:')
        cached.locator('img').evaluate('img => img.decode()')
        with a.expect_download() as saved:
            cached.get_by_role('link', name='另存原图').click()
        assert saved.value.path().read_bytes() == art[0].read_bytes()
        a.get_by_label('搜索本机私藏').fill('')
        a.once('dialog', lambda d: d.accept())
        local.first.get_by_role('button', name='移除本机私藏').click()
        expect(local).to_have_count(2)
        assert traffic == [], traffic
        a.remove_listener('request', record)
        a_context.set_offline(False)
        a.reload()
        expect(cached.get_by_label('本机描述')).to_have_value('不随文件发送')
        expect(local).to_have_count(2)
        assert not a.request.get(URL + '/api/collection').json()
        assert not b.request.get(URL + '/api/holdings').json()['items']
        for kind in ('original', 'thumbnail', 'download'):
            assert b.request.get(URL + '/media/1/' + kind).status == 404
        # The same browser profile, but another account, must not show these cards.
        old_tab = a_context.new_page()
        goto(old_tab, '/collection')
        expect(old_tab.locator('#local-list .entry')).to_have_count(2)
        a.get_by_role('button', name='退出').click()
        expect(old_tab.get_by_role('button', name='登录', exact=True)).to_be_visible()
        expect(old_tab.locator('#local-list .entry')).to_have_count(0)
        old_tab.close()
        enter(a, 'visitor', os.getenv('WORLD_VISITOR_PASSWORD', 'gallery-b'))
        expect(a.locator('#local-count')).to_have_text('0 件')
        enter(a, 'curator', os.getenv('WORLD_CURATOR_PASSWORD', 'gallery-a'))
        expect(local).to_have_count(2)
        for title, *_ in WORKS[:2]:
            card = local.filter(has_text=title)
            card.get_by_text('贡献此原件', exact=True).click()
            # Chromium omits multipart file bodies from Playwright Request.post_data_buffer.
            # Inspect the FormData at the fetch boundary without changing the real request.
            a.evaluate('''() => {
                const send = window.fetch;
                window.fetch = function(url, options) {
                  if (url === '/collection/upload') {
                    const fields = Array.from(options.body.entries(), ([k, v]) => [k, v instanceof Blob ? v.name : v]);
                    sessionStorage.setItem('observed-upload', JSON.stringify(fields));
                  }
                  return send.apply(this, arguments);
                };
            }''')
            with a.expect_navigation():
                card.get_by_role('button', name='确认贡献').click()
            assert a.evaluate("JSON.parse(sessionStorage.getItem('observed-upload'))") == [
                ['title', title], ['destination', 'public'], ['image', 'artwork']]
            a.evaluate("sessionStorage.removeItem('observed-upload')")
            expect(a.locator('[id^=entry-]').filter(has_text=title)).to_have_count(1)
        expect(cached.get_by_label('本机标签')).to_have_value('仅本机搜索')
        a.get_by_label('藏品名称').fill(WORKS[2][0])
        a.get_by_label('图片文件').set_input_files(art[2])
        a.once('dialog', lambda d: d.accept())
        a.get_by_role('button', name='贡献给公共馆藏').click()
        expect(a.locator('[id^=entry-]')).to_have_count(3)
        a.reload()
        uploaded = {row["title"]: row for row in a.request.get(URL + "/api/collection").json()}
        assert len(uploaded) == 3
        lunar = uploaded[WORKS[0][0]]
        lunar_entry = a.locator(f"#entry-{lunar['id']}")
        lunar_entry.get_by_label("私人描述").fill("这条记录只属于策展人。")
        lunar_entry.get_by_label("私人标签").fill("夜猫子")
        lunar_entry.get_by_role("button", name="保存私人记录").click()
        private_media = f"/media/{lunar['artifact_id']}"
        for kind in ('original', 'thumbnail'):
            assert b.request.get(URL + private_media + '/' + kind).ok

        a.get_by_role("link", name="策展室", exact=True).click()
        a.get_by_label("展览名称").fill(TITLE)
        a.get_by_label("策展序言").fill(
            "一只猫、一台旧电视，还有一份永远刷新不完的推荐。"
            "把这些熟悉的互联网片段装进画框，看看日常如何变得荒诞。"
        )
        a.get_by_role("button", name="创建私人展览").click()
        expect(a.get_by_role("heading", name=TITLE, exact=True)).to_be_visible()
        editor = a.url.removeprefix(URL)
        show_id = editor.rsplit("/", 1)[-1]
        show = f"/exhibitions/{show_id}"
        goto(b, show, 404)

        for i in (1, 0, 2):
            title, display_title, plaque, frame = WORKS[i]
            a.get_by_label(f"选择 {title}", exact=True).check()
            a.get_by_role("button", name="挂上墙").click()
            exhibit = a.locator(".studio-exhibit").filter(has=a.get_by_role("heading", name=title, exact=False))
            exhibit.get_by_label("展示标题").fill(display_title)
            exhibit.get_by_label("画框").select_option(frame)
            exhibit.get_by_label("铭牌文字").fill(plaque)
            exhibit.get_by_role("button", name="保存铭牌与画框").click()
        a.get_by_role("button", name="上移 月球便利店").click()
        a.reload()
        expect(a.locator(".studio-exhibit h3").first).to_contain_text("月球便利店")
        a.get_by_role("link", name="私人预览").click()
        expect(a.get_by_text("私人预览", exact=True)).to_be_visible()
        check_wall(a, 3)
        a.get_by_role('link', name='入馆漫游').click()
        expect(a.locator('canvas.free-view')).to_have_attribute('data-count','3')
        assert b.request.get(URL + show + '/walk?preview=true').status == 404
        assert b.request.get(URL + show + '/walk').status == 404

        goto(b, '/holdings')
        expect(b.locator('.entry')).to_have_count(3)
        assert '夜猫子' not in b.content() and '只属于策展人' not in b.content()
        goto(a, editor)
        a.get_by_role("button", name="公开展览", exact=True).click()
        expect(a.get_by_role("link", name="公开入口")).to_be_visible()
        a.screenshot(path=str(photos / "studio.png"), full_page=True, animations="disabled")

        goto(b, "/")
        b.get_by_role("link", name="进入展厅").click()
        expect(b.get_by_role("heading", name=TITLE)).to_be_visible()
        check_wall(b, 3)
        b.screenshot(path=str(photos / "gallery-desktop.png"), full_page=True, animations="disabled")
        b.get_by_role('link', name='入馆漫游').click()
        expect(b.locator('canvas.free-view')).to_have_attribute('data-loaded','3')
        with b.expect_response(lambda r: r.url.endswith('/original')) as original:
            b.mouse.click(1008, 460)
        assert original.value.ok
        expect(b.locator('#closeup a')).to_be_visible()
        assert b.locator('dialog[open]').count() == 0
        b.keyboard.press('Escape')
        b.locator('button[data-style=rouge]').click()
        expect(b.locator('#room [data-art]')).to_have_count(3)
        b.locator('#room [data-art]').nth(1).click()
        expect(b.locator('#closeup')).to_be_visible()
        b.locator('#room [data-art] img').nth(1).evaluate('img => img.decode()')
        assert b.locator('#room [data-art] img').nth(1).get_attribute('src').endswith('/original')
        b.keyboard.press('Escape')
        b.get_by_role('link', name='返回展览').click()
        b.get_by_role("link", name="查看展品：月球便利店").click()
        b.get_by_role("button", name="加入我的收藏").click()
        expect(b.get_by_role("link", name="已收藏 · 查看我的收藏")).to_be_visible()
        b.get_by_role("link", name="已收藏 · 查看我的收藏").click()
        expect(b.get_by_label("私人描述")).to_have_value("")
        expect(b.get_by_label("私人标签")).to_have_value("")
        b.get_by_label("私人描述").fill("想起凌晨的便利店。")
        b.get_by_role("button", name="保存私人记录").click()
        b.reload()
        expect(b.get_by_label("私人描述")).to_have_value("想起凌晨的便利店。")

        # Remove the exhibit, then restore it for the next permission check and final demo.
        goto(a, editor)
        a.get_by_role("button", name="移除展项 月球便利店").click()
        goto(b, show)
        check_wall(b, 2)
        assert b.request.get(URL + private_media + "/original").ok
        goto(a, editor)
        a.get_by_label('选择 月球便利店', exact=True).check()
        a.get_by_role("button", name="挂上墙").click()
        exhibit = a.locator(".studio-exhibit").filter(has=a.get_by_role("heading", name="月球便利店", exact=False))
        exhibit.get_by_label("铭牌文字").fill(WORKS[0][2])
        exhibit.get_by_role("button", name="保存铭牌与画框").click()
        a.get_by_role("button", name="上移 月球便利店").click()
        a.get_by_role("button", name="上移 月球便利店").click()

        a.get_by_role("button", name="撤回展览").click()
        goto(b, show, 404)
        assert b.request.get(URL + private_media + "/thumbnail").ok
        a.get_by_role("button", name="公开展览", exact=True).click()
        goto(a, "/collection")
        expect(a.locator(f"#entry-{lunar['id']} summary")).to_have_count(0)
        # A renamed byte-for-byte duplicate becomes B's independent entry without a new holding.
        goto(b, '/collection')
        b.get_by_label('藏品名称', exact=True).fill('换个名字')
        b.get_by_label('图片文件').set_input_files(art[1])
        b.once('dialog', lambda d: d.accept())
        b.get_by_role('button', name='贡献给公共馆藏', exact=True).click()
        expect(b.locator('#collection-result')).to_contain_text('已有这份原件')
        expect(b.locator('[id^=entry-]')).to_have_count(2)
        assert len(b.request.get(URL + '/api/holdings').json()['items']) == 3
        assert '换个名字' not in b.content()
        goto(b, f"/artifacts/{uploaded[WORKS[1][0]]['artifact_id']}")
        b.get_by_text('标注与另一件馆藏的关系', exact=True).click()
        b.get_by_label('目标公共馆藏编号').fill(str(lunar['artifact_id']))
        b.get_by_label('这件作品与目标的关系').select_option('same_meme')
        b.get_by_role('button', name='公开标注').click()
        expect(b.get_by_role('button', name='撤回我的标注')).to_be_visible()
        b.get_by_role('button', name='撤回我的标注').click()
        expect(b.get_by_role('button', name='撤回我的标注')).to_have_count(0)
        assert b.request.get(URL + private_media + '/original').ok

        # Independent concepts: two works in one concept, one crossover in both.
        goto(a, '/')
        a.get_by_role('link', name='迷因词典', exact=True).click()
        mids = []
        for title, meaning in [('月面夜班', '把夜班搬到月球'), ('永远加载中', '无限等待的比喻')]:
            a.get_by_text('创建迷因词条', exact=True).click()
            a.get_by_label('迷因名称').fill(title)
            a.get_by_label('迷因释义').fill(meaning)
            a.get_by_role('button', name='公开创建词条').click()
            expect(a.get_by_role('heading', name=title, exact=True)).to_be_visible()
            mids.append(a.url.split('/')[-1])
            goto(a, '/memes')
        goto(a, '/memes/'+mids[0])
        a.get_by_text('从账号收藏标注作品', exact=True).click()
        a.get_by_label('选择在架馆藏').select_option(str(lunar['artifact_id']))
        a.get_by_label('公开理由').fill('深夜仍然营业')
        a.get_by_role('button', name='确认标注归属').click()
        expect(a.locator('#works .entry')).to_have_count(1)
        crossover = uploaded[WORKS[1][0]]['artifact_id']
        goto(b, f'/artifacts/{crossover}')
        for index, mid in enumerate(mids, 1):
            b.get_by_text('标注所属迷因', exact=True).click()
            b.get_by_label('选择迷因').select_option(mid)
            b.get_by_label('公开理由').fill('二创同时表达两个梗')
            b.get_by_role('button', name='确认标注归属').click()
            expect(b.locator('#memes article')).to_have_count(index)
        b.get_by_text('标注与另一件馆藏的关系', exact=True).click()
        b.get_by_label('目标公共馆藏编号').fill(str(lunar['artifact_id']))
        b.get_by_label('这件作品与目标的关系').select_option('derived_from')
        b.get_by_role('button', name='公开标注').click()
        expect(b.get_by_role('button', name='撤回我的标注')).to_be_visible()
        goto(a, f'/artifacts/{crossover}')
        expect(a.locator('#memes article')).to_have_count(2)
        expect(a.get_by_role('button', name='撤回此归属')).to_have_count(0)
        a.get_by_role('link', name='月面夜班', exact=True).click()
        expect(a.locator('#works .entry')).to_have_count(2)
        expect(a.get_by_role('heading', name='词条内的改编')).to_be_visible()
        assert '夜猫子' not in a.content() and '只属于策展人' not in a.content()

        phone = browser.new_context(
            viewport={"width": 390, "height": 844}, device_scale_factor=1,
            is_mobile=True, has_touch=True, locale="zh-CN",
        )
        narrow = phone.new_page()
        narrow.set_default_timeout(9000)
        goto(narrow, '/memes')
        narrow.get_by_label('搜索迷因').fill('月球')
        narrow.get_by_role('button', name='搜索', exact=True).click()
        expect(narrow.locator('.collection-grid article')).to_have_count(1)
        narrow.get_by_role('link', name='月面夜班').click()
        expect(narrow.locator('#works .entry')).to_have_count(2)
        assert narrow.evaluate('document.documentElement.scrollWidth === innerWidth')
        narrow.get_by_role('link', name='永远加载中 #'+mids[1]).click()
        expect(narrow.locator('#works .entry')).to_have_count(1)
        narrow.get_by_role('link', name='月面夜班 #'+mids[0]).click()
        expect(narrow.locator('#works .entry')).to_have_count(2)
        narrow.get_by_role('link', name='查看藏品：情绪缓冲中').click()
        expect(narrow.locator('#memes article')).to_have_count(2)
        narrow.get_by_role('link', name='永远加载中', exact=True).click()
        expect(narrow.locator('#works .entry')).to_have_count(1)
        expect(narrow.get_by_role('heading', name='词条内的改编')).to_have_count(0)
        goto(narrow, show)
        check_wall(narrow, 3)
        narrow.screenshot(path=str(photos / "gallery-mobile.png"), full_page=True, animations="disabled")
        goto(narrow, '/register')
        narrow.get_by_label('本机账号').fill('night_owl')
        narrow.get_by_label('馆长昵称').fill('夜猫子')
        narrow.get_by_label('密码', exact=True).fill('test-only-2026')
        narrow.get_by_role('button', name='创建并进入展馆').click()
        narrow.get_by_label('展馆名称').fill('深夜画廊')
        narrow.get_by_label('展馆介绍').fill('一座只在午夜开门的展馆。')
        narrow.get_by_label('在展览目录开放展馆主页').check()
        narrow.get_by_role('button', name='保存展馆').click()
        expect(narrow.get_by_role('heading', name='深夜画廊')).to_be_visible()
        assert narrow.evaluate('document.documentElement.scrollWidth === innerWidth')
        goto(b, '/')
        b.get_by_role('link', name='深夜画廊').click()
        expect(b.get_by_text('一座只在午夜开门的展馆。')).to_be_visible()
        goto(a, '/collection')
        a.get_by_label('搜索我的收藏').fill('夜猫子')
        a.get_by_role('button', name='搜索').click()
        expect(a.locator('[id^=entry-]')).to_have_count(1)
        a.set_viewport_size({'width':390, 'height':844})
        expect(local).to_have_count(2)
        assert a.evaluate('document.documentElement.scrollWidth === innerWidth')
        goto(a, '/studio')
        a.get_by_label('展览名称').fill('窄屏私人展览')
        a.get_by_label('策展序言').fill('多选布展演练')
        a.get_by_role('button', name='创建私人展览').click()
        a.get_by_label('选择 月球便利店', exact=True).check()
        a.get_by_label('选择 情绪缓冲中', exact=True).check()
        assert a.evaluate('document.documentElement.scrollWidth === innerWidth')
        a.screenshot(path=str(photos / 'picker-mobile.png'), full_page=True)
        a.get_by_role('button', name='挂上墙').click()
        expect(a.locator('.studio-exhibit')).to_have_count(2)
        a.get_by_role('link', name='私人预览').click()
        check_wall(a, 2)
        assert b.request.get(a.url).status == 404
        assert not errors, errors
        print(f"PASS · 浏览器双账号流程 · {URL}{show} · 桌面 1440px / 窄屏 390px")
        browser.close()


if __name__ == "__main__":
    main()
