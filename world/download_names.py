# Meme Vault app/utils/download_names.py @ 1b33a1d11d5b (MIT, docs/VAULT-LICENSE.txt).
import re
import unicodedata
from pathlib import PurePosixPath

WINDOWS_RESERVED = {
    "CON", "PRN", "AUX", "NUL",
    *(f"COM{i}" for i in range(1, 10)),
    *(f"LPT{i}" for i in range(1, 10)),
}
CONTROL_RE = re.compile(r"[\x00-\x1f\x7f]")
DANGEROUS_RE = re.compile(r'[<>:"/\\|?*]')


def sanitize_stem(value: str | None, fallback: str, *, max_length: int = 120) -> str:
    text = unicodedata.normalize("NFKC", value or "")
    text = CONTROL_RE.sub("", text)
    text = DANGEROUS_RE.sub("_", text).replace("..", "_")
    text = re.sub(r"\s+", " ", text).strip(" ._")
    if not text:
        text = fallback
    if text.upper() in WINDOWS_RESERVED:
        text = f"_{text}"
    return text[:max_length].rstrip(" .") or fallback


def safe_extension(filename: str, mime_type: str | None = None) -> str:
    by_mime = {
        "image/jpeg": ".jpg",
        "image/png": ".png",
        "image/webp": ".webp",
        "image/gif": ".gif",
    }
    if mime_type in by_mime:
        return by_mime[mime_type]
    suffix = PurePosixPath(filename.replace("\\", "/")).suffix.lower()
    return suffix if suffix in {".jpg", ".jpeg", ".png", ".webp", ".gif", ".zip"} else ""


def safe_download_filename(
    title: str | None,
    fallback: str,
    extension: str,
    *,
    max_stem_length: int = 120,
) -> str:
    suffix = extension if extension.startswith(".") else f".{extension}"
    return f"{sanitize_stem(title, fallback, max_length=max_stem_length)}{suffix.lower()}"
