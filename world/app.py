import hashlib
import hmac
import os
import re
import secrets
import sqlite3
import time
from contextlib import asynccontextmanager, closing
from pathlib import Path
from typing import Annotated, Literal

from fastapi import Depends, FastAPI, File, Form, Query, Request, UploadFile
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse, RedirectResponse, Response
from fastapi.staticfiles import StaticFiles
from jinja2 import Environment, FileSystemLoader, select_autoescape
from starlette.middleware.trustedhost import TrustedHostMiddleware

from world import gallery, holdings, memes, related
from world.download_names import safe_download_filename, safe_extension
from world.vault_reader import VaultReadError, VaultThumbnailNotFound, pagination_tokens
from world.db import connect, create_member, initialize, password_hash, session_hash
from world.media import MAX_BYTES, MAX_UPLOADS, MediaError, check_size, paths, remove_image, save_image

ROOT = Path(__file__).resolve().parent.parent
COOKIE = "meme_world_local"
SESSION_SECONDS = 7 * 24 * 60 * 60
FRAMES = {"wood": "胡桃木", "brass": "古铜", "ebony": "乌木"}
TEMPLATES = Environment(
    loader=FileSystemLoader(ROOT / "world/templates"),
    autoescape=select_autoescape(("html",)),
)
TEMPLATES.globals.update(frames=FRAMES)


class GalleryError(Exception):
    def __init__(self, status: int, message: str) -> None:
        self.status = status
        self.message = message


def not_found() -> GalleryError:
    return GalleryError(404, "找不到该内容，或你没有访问权限。")


def page(request: Request, template: str, *, status: int = 200, **context) -> HTMLResponse:
    return HTMLResponse(
        TEMPLATES.get_template(f"{template}.html").render(
            request=request, user=getattr(request.state, "user", None), **context
        ),
        status_code=status,
    )


def go(path: str) -> RedirectResponse:
    return RedirectResponse(path, status_code=303)


def database(request: Request):
    with closing(connect(request.app.state.data / "world.db")) as db, db:
        if request.method == "POST":
            db.execute("BEGIN IMMEDIATE")
        yield db


DB = Annotated[sqlite3.Connection, Depends(database, scope="function")]


def current_user(request: Request, db: DB) -> sqlite3.Row | None:
    token = request.cookies.get(COOKIE)
    user = None
    if token:
        user = db.execute(
            """
            SELECT u.id, u.name, u.username, u.salt, m.id AS museum_id, m.name AS museum
            FROM sessions s JOIN users u ON s.user_id = u.id
            JOIN museums m ON m.owner_id = u.id
            WHERE s.token_hash = ? AND s.expires_at > ?
            """,
            (session_hash(token), int(time.time())),
        ).fetchone()
    # A fresh database can reuse both numeric IDs and usernames at this origin.
    # Scope the browser's store to this installation's account, not its session.
    if user:
        request.state.local_scope = hashlib.sha256(f"world-local:{user['id']}:{user['salt']}".encode()).hexdigest()
    request.state.user = user
    return user


Viewer = Annotated[sqlite3.Row | None, Depends(current_user, scope="function")]


def authenticate(db: sqlite3.Connection, username: str, password: str) -> sqlite3.Row | None:
    member = db.execute('SELECT * FROM users WHERE username = ?', (username.strip().lower(),)).fetchone()
    if member and hmac.compare_digest(password_hash(password, member['salt']), member['password_hash']):
        return member
    return None


def require_user(user: Viewer) -> sqlite3.Row:
    if user is None:
        raise GalleryError(401, "请先登录你的展馆。")
    return user


User = Annotated[sqlite3.Row, Depends(require_user, scope="function")]


def owned_exhibition(exhibition_id: int, db: DB, user: User) -> sqlite3.Row:
    result = gallery.exhibition(db, exhibition_id)
    if result is None or result["owner_id"] != user["id"]:
        raise not_found()
    return result


def own_entry(db: DB, user: User, entry_id: int) -> sqlite3.Row:
    result = db.execute(
        """
        SELECT id, artifact_id, is_uploader, is_holding, is_public, can_read
        FROM collection_access WHERE id = ? AND user_id = ?
        """,
        (entry_id, user["id"]),
    ).fetchone()
    if result is None:
        raise not_found()
    return result


