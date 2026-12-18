"""One local, private showroom. No World DB, login, import, or publishing routes."""
import argparse
import io
import json
import os
import secrets
import socket
import tempfile
import webbrowser
from contextlib import asynccontextmanager
from pathlib import Path

import uvicorn
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from PIL import Image
from starlette.middleware.trustedhost import TrustedHostMiddleware

from world.app import ROOT, page
from world.vault_reader import VaultReader, VaultThumbnailNotFound, _snapshot

SAMPLE = ROOT / '.runtime' / 'private-walk'


def sample_library(source: Path, target: Path, count: int) -> None:
    if target.exists():
        raise FileExistsError('试展目录已存在，不覆盖。')
    reader = VaultReader(source)
    with _snapshot(source) as db:
        candidates = [r[0] for r in db.execute('''
            SELECT i.id FROM meme_images i JOIN memes m ON m.id=i.meme_id AND m.vault_id=i.vault_id
            WHERE i.thumbnail_path IS NOT NULL ORDER BY random() LIMIT ?''', (count * 2,))]
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as scratch:
        gallery = Path(scratch) / 'images'
        gallery.mkdir()
        sizes = []
        for image_id in candidates:
            try:
                data = reader.thumbnail(image_id)
            except VaultThumbnailNotFound:
                continue
            with Image.open(io.BytesIO(data), formats=['PNG']) as image:
                image.verify()
                sizes.append(image.size)
            (gallery / f'{len(sizes)}.png').write_bytes(data)
            if len(sizes) == count:
                break
        if len(sizes) != count:
            raise ValueError(f'仅有 {len(sizes)} 张可用缩略图，未生成试展。')
        (gallery / 'sizes.json').write_text(json.dumps(sizes), encoding='utf-8')
        gallery.rename(target)


def preview_app(directory: Path, *, url: str = '') -> FastAPI:
    sizes = json.loads((directory / 'sizes.json').read_text(encoding='utf-8'))
    prefix = '/visit/' + secrets.token_urlsafe(24)

    @asynccontextmanager
    async def begin(app):
        if url:
            address = url + prefix + '/'
            print('临时私人试展，仅限本机；请勿转发地址。按 Ctrl+C 结束。\n' + address, flush=True)
            webbrowser.open(address)
        yield

    app = FastAPI(lifespan=begin, openapi_url=None, docs_url=None, redoc_url=None)
    app.state.entry = prefix
    app.add_middleware(TrustedHostMiddleware, allowed_hosts=['127.0.0.1'])
    app.mount('/static/rooms', StaticFiles(directory=ROOT / 'world/static/rooms'))

    @app.middleware('http')
    async def private(request, call_next):
        response = await call_next(request)
        response.headers['Cache-Control'] = 'private, no-store'
        response.headers['Referrer-Policy'] = 'no-referrer'
        response.headers['Cross-Origin-Resource-Policy'] = 'same-origin'
        response.headers['Content-Security-Policy'] = "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'"
        return response

    @app.get(prefix + '/')
    def exhibition(request: Request):
        items = [dict(title=f'藏品 {i:03}', plaque='私人试展 · Vault 缩略图', frame='brass',
                      thumb=f'{prefix}/{i}.png', original=f'{prefix}/{i}.png', width=w, height=h)
                 for i, (w, h) in enumerate(sizes, start=1)]
        return page(request, 'walk', title='迷因收藏室', subtitle='私人试展', items=items, back=None)

    @app.get(prefix + '/{number}.png')
    def image(number: int):
        if not 1 <= number <= len(sizes):
            raise HTTPException(404)
        return FileResponse(directory / f'{number}.png', media_type='image/png')

    return app


def main():
    parser = argparse.ArgumentParser(description='本机试展：只打开已经生成的私有样本。')
    parser.add_argument('--sample', action='store_true', help='明确从 Vault 随机抽取 240 张测试缩略图，然后退出')
    args = parser.parse_args()
    if args.sample:
        source = Path(os.getenv('WORLD_VAULT_DIR', ROOT.parent / 'Meme Vault' / 'data'))
        sample_library(source, SAMPLE, 240)
        print('已抽取 240 张测试缩略图；未写入 World 或 Vault 数据库。')
        return
    if not (SAMPLE / 'sizes.json').is_file():
        raise SystemExit('未找到私人试展样本。请按 README 说明先生成样本。')
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        sock.listen()
        app = preview_app(SAMPLE, url=f'http://127.0.0.1:{sock.getsockname()[1]}')
        server = uvicorn.Server(uvicorn.Config(app, access_log=False, proxy_headers=False))
        server.run(sockets=[sock])


if __name__ == '__main__':
    main()
