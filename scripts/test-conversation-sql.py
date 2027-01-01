"""Run production SQL against an isolated host SQLite database, without an Android account."""
from pathlib import Path
import re
import sqlite3
import tempfile

source = (Path(__file__).resolve().parents[1] /
          "android/app/src/main/java/com/modelstudio/mobile/runtime/ConversationDatabase.kt").read_text()
statements = re.findall(r'(?:execSQL|rawQuery)\(\s*"([^"]+)"', source)
where = re.search(r'val where = "([^"]+)"', source)[1]


def execute(prefix, *params):
    query, = [s for s in statements if s.startswith(prefix)]
    return db.execute(query.replace("$where", where), params)


def connect(path):
    connection = sqlite3.connect(path)
    connection.execute("PRAGMA foreign_keys=ON")
    return connection


with tempfile.TemporaryDirectory() as folder:
    path = Path(folder) / "test.db"
    db = connect(path)
    with db:
        for sql in statements:
            if sql.startswith("CREATE "):
                db.execute(sql)
        execute("INSERT INTO pending", "q", "/project", 0, 0, b"review", "q")
        execute("INSERT OR IGNORE INTO chats", "draft", "/project", "codex")
        execute("UPDATE chats SET provider", "codex", "test", 123, 11, 100, 21, "thread", None, "RUNNING", "draft")
        execute("INSERT OR REPLACE INTO attempts", "a", "draft", "RUNNING", "q", 21)
        for part in range(32):
            execute("INSERT INTO parts", "draft", 0, part, bytes([part]) * 131072)
        execute("UPDATE chats SET id", "session", "draft", "/project")
    db.close()
    db = connect(path)
    with db:
        execute("UPDATE chats SET phase")
        execute("UPDATE attempts SET phase")
        assert execute("SELECT chat,phase", "a").fetchone() == ("session", "INTERRUPTED")
        assert execute("SELECT id FROM chats", "/another", "codex").fetchone() is None
        assert execute("SELECT id FROM chats", "/project", "claude").fetchone() is None
        assert len(execute("SELECT position", "session").fetchall()) == 32
        assert len(execute("SELECT id,workspace,part").fetchall()) == 1
    try:
        with db:
            execute("DELETE FROM parts", "session", 0)
            execute("INSERT INTO parts", "session", 0, 0, None)
    except sqlite3.IntegrityError:
        pass
    assert len(execute("SELECT position", "session").fetchall()) == 32
    with db:
        execute("INSERT OR REPLACE INTO attempts", "a", "session", "COMPLETED", "q", 33)
        execute("DELETE FROM pending WHERE", "q")
        execute("INSERT INTO pending", "q", "/project", 0, 0, b"stale", "q")
        assert not execute("SELECT id,workspace,part").fetchall()
        execute("UPDATE chats SET workspace", "/new", "/project", "/project", "/project", "/project")
        assert execute("SELECT id FROM chats", "/new", "codex").fetchone() == ("session",)
        execute("DELETE FROM chats WHERE", "/new", "/new", "/new")
        assert not execute("SELECT position", "session").fetchall()
        assert not db.execute("PRAGMA foreign_key_check").fetchall()
    # SQL positions count messages. Paging must not split records even when
    # attachments span many rows. Bind text bounds as Android rawQuery does.
    with db:
        execute("INSERT OR IGNORE INTO chats", "history", "/p", "claude")
        for pos in range(173):
            for part in range(1 + pos % 3):
                execute("INSERT INTO parts", "history", pos, part, f"{pos}:{part}".encode())
    db.close()
    db = connect(path)
    original = execute("SELECT position", "history").fetchall()
    end, = execute("SELECT COALESCE(MAX(position)", "history").fetchone()
    assert end == 173
    collected = []
    while end:
        sizes = execute("SELECT p.position,SUM", "history", str(end), "48").fetchall()
        assert [i for i, _ in sizes] == list(range(end - 1, max(-1, end - 49), -1))
        start = sizes[-1][0]
        page = execute("SELECT p.position,p.part", "history", str(start), str(end)).fetchall()
        assert sum(size for _, size in sizes) == sum(len(body) for _, _, body in page)
        collected[:0] = page
        end = start
    assert collected == original

    # A new turn and a retry only replace the mutable suffix.
    with db:
        for key in ("old", "retry"):
            execute("INSERT OR REPLACE INTO attempts", key, "history", "RUNNING", None, 0)
        assert execute("SELECT id FROM attempts", "history").fetchone() == ("retry",)
        execute("INSERT INTO parts", "history", 173, 0, b"user")
        execute("INSERT INTO parts", "history", 174, 0, b"draft")
        for state in (b"stream", b"paused", b"complete"):
            execute("DELETE FROM parts", "history", 174)
            execute("INSERT INTO parts", "history", 174, 0, state)
            assert execute("SELECT p.position,p.part", "history", "0", "173").fetchall() == original
        execute("INSERT OR IGNORE INTO chats", "branch", "/p", "codex")
        assert execute("SELECT workspace FROM chats", "history").fetchone() == ("/p",)
        execute("INSERT OR ABORT INTO parts", "branch", "history", 125)
        prefix = execute("SELECT position", "branch").fetchall()
        assert prefix == [row for row in original if row[0] < 125]
        assert not db.execute("PRAGMA foreign_key_check").fetchall()
        assert db.execute("PRAGMA integrity_check").fetchone() == ("ok",)
    db.close()
print("SQLite recovery, chunking, rollback, queue deduplication, cascades, paging and branch copy passed")