def visible_artifact(artifact_id: int, db: DB, user: Viewer) -> sqlite3.Row:
    result = gallery.artifact(db, artifact_id, user["id"] if user is not None else None)
    if result is None:
        raise not_found()
    return result


def view_exhibition(exhibition_id: int, db: DB, user: Viewer, preview: bool = False):
    result = gallery.exhibition(db, exhibition_id)
    owner = result is not None and user is not None and result["owner_id"] == user["id"]
    if result is None or (not owner and (preview or not result["is_public"])):
        raise not_found()
    private_view = owner and (preview or not result["is_public"])
    return result, gallery.exhibits(db, exhibition_id, public_only=not private_view), private_view


def required_text(value: str, label: str) -> str:
    value = value.strip()
    if not value:
        raise GalleryError(422, f"请填写{label}。")
    return value


def create_app(data_dir: Path | None = None) -> FastAPI:
    data = data_dir or Path(os.getenv("WORLD_DATA_DIR", "data"))
    data = (ROOT / data).resolve()

    @asynccontextmanager
    async def lifespan(application: FastAPI):
        initialize(application.state.data)
        yield

    app = FastAPI(title="Meme World", version="0.0.3", lifespan=lifespan, docs_url=None, redoc_url=None)
    app.state.data = data
    app.state.vault_user_id = None
    app.state.vault = None

    def private_library(user: Viewer):
        if user is None or user['id'] != app.state.vault_user_id:
            raise not_found()
        return app.state.vault

    @app.exception_handler(VaultReadError)
    async def vault_error(request: Request, error: VaultReadError):
        return page(request, 'error', status=503, message=f'{error} 请核对目录，或等 Vault 完成写入后再试。')

    @app.get('/vault')
    def vault_page(request: Request, library=Depends(private_library), page_number: Annotated[int, Query(alias='page', ge=1, le=100000000)] = 1):
        result = library.list_page(page_number)
        size = result['page_size']
        pages = max(1, (result['total'] + size - 1) // size)
        if page_number > pages:
            return go(f'/vault?page={pages}')
        return page(request, 'vault', result=result, pages=pages, tokens=pagination_tokens(page_number, pages))

    @app.get('/vault/thumb/{image_id}')
    def vault_thumb(image_id: int, library=Depends(private_library)):
        try:
            return Response(library.thumbnail(image_id), media_type='image/png')
        except VaultThumbnailNotFound as error:
            raise not_found() from error

    app.add_middleware(TrustedHostMiddleware, allowed_hosts=["127.0.0.1", "localhost"])
    app.mount("/static", StaticFiles(directory=ROOT / "world/static"), name="static")

    @app.middleware("http")
    async def request_policy(request: Request, call_next):
        if request.method == "POST":
            origin = request.headers.get("origin")
            expected = f"{request.url.scheme}://{request.url.netloc}"
            if (origin and origin != expected) or request.headers.get("sec-fetch-site") == "cross-site":
                return JSONResponse({"detail": "此操作需要同源请求。"}, status_code=403)
            length = request.headers.get("content-length", "")
            if not length.isascii() or not length.isdecimal() or len(length) > 10:
                return JSONResponse({"detail": "请求需要有效的长度。"}, status_code=411)
            if int(length) > MAX_BYTES + 64 * 1024:
                return page(request, "error", status=413, message="请求超过上传大小限制。")
        response = await call_next(request)
        if not request.url.path.startswith("/static/"):
            response.headers["Cache-Control"] = "private, no-store"
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers['Referrer-Policy'] = 'same-origin'
        response.headers['Cross-Origin-Resource-Policy'] = 'same-origin'
        response.headers['Content-Security-Policy'] = "frame-ancestors 'none'"
        return response

    @app.exception_handler(GalleryError)
    async def handle_gallery_error(request: Request, error: GalleryError):
        if request.url.path.startswith(("/api/", "/media/")):
            return JSONResponse({"detail": error.message}, status_code=error.status)
        return page(request, "error", status=error.status, message=error.message)

    @app.get("/api/health")
    def health(db: DB):
        db.execute("SELECT 1 FROM users LIMIT 1").fetchone()
        return {"status": "ok", "version": app.version}

    @app.get("/")
    def home(request: Request, db: DB, user: Viewer):
        museums = db.execute('''SELECT m.id, m.name FROM museums m JOIN museum_profiles p
                                ON m.id=p.museum_id WHERE p.is_public=1 ORDER BY m.id DESC''').fetchall()
        return page(request, 'home', shows=gallery.directory(db), museums=museums)

    @app.get('/museums/{museum_id}')
    def museum_page(request: Request, db: DB, user: Viewer, museum_id: int):
        owner = user is not None and user['museum_id'] == museum_id
        museum = db.execute('''SELECT m.id, m.name, u.name AS curator, p.is_public,
                                     COALESCE(p.introduction, '') AS introduction
                              FROM museums m JOIN users u ON u.id=m.owner_id
                              LEFT JOIN museum_profiles p ON p.museum_id=m.id
                              WHERE m.id=? AND (p.is_public=1 OR ?)''', (museum_id, owner)).fetchone()
        if museum is None:
            raise not_found()
        return page(request, 'museum', museum=museum, owner=owner, shows=gallery.directory(db, museum_id))

    @app.post('/museum/profile')
    def save_museum(db: DB, user: User, name: Annotated[str, Form(max_length=60)],
                    introduction: Annotated[str, Form(max_length=600)] = '', public: Annotated[bool, Form()] = False):
        mid = user['museum_id']
        db.execute('UPDATE museums SET name=? WHERE id=?', (required_text(name, '展馆名称'), mid))
        db.execute('''INSERT INTO museum_profiles(museum_id, introduction, is_public) VALUES (?, ?, ?)
                      ON CONFLICT(museum_id) DO UPDATE SET introduction=excluded.introduction,
                      is_public=excluded.is_public''', (mid, introduction.strip(), public))
        return go(f'/museums/{mid}')

    @app.get('/register')
    def register_page(request: Request):
        return page(request, 'register')

    @app.post('/register')
    def register(request: Request, db: DB, username: Annotated[str, Form(max_length=32)],
                 name: Annotated[str, Form(max_length=32)], password: Annotated[str, Form(max_length=200)]):
        username = username.strip().lower()
        name = name.strip()
        if not re.fullmatch('[a-z0-9_]{3,32}', username) or not name or len(password.strip()) < 10:
            return page(request, 'register', status=422, username=username, name=name,
                        error='请输入 3–32 位英文、数字或下划线账号，填写昵称和至少 10 位密码。')
        if db.execute('SELECT 1 FROM users WHERE username=?', (username,)).fetchone():
            return page(request, 'register', status=409, username=username, name=name, error='账号已使用，换一个试试。')
        uid, mid = create_member(db, username, password, name, name + '的展馆')
        return sign_in(request, db, uid, f'/museums/{mid}')

    @app.get("/login")
    def login_page(request: Request, user: Viewer, artifact: int | None = None):
        return page(request, "login", return_artifact=artifact)

    @app.post("/login")
    def login(
        request: Request, db: DB,
        username: Annotated[str, Form(max_length=80)],
        password: Annotated[str, Form(max_length=200)],
        return_artifact: Annotated[int | None, Form(gt=0)] = None,
    ):
        member = authenticate(db, username, password)
        if member is None:
            return page(request, "login", status=401, error="账号或密码不正确。", return_artifact=return_artifact)
        return sign_in(request, db, member['id'], f'/artifacts/{return_artifact}' if return_artifact else '/collection')

    def sign_in(request: Request, db: sqlite3.Connection, user_id: int, destination: str):
        now = int(time.time())
        db.execute("DELETE FROM sessions WHERE expires_at <= ?", (now,))
        previous = request.cookies.get(COOKIE)
        if previous:
            db.execute("DELETE FROM sessions WHERE token_hash = ?", (session_hash(previous),))
        token = secrets.token_urlsafe(32)
        db.execute(
            "INSERT INTO sessions VALUES (?, ?, ?)",
            (session_hash(token), user_id, now + SESSION_SECONDS),
        )
        response = go(destination)
        response.set_cookie(COOKIE, token, max_age=SESSION_SECONDS, httponly=True, samesite="strict")
        return response

    @app.post("/logout")
    def logout(request: Request, db: DB, user: User):
        db.execute("DELETE FROM sessions WHERE token_hash = ?", (session_hash(request.cookies[COOKIE]),))
        response = go("/")
        response.delete_cookie(COOKIE)
        return response

    @app.get("/collection")
    def collection(request: Request, db: DB, user: Viewer, q: Annotated[str, Query(max_length=120)] = ''):
        if user is None:
            return go('/login')
        return page(request, 'collection', entries=gallery.entries(db, user['id'], q), quota=MAX_UPLOADS, q=q.strip())

    @app.get('/api/collection/account')
    def collection_account(request: Request, user: User):
        return {'scope': request.state.local_scope}

    @app.get('/api/collection')
    def collection_api(db: DB, user: User, q: Annotated[str, Query(max_length=120)] = ''):
        return [dict(entry) for entry in gallery.entries(db, user['id'], q)]

    def collect_match(db, user_id: int, digest: str) -> RedirectResponse | None:
        # POST already holds the SQLite writer lock. Check before quota and file writes.
        match = db.execute('''SELECT a.id, a.is_public FROM public_fingerprints f
            JOIN artifacts a ON a.id=f.artifact_id WHERE f.sha256=?
            ORDER BY a.is_public, a.id LIMIT 1''', (digest,)).fetchone()
        if not match:
            return None
        if not match['is_public']:
            raise GalleryError(409, '该文件暂不能入藏。')
        entry_id = holdings.collect(db, user_id, match['id'])
        return go(f'/collection?matched=1#entry-{entry_id}')

    @app.post("/collection/upload")
    def upload(
        db: DB, user: User,
        title: Annotated[str, Form(max_length=120)],
        image: Annotated[UploadFile, File()],
        request: Request,
        destination: Annotated[Literal['public'], Form()],
    ):
        scope = request.headers.get('X-World-Account')
        if scope is not None and scope != request.state.local_scope:
            raise GalleryError(409, '登录账号已切换，请刷新页面后再贡献。')
        title = required_text(title, "藏品名称")
        root = request.app.state.data / 'media'
        content = image.file.read(MAX_BYTES + 1)
        try:
            check_size(content)
            digest = hashlib.sha256(content).hexdigest()
            match = collect_match(db, user['id'], digest)
            if match:
                return match
            total = db.execute('SELECT COUNT(*) FROM artifacts WHERE owner_id = ?', (user['id'],)).fetchone()[0]
            if total >= MAX_UPLOADS:
                raise GalleryError(409, f'此账号已达到 {MAX_UPLOADS} 件上传限额。')
            stored = save_image(root, content)
        except MediaError as error:
            raise GalleryError(422, str(error)) from error
        try:
            asset_id = db.execute(
                "INSERT INTO assets(storage_key, media_type, width, height, byte_size) VALUES (?, ?, ?, ?, ?)",
                (stored.key, stored.media_type, stored.width, stored.height, stored.byte_size),
            ).lastrowid
            artifact_id = db.execute(
                "INSERT INTO artifacts(owner_id, asset_id, title) VALUES (?, ?, ?)",
                (user["id"], asset_id, title),
            ).lastrowid
            entry_id = holdings.collect(db, user['id'], artifact_id)
            holdings.contribute(db, artifact_id, digest, paths(root, stored.key)[1])
            db.commit()
        except (sqlite3.Error, OSError):
            remove_image(root, stored.key)
            raise
        return go(f'/collection#entry-{entry_id}')

    @app.post("/collection/{entry_id}/details")
    def edit_entry(
        entry_id: int, db: DB, user: User,
        note: Annotated[str, Form(max_length=500)] = "",
        tags: Annotated[str, Form(max_length=120)] = "",
    ):
        own_entry(db, user, entry_id)
        db.execute("UPDATE collection_entries SET note = ?, tags = ? WHERE id = ?", (note.strip(), tags.strip(), entry_id))
        return go(f"/collection#entry-{entry_id}")

    @app.post('/collection/{entry_id}/contribute')
    def contribute(entry_id: int, request: Request, db: DB, user: User, artifact_id: Annotated[int, Form()],
                   confirm: Annotated[Literal['contribute'], Form()]):
        entry = own_entry(db, user, entry_id)
        # Entry IDs can be reused after removal; consent is for this exact work.
        if entry['artifact_id'] != artifact_id:
            raise GalleryError(409, '收藏已变化，请刷新后重新确认藏品。')
        if not entry['is_uploader'] or entry['is_holding']:
            raise GalleryError(403, '只能贡献自己上传、尚未入藏的作品。')
        key = db.execute('''SELECT s.storage_key FROM assets s JOIN artifacts a ON a.asset_id=s.id
                            WHERE a.id=?''', (artifact_id,)).fetchone()[0]
        original, thumbnail = paths(request.app.state.data / 'media', key)
        digest = holdings.original_digest(original)
        match = collect_match(db, user['id'], digest)
        if match:
            return match  # Do not rewrite existing notes or exhibition references.
        holdings.contribute(db, artifact_id, digest, thumbnail)
        return go(f'/collection#entry-{entry_id}')

    @app.post('/collection/{entry_id}/visibility')
    def withdraw_legacy(entry_id: int, db: DB, user: User, public: Annotated[bool, Form()]):
        entry = own_entry(db, user, entry_id)
        if not entry['is_uploader'] or entry['is_holding']:
            raise GalleryError(403, '个人不能更改公共馆藏或他人作品的公开状态。')
        if public:
            raise GalleryError(409, '旧版公开操作已停用，请回到我的收藏确认是否贡献给公共馆藏。')
        db.execute('UPDATE artifacts SET is_public = 0 WHERE id = ?', (entry['artifact_id'],))
        return go(f'/collection#entry-{entry_id}')

    @app.post('/collection/{entry_id}/remove')
    def remove_entry(entry_id: int, db: DB, user: User):
        entry = own_entry(db, user, entry_id)
        if entry['is_uploader'] and entry['is_public'] and not entry['is_holding']:
            # Only a revocable, pre-holdings publication follows the uploader's entry.
            db.execute('UPDATE artifacts SET is_public = 0 WHERE id = ?', (entry['artifact_id'],))
        db.execute('DELETE FROM collection_entries WHERE id = ?', (entry_id,))
        return go('/collection')

    @app.get("/studio")
    def studio(request: Request, db: DB, user: Viewer):
        if user is None:
            return go("/login")
        shows = db.execute("SELECT * FROM exhibitions WHERE museum_id = ? ORDER BY id DESC", (user["museum_id"],))
        return page(request, "studio", shows=shows.fetchall())

    @app.post("/studio/exhibitions")
    def create_exhibition(
        db: DB, user: User,
        title: Annotated[str, Form(max_length=120)],
        introduction: Annotated[str, Form(max_length=1500)],
    ):
        result = db.execute(
            "INSERT INTO exhibitions(museum_id, title, introduction) VALUES (?, ?, ?)",
            (user["museum_id"], required_text(title, "展览名称"), required_text(introduction, "策展序言")),
        )
        return go(f"/studio/exhibitions/{result.lastrowid}")

    @app.get("/studio/exhibitions/{exhibition_id}")
    def edit_exhibition(
        request: Request, db: DB, user: User,
        show: Annotated[sqlite3.Row, Depends(owned_exhibition, scope="function")],
    ):
        wall = gallery.exhibits(db, show["id"])
        used = {item["entry_id"] for item in wall}
        available = [entry for entry in gallery.entries(db, user["id"]) if entry["id"] not in used and entry["can_read"]]
        return page(request, "edit", show=show, wall=wall, available=available)

    @app.post("/studio/exhibitions/{exhibition_id}/details")
    def exhibition_details(
        db: DB, show: Annotated[sqlite3.Row, Depends(owned_exhibition, scope="function")],
        title: Annotated[str, Form(max_length=120)],
        introduction: Annotated[str, Form(max_length=1500)],
    ):
        db.execute(
            "UPDATE exhibitions SET title = ?, introduction = ? WHERE id = ?",
            (required_text(title, "展览名称"), required_text(introduction, "策展序言"), show["id"]),
        )
        return go(f"/studio/exhibitions/{show['id']}")

    @app.post("/studio/exhibitions/{exhibition_id}/exhibits")
    def add_exhibit(
        db: DB, user: User,
        show: Annotated[sqlite3.Row, Depends(owned_exhibition, scope="function")],
        entry_id: Annotated[list[int] | None, Form()] = None,
    ):
        if not entry_id:
            raise GalleryError(422, '请先勾选至少一件藏品。')
        for selected in dict.fromkeys(entry_id):
            entry = own_entry(db, user, selected)
            if not entry['can_read']:
                raise not_found()
            if show['is_public'] and not entry['is_public']:
                raise GalleryError(409, '私人藏品只能用于私密展览。若要公开展出，请先明确贡献给公共馆藏。')
            db.execute(
                '''INSERT INTO exhibits(exhibition_id, entry_id, position)
                   VALUES (?, ?, (SELECT COALESCE(MAX(position), -1) + 1 FROM exhibits WHERE exhibition_id = ?))
                   ON CONFLICT(exhibition_id, entry_id) DO NOTHING''',
                (show['id'], selected, show['id']),
            )
        return go(f"/studio/exhibitions/{show['id']}#wall")

    @app.post("/studio/exhibitions/{exhibition_id}/exhibits/{exhibit_id}/{action}")
    def update_exhibit(
        db: DB, show: Annotated[sqlite3.Row, Depends(owned_exhibition, scope="function")],
        exhibit_id: int, action: Literal["details", "earlier", "later", "remove"],
        title: Annotated[str, Form(max_length=120)] = "",
        plaque: Annotated[str, Form(max_length=600)] = "",
        frame: Annotated[Literal["wood", "brass", "ebony"], Form()] = "wood",
    ):
        wall = gallery.exhibits(db, show["id"])
        index = next((i for i, item in enumerate(wall) if item["id"] == exhibit_id), None)
        if index is None:
            raise not_found()
        item = wall[index]
        if action == "details":
            db.execute(
                "UPDATE exhibits SET title = ?, plaque = ?, frame = ? WHERE id = ?",
                (title.strip(), plaque.strip(), frame, exhibit_id),
            )
        elif action == "remove":
            db.execute("DELETE FROM exhibits WHERE id = ?", (exhibit_id,))
        else:
            other = index + (-1 if action == "earlier" else 1)
            if 0 <= other < len(wall):
                adjacent = wall[other]
                db.executemany(
                    "UPDATE exhibits SET position = ? WHERE id = ?",
                    [(adjacent["position"], exhibit_id), (item["position"], adjacent["id"])],
                )
        return go(f"/studio/exhibitions/{show['id']}#wall")

    @app.post("/studio/exhibitions/{exhibition_id}/visibility")
    def show_visibility(
        db: DB, show: Annotated[sqlite3.Row, Depends(owned_exhibition, scope="function")],
        public: Annotated[bool, Form()],
    ):
        if public:
            wall = gallery.exhibits(db, show["id"])
            if not wall:
                raise GalleryError(409, "请先挂上至少一件展品。")
            blocked = [item['title'] or item['artifact_title'] or '已停用藏品' for item in wall if not item['is_public']]
            if blocked:
                raise GalleryError(409, '不能公开以下展项，请先移除，或由上传者明确贡献私人藏品：' + '、'.join(blocked))
        db.execute("UPDATE exhibitions SET is_public = ? WHERE id = ?", (public, show["id"]))
        return go(f"/studio/exhibitions/{show['id']}")

    @app.get("/exhibitions/{exhibition_id}")
    def exhibition_page(request: Request, db: DB, user: Viewer, exhibition_id: int, preview: bool = False):
        show, wall, private = view_exhibition(exhibition_id, db, user, preview)
        return page(request, "gallery", show=show, wall=wall, preview=private)

    @app.get('/exhibitions/{exhibition_id}/walk')
    def walk(request: Request, db: DB, user: Viewer, exhibition_id: int, preview: bool = False):
        show, wall, private = view_exhibition(exhibition_id, db, user, preview)
        items = []
        for exhibit in wall:
            if not exhibit['can_read']:
                continue
            artifact = exhibit['artifact_id']
            items.append(dict(title=exhibit['title'] or exhibit['artifact_title'], plaque=exhibit['plaque'],
                              frame=exhibit['frame'], width=exhibit['width'], height=exhibit['height'],
                              thumb=f'/media/{artifact}/thumbnail', original=f'/media/{artifact}/original',
                              detail=f'/artifacts/{artifact}'))
        back = f'/exhibitions/{exhibition_id}' + ('?preview=true' if private else '')
        return page(request, 'walk', title=show['title'], subtitle='私人预览' if private else show['museum'],
                    items=items, back=back)

    @app.get("/api/exhibitions/{exhibition_id}")
    def exhibition_api(exhibition_id: int, db: DB, user: Viewer):
        show, wall, preview = view_exhibition(exhibition_id, db, user)
        return {
            "id": show["id"], "title": show["title"], "introduction": show["introduction"],
            "is_public": bool(show["is_public"]),
            "exhibits": [
                {"id": item["id"], "title": item["title"] or item["artifact_title"], "plaque": item["plaque"],
                 "frame": item["frame"], "artifact_id": item["artifact_id"]}
                for item in wall if item["can_read"]
            ],
        }

    Before = Annotated[int | None, Query(gt=0, le=2**63-1)]

    @app.get('/api/holdings')
    def holdings_api(db: DB, before: Before = None):
        return gallery.public_holdings(db, before)

    @app.get('/holdings')
    def public_holdings(request: Request, db: DB, user: Viewer, before: Before = None):
        return page(request, 'holdings', before=before, **gallery.public_holdings(db, before))

    @app.get('/memes')
    def meme_directory(request: Request, db: DB, user: Viewer, q: Annotated[str, Query(max_length=120)] = ''):
        return page(request, 'memes', concepts=memes.directory(db, q), q=q.strip())

    @app.get('/api/memes')
    def meme_index(db: DB, q: Annotated[str, Query(max_length=120)] = ''):
        return {'items': memes.directory(db, q)}

    @app.post('/memes')
    def new_meme(db: DB, user: User, name: Annotated[str, Form(max_length=80)],
                 description: Annotated[str, Form(max_length=1000)]):
        name = required_text(name, '迷因名称')
        description = required_text(description, '迷因释义')
        # A name can have different meanings; only reuse the exact same definition.
        db.execute('''INSERT INTO memes(name,description,creator_id) VALUES (?,?,?)
                      ON CONFLICT(name,description) DO NOTHING''', (name, description, user['id']))
        mid = db.execute('SELECT id FROM memes WHERE name=? AND description=?', (name, description)).fetchone()[0]
        return go(f'/memes/{mid}')

    def read_meme(meme_id: int, db: DB):
        concept = memes.detail(db, meme_id)
        if concept is None:
            raise not_found()
        return concept

    @app.get('/api/memes/{meme_id}')
    def meme_api(concept: Annotated[dict, Depends(read_meme, scope='function')]):
        return concept

    @app.get('/memes/{meme_id}')
    def meme_page(request: Request, db: DB, user: Viewer, concept: Annotated[dict, Depends(read_meme, scope='function')]):
        choices = []
        if user:
            choices = db.execute('''SELECT a.id, a.title FROM collection_access c JOIN artifacts a ON a.id=c.artifact_id
                                    WHERE c.user_id=? AND c.is_holding AND c.is_public ORDER BY c.id DESC''',
                                 (user['id'],)).fetchall()
        return page(request, 'meme', concept=concept, choices=choices)

    @app.post('/memberships')
    def add_membership(db: DB, user: User, meme_id: Annotated[int, Form(gt=0, le=2**63-1)],
                       artifact_id: Annotated[int, Form(gt=0, le=2**63-1)],
                       reason: Annotated[str, Form(max_length=300)] = '',
                       origin: Annotated[Literal['artifact', 'meme'], Form()] = 'artifact'):
        if not db.execute('''SELECT 1 FROM memes m, public_holdings h JOIN artifacts a ON a.id=h.artifact_id
                             WHERE m.id=? AND h.artifact_id=? AND a.is_public''', (meme_id, artifact_id)).fetchone():
            raise not_found()
        db.execute('''INSERT INTO meme_memberships(meme_id,artifact_id,author_id,reason) VALUES (?,?,?,?)
                      ON CONFLICT(meme_id,artifact_id,author_id) DO UPDATE SET reason=excluded.reason,
                      created_at=CURRENT_TIMESTAMP WHERE reason != excluded.reason''',
                   (meme_id, artifact_id, user['id'], reason.strip()))
        return go(f'/memes/{meme_id}#works' if origin == 'meme' else f'/artifacts/{artifact_id}#memes')

    @app.post('/memes/{meme_id}/works/{artifact_id}/remove')
    def remove_membership(meme_id: int, artifact_id: int, db: DB, user: User):
        deleted = db.execute('DELETE FROM meme_memberships WHERE meme_id=? AND artifact_id=? AND author_id=?',
                             (meme_id, artifact_id, user['id']))
        if not deleted.rowcount:
            raise not_found()
        return go(f'/artifacts/{artifact_id}#memes')

    @app.get("/artifacts/{artifact_id}")
    def artifact_page(
        request: Request, db: DB, user: Viewer,
        item: Annotated[sqlite3.Row, Depends(visible_artifact, scope="function")],
    ):
        saved = user is not None and db.execute(
            "SELECT 1 FROM collection_entries WHERE user_id = ? AND artifact_id = ?", (user["id"], item["id"])
        ).fetchone() is not None
        return page(request, 'artifact', item=item, saved=saved, kinds=related.KINDS,
                    concepts=memes.for_artifact(db, item['id'], user['id'] if user else None) if item['is_holding'] else [],
                    vocabulary=db.execute('SELECT id, name, description FROM memes ORDER BY id DESC').fetchall()
                    if user and item['is_holding'] else [],
                    versions=holdings.versions(db, item['id']) if item['is_holding'] else [],
                    candidates=related.similar(db, item['id']) if item['is_holding'] else [],
                    links=related.links(db, item['id']) if item['is_holding'] else [])

    @app.post('/artifacts/{artifact_id}/links')
    def link_holdings(artifact_id: int, db: DB, user: User, target_id: Annotated[int, Form(gt=0, le=2**63-1)],
                      kind: Annotated[str, Form()]):
        if artifact_id == target_id or kind not in related.KINDS:
            raise GalleryError(422, '请选择两件不同的公共馆藏和有效的关联类型。')
        count = db.execute('''SELECT COUNT(*) FROM public_holdings h JOIN artifacts a ON a.id=h.artifact_id
                              WHERE a.id IN (?, ?) AND a.is_public''', (artifact_id, target_id)).fetchone()[0]
        if count != 2:
            raise not_found()
        db.execute('''INSERT INTO holding_links(source_id, target_id, kind, author_id) VALUES (?, ?, ?, ?)
                      ON CONFLICT(source_id, target_id, author_id) DO UPDATE SET kind=excluded.kind,
                      created_at=CURRENT_TIMESTAMP''', (artifact_id, target_id, kind, user['id']))
        return go(f'/artifacts/{artifact_id}#links')

    @app.post('/artifacts/{artifact_id}/links/{target_id}/remove')
    def unlink_holdings(artifact_id: int, target_id: int, db: DB, user: User):
        deleted = db.execute('DELETE FROM holding_links WHERE source_id=? AND target_id=? AND author_id=?',
                             (artifact_id, target_id, user['id']))
        if not deleted.rowcount:
            raise not_found()
        return go(f'/artifacts/{artifact_id}#links')

    @app.get("/api/artifacts/{artifact_id}")
    def artifact_api(db: DB, item: Annotated[sqlite3.Row, Depends(visible_artifact, scope="function")]):
        result = {key: item[key] for key in ('id', 'title', 'width', 'height', 'media_type', 'is_public',
                                              'is_holding', 'contributor', 'contributed_at')}
        if item['is_holding']:
            result['memes'] = memes.for_artifact(db, item['id'])
            result['versions'] = holdings.versions(db, item['id'])
        return result

    @app.post("/artifacts/{artifact_id}/collect")
    def collect(
        db: DB, user: User,
        item: Annotated[sqlite3.Row, Depends(visible_artifact, scope="function")],
    ):
        if not item["is_public"]:
            raise not_found()
        holdings.collect(db, user['id'], item['id'])
        return go(f"/artifacts/{item['id']}")

    @app.get('/media/{artifact_id}/versions/{source_id}/{variant}')
    def version_media(request: Request, db: DB, artifact_id: int, source_id: int,
                      variant: Literal['original', 'thumbnail', 'download']):
        item = db.execute('''SELECT storage_key, media_type, source_title AS title FROM available_versions
                             WHERE primary_id=? AND source_id=?''', (artifact_id, source_id)).fetchone()
        if item is None:
            raise not_found()
        return serve_media(request, variant, item)

    @app.get("/media/{artifact_id}/{variant}")
    def media(
        request: Request, variant: Literal["original", "thumbnail", "download"],
        item: Annotated[sqlite3.Row, Depends(visible_artifact, scope="function")],
    ):
        return serve_media(request, variant, item)

    def serve_media(request, variant, item):
        original, thumbnail = paths(request.app.state.data / "media", item["storage_key"])
        file = thumbnail if variant == 'thumbnail' else original
        if not file.is_file():
            raise not_found()
        filename = None
        if variant == 'download':
            filename = safe_download_filename(item['title'], 'artwork', safe_extension('', item['media_type']))
        return FileResponse(file, media_type='image/png' if variant == 'thumbnail' else item['media_type'], filename=filename)

    return app


app = create_app()
