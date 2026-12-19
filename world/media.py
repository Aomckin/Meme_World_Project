import io
from dataclasses import dataclass
from pathlib import Path
from uuid import uuid4

from PIL import Image, ImageOps, UnidentifiedImageError

MAX_BYTES = 8 * 1024 * 1024
MAX_UPLOADS = 30
MAX_PIXELS = 12_000_000
MAX_GIF_FRAMES = 80
MAX_GIF_PIXELS = 24_000_000
MEDIA_TYPES = {"PNG": "image/png", "JPEG": "image/jpeg", "GIF": "image/gif"}


class MediaError(ValueError):
    pass


@dataclass(frozen=True)
class StoredMedia:
    key: str
    media_type: str
    width: int
    height: int
    byte_size: int


def check_size(content: bytes) -> None:
    if not content or len(content) > MAX_BYTES:
        raise MediaError("请选择不超过 8 MiB 的图片。")


def save_image(root: Path, content: bytes) -> StoredMedia:
    check_size(content)
    try:
        with Image.open(io.BytesIO(content)) as source:
            kind = source.format
            if kind not in MEDIA_TYPES:
                raise MediaError("请选择实际格式为 PNG、JPEG 或 GIF 的图片。")
            if source.width * source.height > MAX_PIXELS:
                raise MediaError("图片像素超过 1,200 万。")
            source.verify()
        with Image.open(io.BytesIO(content)) as source:
            if kind == "GIF":
                pixels = source.width * source.height
                for frame in range(MAX_GIF_FRAMES + 1):
                    try:
                        source.seek(frame)
                    except EOFError:
                        break
                    if frame >= MAX_GIF_FRAMES or (frame + 1) * pixels > MAX_GIF_PIXELS:
                        raise MediaError("GIF 帧数或累计像素超过上限。")
                    source.load()
                source.seek(0)
            elif kind == "PNG" and getattr(source, "is_animated", False):
                raise MediaError("请选择静态 PNG，动图请使用 GIF。")
            image = ImageOps.exif_transpose(source).convert("RGBA")
            width, height = image.size
            image.thumbnail((960, 960), Image.Resampling.LANCZOS)
    except (UnidentifiedImageError, OSError, SyntaxError, Image.DecompressionBombError) as error:
        raise MediaError("无法读取图片，文件可能损坏或超过解码限制。") from error

    key = uuid4().hex
    original, thumbnail = paths(root, key)
    try:
        original.write_bytes(content)
        image.save(thumbnail, format="PNG")
    except OSError:
        remove_image(root, key)
        raise
    return StoredMedia(key, MEDIA_TYPES[kind], width, height, len(content))


def paths(root: Path, key: str) -> tuple[Path, Path]:
    return root / f"{key}.media", root / f"{key}.png"


def remove_image(root: Path, key: str) -> None:
    for file in paths(root, key):
        file.unlink(missing_ok=True)
