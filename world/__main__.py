import argparse
import getpass
import os
from contextlib import closing
from pathlib import Path

import uvicorn

from world.app import app, authenticate
from world.db import connect
from world.vault_reader import VaultReader


def enable_vault():
    if not (app.state.data / 'world.db').is_file():
        raise SystemExit('请先普通启动 World 并注册自己的本机账号。')
    username = input('允许浏览 Vault 的 World 账号（非演示账号）：').strip().lower()
    if not username or username in ('curator', 'visitor'):
        raise SystemExit('请使用自己注册的 World 账号。')
    password = getpass.getpass('验证此账号的 World 密码（不是 Vault 密码）：')
    with closing(connect(app.state.data / 'world.db')) as db:
        member = authenticate(db, username, password)
        if member is None:
            raise SystemExit('World 账号或密码不正确。')
    default_vault = Path(__file__).resolve().parents[2] / 'Meme Vault' / 'data'
    app.state.vault = VaultReader(os.getenv('WORLD_VAULT_DIR', default_vault))
    app.state.vault_user_id = member['id']
    print('本次启动已为该账号开启 Vault 只读浏览。')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description='本机迷因世界')
    parser.add_argument('--vault', action='store_true', help='验证本机账号后开启 Vault 只读浏览')
    args = parser.parse_args()
    port = int(os.getenv('WORLD_PORT', '8011'))
    if not 1024 <= port <= 65535 or port == 8002:
        raise SystemExit('请选择 1024–65535 内的 World 专用端口，8002 留给 Meme Vault。')
    if args.vault:
        enable_vault()
    print(f'打开浏览器访问 http://127.0.0.1:{port} ，按 Ctrl+C 停止。')
    uvicorn.run(app, host='127.0.0.1', port=port, proxy_headers=False, access_log=False)
