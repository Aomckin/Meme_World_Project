"""Exercise the two 3D museums in Edge. Only synthetic art, never a private sample."""
from pathlib import Path
import json
import tempfile

from PIL import Image
from playwright.sync_api import expect, sync_playwright
from accept_walk import build, preview_app, serve

ROOT = Path(__file__).resolve().parent.parent
# Observe the camera supplied to the real GPU pipeline without exposing a debug API.
CAMERA = '''() => {
    const gl=document.querySelector('canvas.free-view').getContext('webgl2');
    const program=gl.getParameter(gl.CURRENT_PROGRAM);
    const vector=name=>Array.from(gl.getUniform(program,gl.getUniformLocation(program,name)));
    return [...vector('eye'),...vector('forward')];
}'''


def frames(page, count=3):
    page.evaluate('''n=>new Promise(resolve=>{
        function step(){ if (--n===0) resolve(); else requestAnimationFrame(step); }
        requestAnimationFrame(step);
    })''', count)


def visit(browser, url, w, h, out):
    touch = w < 600
    page = browser.new_page(viewport={'width':w,'height':h},has_touch=touch,reduced_motion='reduce')
    page.set_default_timeout(12000)
    errors = []
    page.on('pageerror', lambda e: errors.append(str(e)))
    page.on('response', lambda r: errors.append(r.status) if r.status >= 400 else None)
    page.goto(url)
    for style in ('atrium','heritage'):
        page.locator(f'button[data-style={style}]').click()
        view = page.locator('canvas.free-view')
        expect(view).to_have_attribute('data-loaded','30')
        expect(view).to_have_attribute('data-count','30')
        expect(page.locator('#room')).to_have_attribute('data-style',style)
        frames(page)
        initial = page.evaluate(CAMERA)
        page.screenshot(path=str(out / f'{style}-{w}.png'))
        if touch:
            pad = page.locator('.free-stick').bounding_box()
            x,y = pad['x']+pad['width']/2,pad['y']+pad['height']/2
            page.mouse.move(x,y); page.mouse.down(); page.mouse.move(x,y-25)
            frames(page,5); page.mouse.up()
            assert page.evaluate(CAMERA)[2] < initial[2]
            page.locator('#reset').click()
        else:
            page.keyboard.down('w'); frames(page,6); page.keyboard.up('w')
            assert page.evaluate(CAMERA)[2] < initial[2]
            page.keyboard.down('e'); frames(page,5); page.keyboard.up('e')
            assert page.evaluate(CAMERA)[1] > initial[1]
            page.mouse.move(w/2,h/2); page.mouse.down(); page.mouse.move(w/2-140,h/2+45); page.mouse.up()
            frames(page)
            assert page.evaluate(CAMERA)[3:] != initial[3:]
            page.keyboard.press('r')
        frames(page)
        assert page.evaluate(CAMERA) == initial
        # An exposed painting on the front wall, selected by ray intersection.
        positions = {'atrium':(.70,.515),'heritage':(.515,.485)}
        x,y = positions[style]
        if touch:
            x,y = {'atrium':(.876,.51),'heritage':(.535,.49)}[style]
        click = page.touchscreen.tap if touch else page.mouse.click
        click(w*x,h*y)
        expect(page.locator('#closeup')).to_be_visible()
        assert page.locator('dialog[open], #closeup img').count() == 0
        frames(page)
        close = page.evaluate(CAMERA)
        assert close[:3] != initial[:3]
        page.screenshot(path=str(out / f'{style}-near-{w}.png'))
        page.keyboard.press('ArrowRight'); frames(page)
        assert page.evaluate(CAMERA) != close
        page.keyboard.press('Escape'); frames(page)
        assert page.evaluate(CAMERA) == initial
        if not touch and style == 'atrium':
            # Walk on axis through both openings. A solid side wall must stop movement.
            page.evaluate('''()=>{const el=document.querySelector('.free-view');
              for(let i=0;i<24;i++) el.dispatchEvent(new WheelEvent('wheel',{deltaY:-300}));}''')
            frames(page)
            assert page.evaluate(CAMERA)[2] < -16
            page.keyboard.press('r'); frames(page)
            page.mouse.move(w/2,h/2); page.mouse.down(); page.mouse.move(10,h/2); page.mouse.up()
            page.evaluate('''()=>{for(let i=0;i<10;i++) document.querySelector('.free-view').dispatchEvent(new WheelEvent('wheel',{deltaY:-300}));}''')
            frames(page)
            assert 5 < page.evaluate(CAMERA)[0] < 5.4
        page.locator('#next').click()
        expect(view).to_have_attribute('data-loaded','1')
        expect(page.locator('#room')).to_have_attribute('data-room','2')
        page.locator('#previous').click()
        expect(view).to_have_attribute('data-loaded','30')
        assert not errors,errors
        print('PASS',w,style,'30 works, camera, approach, return, next building',flush=True)
    page.close()


def main():
    out = ROOT / '.runtime/free-qa'
    out.mkdir(exist_ok=True,parents=True)
    with tempfile.TemporaryDirectory() as tmp, sync_playwright() as pw:
        root=Path(tmp)
        art=build(root/'demo')
        sizes=[]
        for n in range(31):
            with Image.open(art[n%3]) as im:
                im.thumbnail((660,660))
                im.save(root/f'{n+1}.png')
                sizes.append(im.size)
        (root/'sizes.json').write_text(json.dumps(sizes),encoding='utf-8')
        app=preview_app(root)
        with serve(app) as base:
            browser=pw.chromium.launch(channel='msedge',headless=True)
            for w,h in [(1440,900),(390,844)]:
                visit(browser,base+app.state.entry+'/',w,h,out)
            browser.close()


if __name__=='__main__':
    main()
