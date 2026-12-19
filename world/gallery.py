import sqlite3


def entries(db: sqlite3.Connection, user_id: int, query: str = '') -> list[sqlite3.Row]:
    return db.execute(
        """
        SELECT c.*, a.title, a.owner_id, s.width, s.height
        FROM collection_access c
        LEFT JOIN artifacts a ON a.id = c.artifact_id AND c.can_read
        LEFT JOIN assets s ON s.id = a.asset_id
        WHERE c.user_id = :uid AND (:q = '' OR instr(lower(c.tags), lower(:q))
              OR instr(lower(c.note), lower(:q)) OR instr(lower(a.title), lower(:q)))
        ORDER BY c.id DESC
        """,
        {'uid': user_id, 'q': query.strip()},
    ).fetchall()


def exhibition(db: sqlite3.Connection, exhibition_id: int) -> sqlite3.Row | None:
    return db.execute(
        """
        SELECT x.*, m.name AS museum, m.owner_id, u.name AS curator, p.is_public AS museum_public
        FROM exhibitions x JOIN museums m ON m.id = x.museum_id
        LEFT JOIN museum_profiles p ON p.museum_id = m.id
        JOIN users u ON u.id = m.owner_id
        WHERE x.id = ?
        """,
        (exhibition_id,),
    ).fetchone()


def exhibits(
    db: sqlite3.Connection, exhibition_id: int, *, public_only: bool = False
) -> list[sqlite3.Row]:
    return db.execute(
        """
        SELECT e.*, c.artifact_id, a.title AS artifact_title, c.is_public, c.can_read,
               s.width, s.height
        FROM exhibits e JOIN exhibitions x ON x.id = e.exhibition_id
        JOIN museums m ON m.id = x.museum_id
        JOIN collection_access c ON c.id = e.entry_id AND c.user_id = m.owner_id
        LEFT JOIN artifacts a ON a.id = c.artifact_id AND c.can_read
        LEFT JOIN assets s ON s.id = a.asset_id
        WHERE e.exhibition_id = ? AND (? = 0 OR c.is_public = 1)
        ORDER BY e.position, e.id
        """,
        (exhibition_id, public_only),
    ).fetchall()


def artifact(db: sqlite3.Connection, artifact_id: int, viewer: int | None) -> sqlite3.Row | None:
    return db.execute(
        """
        SELECT a.*, s.storage_key, s.media_type, s.width, s.height, u.name AS contributor,
               h.artifact_id IS NOT NULL AS is_holding, h.contributed_at
        FROM artifacts a JOIN assets s ON s.id = a.asset_id
        JOIN users u ON u.id = a.owner_id
        LEFT JOIN public_holdings h ON h.artifact_id = a.id
        WHERE a.id = ? AND (a.is_public = 1 OR EXISTS (
            SELECT 1 FROM collection_access c
            WHERE c.artifact_id = a.id AND c.user_id = ? AND c.can_read
        ))
        """,
        (artifact_id, viewer),
    ).fetchone()


def public_holdings(db: sqlite3.Connection, before: int | None):
    limit = 30
    rows = db.execute(
        '''SELECT a.id, a.title, u.name AS contributor, h.contributed_at
           FROM public_holdings h JOIN artifacts a ON a.id = h.artifact_id
           JOIN users u ON u.id = a.owner_id
           WHERE a.is_public AND (:before IS NULL OR a.id < :before)
           ORDER BY a.id DESC LIMIT :size''', {'before': before, 'size': limit + 1}
    ).fetchall()
    return {'items': [dict(row) for row in rows[:limit]],
            'next_before': rows[limit - 1]['id'] if len(rows) > limit else None}


def directory(db: sqlite3.Connection, museum_id: int | None = None) -> list[sqlite3.Row]:
    return db.execute(
        """
        SELECT x.id, x.title, x.introduction, m.name AS museum, u.name AS curator,
            m.id AS museum_id, p.is_public AS museum_public,
            (SELECT a.id FROM exhibits e
             JOIN collection_entries c ON c.id = e.entry_id AND c.user_id = m.owner_id
             JOIN artifacts a ON a.id = c.artifact_id AND a.is_public = 1
             WHERE e.exhibition_id = x.id ORDER BY e.position, e.id LIMIT 1) AS cover
        FROM exhibitions x JOIN museums m ON m.id = x.museum_id
        JOIN users u ON u.id = m.owner_id
        LEFT JOIN museum_profiles p ON p.museum_id = m.id
        WHERE x.is_public = 1 AND (? IS NULL OR m.id = ?) ORDER BY x.id DESC
        """,
        (museum_id, museum_id),
    ).fetchall()
