"""Concept pages use explicit public claims, not inferred or transitive labels."""
import sqlite3


def directory(db: sqlite3.Connection, query: str = '') -> list[dict]:
    rows = db.execute('''
        SELECT m.id, m.name, m.description, m.created_at, u.name AS creator,
               COUNT(DISTINCT p.artifact_id) AS work_count
        FROM memes m JOIN users u ON u.id=m.creator_id
        LEFT JOIN public_memberships p ON p.meme_id=m.id
        WHERE instr(lower(m.name), lower(:q)) OR instr(lower(m.description), lower(:q))
        GROUP BY m.id ORDER BY m.id DESC
    ''', {'q': query.strip()})
    return [dict(row) for row in rows]


def detail(db: sqlite3.Connection, meme_id: int) -> dict | None:
    row = db.execute('''SELECT m.id, m.name, m.description, m.created_at, u.name AS creator
                        FROM memes m JOIN users u ON u.id=m.creator_id WHERE m.id=?''', (meme_id,)).fetchone()
    if row is None:
        return None
    works = {}
    for claim in db.execute('''SELECT artifact_id, title, author, reason, created_at FROM public_memberships
                              WHERE meme_id=? ORDER BY artifact_id, created_at, author_id''', (meme_id,)):
        key = claim['artifact_id']
        work = works.setdefault(key, {'id': key, 'title': claim['title'], 'claims': [], 'other_memes': []})
        work['claims'].append({field: claim[field] for field in ('author', 'reason', 'created_at')})
    # A shared work is a path to another concept, not a claim that the two are equivalent.
    crossovers = db.execute('''
        SELECT DISTINCT p.artifact_id, m.id, m.name FROM public_memberships p JOIN memes m ON m.id=p.meme_id
        WHERE p.meme_id != :mid AND p.artifact_id IN (
            SELECT artifact_id FROM public_memberships WHERE meme_id=:mid
        ) ORDER BY p.artifact_id, m.id
    ''', {'mid': meme_id})
    for key, other_id, name in crossovers:
        if key in works:
            works[key]['other_memes'].append({'id': other_id, 'name': name})
    # Follow explicit adaptations within this concept only. No inferred ancestry.
    edges = db.execute('''
        SELECT l.source_id, l.target_id, u.name AS author, l.created_at
        FROM holding_links l JOIN users u ON u.id=l.author_id
        WHERE l.kind='derived_from' AND l.source_id IN (
            SELECT artifact_id FROM public_memberships WHERE meme_id=:mid
        ) AND l.target_id IN (SELECT artifact_id FROM public_memberships WHERE meme_id=:mid)
        ORDER BY l.created_at, l.source_id, l.target_id
    ''', {'mid': meme_id})
    return {**dict(row), 'works': list(works.values()), 'work_count': len(works),
            'adaptations': [{**dict(edge), 'source_title': works[edge['source_id']]['title'],
                             'target_title': works[edge['target_id']]['title']} for edge in edges
                            if edge['source_id'] in works and edge['target_id'] in works]}


def for_artifact(db: sqlite3.Connection, artifact_id: int, viewer: int | None = None) -> list[dict]:
    rows = db.execute('''
        SELECT m.id, m.name, m.description, p.author, p.reason, p.created_at, p.author_id
        FROM public_memberships p JOIN memes m ON m.id=p.meme_id
        WHERE p.artifact_id=? ORDER BY m.id, p.created_at, p.author_id
    ''', (artifact_id,))
    concepts = {}
    for row in rows:
        entry = concepts.setdefault(row['id'], {'id': row['id'], 'name': row['name'],
                                                'description': row['description'], 'claims': []})
        claim = {key: row[key] for key in ('author', 'reason', 'created_at')}
        if viewer is not None:
            claim['mine'] = row['author_id'] == viewer
        entry['claims'].append(claim)
    return list(concepts.values())
