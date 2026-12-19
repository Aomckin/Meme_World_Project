"""Browser acceptance for the three rooms, with locally generated art only."""
from contextlib import contextmanager
import json
from pathlib import Path
import socket
import sys
import tempfile
from threading import Thread

from PIL import Image
from playwright.sync_api import sync_playwright, expect
import uvicorn

from demo_art import build

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))
from world.preview import preview_app


@contextmanager
def serve(app):
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        sock.listen()
        server = uvicorn.Server(uvicorn.Config(app, log_level='warning', access_log=False, proxy_headers=False))
        thread = Thread(target=server.run, kwargs={'sockets':[sock]}, daemon=True)
        thread.start()
        try:
            yield f'http://127.0.0.1:{sock.getsockname()[1]}'
        finally:
            server.should_exit = True
            thread.join(10)


# Pick the most exposed painting, not an offscreen or foreshortened one.
HIT = '''selector => {
  let best;
  for (const target of document.querySelectorAll(selector)) {
    const r = target.getBoundingClientRect();
    const x = (Math.max(r.left,0)+Math.min(r.right,innerWidth))/2;
    const y = (Math.max(r.top,72)+Math.min(r.bottom,innerHeight-74))/2;
    const seen = document.elementFromPoint(x,y);
    if (!seen || !target.contains(seen)) continue;
    const area = Math.min(r.width,innerWidth)*Math.min(r.height,innerHeight);
    if (!best || best.area < area) best = {x,y,area};
  }
  return best;
}'''


def art_for_demo(directory):
    art = build(directory / 'demo')
    sizes = []
    for i in range(13):
        # Include extreme-aspect fixtures beyond the normal introductory wall.
        with Image.open(art[i % 3]) as im:
            if i >= 6:
                im = im.resize([(155,620),(680,170),(160,160)][i % 3])
            sizes.append(im.size)
            im.save(directory / f'{i+1}.png')
    (directory / 'sizes.json').write_text(json.dumps(sizes))


def check(browser, url, width, height, out):
    page = browser.new_page(viewport={'width':width,'height':height}, has_touch=width < 600)
    page.set_default_timeout(8000)
    errors = []
    page.on('pageerror',lambda e:errors.append(str(e)))
    page.on('console',lambda m:errors.append(m.text) if m.type == 'error' else None)
    page.goto(url)
    for name in ('rouge','salon','light'):
        page.locator(f'button[data-style={name}]').click()
        stage = page.locator('#room')
        expect(stage).to_have_attribute('data-style', name)
        expect(stage.locator('[data-art]')).to_have_count(6)
        page.wait_for_function('''() => [...document.querySelectorAll('#room img')].every(im=>im.complete && im.naturalWidth)''')
        page.wait_for_function("() => !document.querySelector('#room').getAnimations().length")
        page.screenshot(path=str(out / f'{name}-{width}.png'))
        hit = page.evaluate(HIT,'[data-art]')
        door = page.evaluate(HIT,'[data-door]')
        print(width,name,'art',bool(hit),'door',bool(door),'errors',errors,flush=True)
        assert hit and door and not errors, (name,width,errors)
        click = page.touchscreen.tap if width < 600 else page.mouse.click
        click(hit['x'],hit['y'])
        expect(page.locator('#closeup')).to_be_visible()
        assert page.locator('#closeup img').count() == 0
        page.locator('#room img').first.evaluate('img=>img.decode()')
        page.locator('#after').click()
        page.keyboard.press('Escape')
        expect(page.locator('#closeup')).not_to_be_visible()
        expect(stage).not_to_have_attribute('inert','')
        door = page.evaluate(HIT,'[data-door]')
        assert door, (name,'door unavailable after returning')
        click(door['x'],door['y'])
        expect(stage).to_have_attribute('data-room', '2')
        page.keyboard.press('ArrowRight')
        page.locator('#previous').click()
        expect(stage).to_have_attribute('data-room', '1')
        page.locator('#quiet').click()
        expect(page.locator('.walk-head')).to_be_hidden()
        page.locator('#restore').click()
        page.locator('#arrange').click()
        expect(page.locator('#tuning')).to_be_hidden()
        page.locator('#capacity').select_option('2')
        expect(stage.locator('[data-art]')).to_have_count(2)
        page.locator('#scale').fill('75')
        page.locator('#rooms button').last.click()
        expect(stage).to_have_attribute('data-room', '7')
        expect(stage.locator('[data-art]')).to_have_count(1)
        page.locator('#next').click()
        expect(stage).to_have_attribute('data-room', '1')
        page.locator('#arrange').click()
        page.locator('#capacity').select_option('6')
        page.locator('#scale').fill('100')
        page.keyboard.press('Escape')
        assert not errors, errors
    page.close()


def main():
    out = ROOT / '.runtime/walk-qa'
    out.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory() as temp, sync_playwright() as pw:
        root = Path(temp)
        art_for_demo(root)
        app = preview_app(root)
        with serve(app) as base:
            browser = pw.chromium.launch(channel='msedge', headless=True)
            for w,h in [(1440,900),(390,844)]:
                check(browser,base+app.state.entry+'/',w,h,out)
            browser.close()
    print('PASS: all rooms, doors, zoom, controls, touch and sizing')


if __name__ == '__main__':
    main()
