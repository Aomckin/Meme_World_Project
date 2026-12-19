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


def check_fps(page, style, initial):
    room = page.locator('#room')
    page.mouse.move(720,450)
    page.keyboard.down('h')
    page.keyboard.down('h')  # key repeat must not flip the mode back
    page.keyboard.up('h')
    page.wait_for_function('document.pointerLockElement === document.querySelector("#room")')
    expect(page.locator('.walk-head')).to_be_hidden()
    # No button is held. Check both axes, then line up a real painting at centre.
    page.mouse.move(770,415); frames(page)
    turned = page.evaluate(CAMERA)
    assert turned[3] > initial[3] and turned[4] > initial[4]
    page.mouse.move(882 if style=='atrium' else 736,450); frames(page)
    aim = page.evaluate(CAMERA)
    page.mouse.down(); page.mouse.up()
    expect(page.locator('#closeup')).to_be_visible()
    page.wait_for_function('document.pointerLockElement === null')
    frames(page); near = page.evaluate(CAMERA)
    page.mouse.move(620,470); frames(page)
    assert page.evaluate(CAMERA) == near and near[:3] != aim[:3]
    page.keyboard.press('Escape')
    page.wait_for_function('document.pointerLockElement === document.querySelector("#room")')
    frames(page)
    assert page.evaluate(CAMERA) == aim
    page.keyboard.press('r'); frames(page)
    page.mouse.wheel(0,-120); frames(page,6)
    assert 0 < initial[2]-page.evaluate(CAMERA)[2] < .30
    page.keyboard.press('h')
    page.wait_for_function('document.pointerLockElement === null')
    expect(page.locator('.walk-head')).to_be_visible()
    page.keyboard.press('r'); frames(page)
    page.mouse.move(760,430); frames(page)
    assert page.evaluate(CAMERA) == initial
    page.mouse.click(720,630)  # blank floor, not a painting
    page.wait_for_function('document.pointerLockElement === document.querySelector("#room")')
    expect(room).to_have_class('mouse-look locked')
    page.evaluate('document.exitPointerLock()')
    expect(page.locator('.walk-head')).to_be_visible()
    expect(page.locator('#closeup')).to_be_hidden()
    page.keyboard.press('r'); frames(page)
    print('PASS',style,'H, relative mouse, centre picking, resume, wheel, floor click and unlock',flush=True)


def check_tuning(page, initial, touch):
    page.locator('#right').click(); frames(page)
    pose = page.evaluate(CAMERA)
    assert pose[3:] != initial[3:]
    page.locator('#arrange').click()
    speed = page.get_by_role('slider', name='移动速度')
    sensitivity = page.get_by_role('slider', name='鼠标灵敏度')
    expect(speed).to_have_value('100')
    expect(sensitivity).to_have_value('100')
    assert page.locator('#guide').evaluate('el=>el.scrollWidth===el.clientWidth')
    speed.fill('50'); sensitivity.fill('145'); sensitivity.press('ArrowRight')
    expect(page.locator('#tuning output')).to_have_text(['50%','150%'])
    page.keyboard.press('Escape'); frames(page)
    assert page.evaluate(CAMERA) == pose
    page.keyboard.press('r'); frames(page)
    if not touch:
        # A 120-unit notch normally covers .288 m. At 50%, it should cover half.
        page.mouse.move(720,450); page.mouse.wheel(0,-120); frames(page,45)
        moved = page.evaluate(CAMERA)
        assert .13 < ((moved[2]-initial[2])**2 + (moved[0]-initial[0])**2)**.5 < .15
        page.keyboard.press('h')
        page.wait_for_function('document.pointerLockElement?.id === "room"')
        page.mouse.move(820,450); frames(page)
        turned = page.evaluate(CAMERA)
        # 100 mouse counts at 150% should turn .33 radians, regardless of speed.
        from math import atan2
        yaw = atan2(turned[3],-turned[5]) - atan2(initial[3],-initial[5])
        assert abs(yaw-.33) < .002, yaw
        page.keyboard.press('h')
        page.wait_for_function('document.pointerLockElement === null')
    page.reload()
    expect(page.locator('canvas.free-view')).to_have_attribute('data-loaded','30')
    page.locator('#room-index').click()
    expect(speed).to_have_value('50'); expect(sensitivity).to_have_value('150')
    page.locator('#tuning-reset').click()
    expect(page.locator('#tuning output')).to_have_text(['100%','100%'])
    page.keyboard.press('Escape'); frames(page)
    assert page.evaluate(CAMERA) == initial
    print('PASS speed, FPS sensitivity, unchanged pose, reload and defaults', flush=True)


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
        check_tuning(page,initial,touch)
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
            page.keyboard.press('r'); frames(page)
            check_fps(page,style,initial)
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
            page.keyboard.down('Shift'); page.keyboard.down('w')
            page.evaluate('''async () => {
                const read = '''+CAMERA+''';
                const start = performance.now();
                while(read()[2] >= -16) {
                    if (performance.now()-start > 25000) throw Error('Blocked before second doorway');
                    await new Promise(requestAnimationFrame);
                }
            }''')
            page.keyboard.up('w'); page.keyboard.up('Shift')
            after = page.evaluate(CAMERA)[2]
            frames(page,25)
            assert 0 <= after-page.evaluate(CAMERA)[2] < .15
            page.keyboard.press('r'); frames(page)
            page.keyboard.down('d')
            page.evaluate('''async () => {
                const read = '''+CAMERA+''';
                const start = performance.now();
                while(read()[0] <= 5.1) {
                    if (performance.now()-start > 18000) throw Error('Could not reach side wall');
                    await new Promise(requestAnimationFrame);
                }
            }''')
            frames(page,12); page.keyboard.up('d')
            assert 5.1 < page.evaluate(CAMERA)[0] < 5.4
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
