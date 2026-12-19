"""Public-only visual suggestions and attributed, user-declared links."""
import sqlite3
from pathlib import Path

from PIL import Image


KINDS = {
    'version_candidate': '可能是同一作品的不同版本',
    'derived_from': '改编自',
    'same_meme': '属于同一个梗',
    'related_to': '其他关联',
}


def preview(path: Path) -> bytes:
    # Only a coarse colour layout, never an identifier or a reason to merge.
    with Image.open(path) as image:
        small = image.convert('RGBA').resize((16, 16), Image.Resampling.LANCZOS)
    background = Image.new('RGB', small.size, 'white')
    background.paste(small, mask=small.getchannel('A'))
    return background.tobytes()


def similar(db: sqlite3.Connection, artifact_id: int) -> list[dict]:
    source = db.execute('''SELECT f.preview, f.sha256, s.width, s.height
        FROM public_fingerprints f JOIN artifacts a ON f.artifact_id=a.id
        JOIN assets s ON s.id=a.asset_id WHERE a.id=? AND a.is_public''', (artifact_id,)).fetchone()
    if not source:
        return []
    # Prototype filter: within 8% aspect ratio and 22/255 mean channel difference.
    # A GIF contributes its first-frame thumbnail, not its animation.
    aspect = source['width'] / source['height']
    candidates = db.execute('''SELECT a.id, a.title, f.preview FROM public_fingerprints f
        JOIN artifacts a ON f.artifact_id=a.id JOIN assets s ON s.id=a.asset_id
        WHERE a.is_public AND f.sha256 != ? AND 1.0*s.width/s.height BETWEEN ? AND ?''',
        (source['sha256'], aspect / 1.08, aspect * 1.08))
    matches = []
    for row in candidates:
        delta = sum(abs(x-y) for x, y in zip(source['preview'], row['preview'], strict=True))
        if delta <= 22 * len(source['preview']):
            matches.append((delta, row['id'], row['title']))
    return [{'id': key, 'title': title} for _, key, title in sorted(matches)[:5]]


def links(db: sqlite3.Connection, artifact_id: int) -> list[sqlite3.Row]:
    return db.execute('''SELECT l.source_id, l.target_id, l.kind, l.author_id,
               u.name AS author, src.title AS source_title, dst.title AS target_title
        FROM holding_links l JOIN users u ON u.id=l.author_id
        JOIN artifacts src ON src.id=l.source_id AND src.is_public
        JOIN artifacts dst ON dst.id=l.target_id AND dst.is_public
        WHERE l.source_id=? OR l.target_id=? ORDER BY l.created_at DESC''',
        (artifact_id, artifact_id)).fetchall()
