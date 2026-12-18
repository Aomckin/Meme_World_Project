import os

import uvicorn


if __name__ == "__main__":
    port = int(os.getenv("WORLD_PORT", "8011"))
    if not 1024 <= port <= 65535 or port == 8002:
        raise SystemExit("请选择 1024–65535 内的 World 专用端口，8002 留给 Meme Vault。")
    uvicorn.run("world.app:app", host="127.0.0.1", port=port, proxy_headers=False)
