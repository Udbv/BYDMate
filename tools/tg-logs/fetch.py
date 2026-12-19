#!/usr/bin/env python3
"""Download the diagnostic files the car pinned in the BYDMate bot chat into a durable archive.

The app sends a FID dump or a log with sendDocument and pins it silently (TelegramBackupSink.
sendDocument with pin = true). A bot cannot list the messages it sent, but getChat returns the chat's latest
pinned message with its file. So: take the pinned file, save it in the archive, check it there, unpin
it, and the next pinned file surfaces, until none is left. Nothing is deleted from the chat.

A file is unpinned only after it was saved in an archive directory and checked there: the archive
is given (--archive DIR or BYDMATE_TG_ARCHIVE), exists and is not a temporary directory; the file
was written as NAME.part and renamed, its size equals the size Telegram reports, it reads back, and
a .zip passes zipfile.testzip(). A file of the same name and size already in the archive is kept
as it is. Without a usable archive the script works as --keep: it downloads the latest pinned file
and unpins nothing. An unpinned file is no longer reachable by this script, which is how the raw
logs of 24.10-04.11 were lost when they were fetched into a session's temporary directory.

Environment:
  BYDMATE_TG_BOT_TOKEN  the bot token (required; never printed)
  BYDMATE_TG_CHAT_ID    the chat the app is linked to (required; the script never guesses a chat)
  BYDMATE_TG_ARCHIVE    the archive directory, when --archive is not given

Usage:
  fetch.py --archive DIR      save every pinned file in DIR, unpinning each one after it is checked
  fetch.py [OUT_DIR] --keep   download the latest pinned file to OUT_DIR (default .), unpin nothing
  fetch.py --peek             show the latest pinned file (name, size, date); download or change nothing
  fetch.py --selftest         run the built-in test against a fake Bot API (no network)
"""
import io
import json
import os
import shutil
import ssl
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from datetime import datetime, timezone

API = "https://api.telegram.org"


class Bot:
    """The Bot API over HTTPS. The token goes only into request URLs, never into messages."""

    def __init__(self, token):
        cafile = os.environ.get("SSL_CERT_FILE") or os.environ.get("REQUESTS_CA_BUNDLE")
        self.ctx = ssl.create_default_context(cafile=cafile) if cafile else ssl.create_default_context()
        self.token = token

    def call(self, method, **params):
        data = urllib.parse.urlencode(params).encode() if params else None
        try:
            with urllib.request.urlopen(f"{API}/bot{self.token}/{method}", data=data,
                                        context=self.ctx, timeout=60) as r:
                body = json.load(r)
        except urllib.error.HTTPError as e:
            body = json.load(e)
        if not body.get("ok"):
            raise RuntimeError(f"{method}: {body.get('error_code')} {body.get('description')}")
        return body["result"]

    def download(self, file_path, out):
        with urllib.request.urlopen(f"{API}/file/bot{self.token}/{file_path}",
                                    context=self.ctx, timeout=120) as r:
            shutil.copyfileobj(r, out)


def is_temporary(path):
    """True for the system or session temporary directory, or anything inside one."""
    real = os.path.normcase(os.path.realpath(path))
    parts = [p.lower() for p in real.replace("\\", "/").split("/")]
    if any(parts[i:i + 3] == ["appdata", "local", "temp"] for i in range(len(parts))):
        return True
    roots = {tempfile.gettempdir(), "/tmp", "/var/tmp"}
    roots.update(os.environ[k] for k in ("TEMP", "TMP", "TMPDIR") if os.environ.get(k))
    for root in roots:
        root = os.path.normcase(os.path.realpath(root)).rstrip(os.sep)
        if real == root or real.startswith(root + os.sep):
            return True
    return False


def describe(pinned):
    document = pinned["document"]
    when = datetime.fromtimestamp(pinned.get("date", 0), timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    size = document.get("file_size")
    size_text = f"{size // 1024} KB" if size is not None else "size unknown"
    return f"{document.get('file_name') or '(no name)'} ({size_text}, sent {when})"


def check_file(path, size):
    """Why the saved file is not trusted, or None when it is."""
    actual = os.path.getsize(path)
    if actual != size:
        return f"size {actual} bytes, Telegram reports {size}"
    with open(path, "rb") as f:
        while f.read(1 << 16):
            pass
    if path.lower().endswith((".zip", ".zip.part")):
        try:
            with zipfile.ZipFile(path) as z:
                bad = z.testzip()
        except Exception as e:  # BadZipFile, zlib.error, EOFError, ...: all mean "do not trust"
            return f"not a valid zip ({e.__class__.__name__}: {e})"
        if bad:
            return f"zip member {bad} is damaged"
    return None


def save(bot, document, directory):
    """Save the document in directory. Returns (path, problem); problem is None once it is checked."""
    size = document.get("file_size")
    file_path = bot.call("getFile", file_id=document["file_id"])["file_path"]
    name = os.path.basename(document.get("file_name") or file_path)
    target = os.path.join(directory, name)
    if size is not None and os.path.isfile(target) and os.path.getsize(target) == size:
        return target, check_file(target, size)  # already archived: never rewritten
    stem, ext = os.path.splitext(name)
    n = 1
    while os.path.exists(target):  # same name, other size: keep both
        target = os.path.join(directory, f"{stem}-{n}{ext}")
        n += 1
    part = target + ".part"
    try:
        with open(part, "wb") as f:
            bot.download(file_path, f)
            f.flush()
            os.fsync(f.fileno())
        if size is None:
            return part, "Telegram reports no size to check against"
        problem = check_file(part, size)
        if problem:
            return part, problem
        os.replace(part, target)
        return target, check_file(target, size)
    except (OSError, RuntimeError, urllib.error.URLError) as e:
        return part, f"download failed ({e.__class__.__name__})"


def main(argv, env, bot_factory=Bot, sleep=time.sleep, out=print):
    argv = list(argv)
    archive = None
    if "--archive" in argv:
        i = argv.index("--archive")
        if i + 1 >= len(argv) or argv[i + 1].startswith("--"):
            out("--archive needs a directory")
            return 2
        archive = argv.pop(i + 1)
    flags = {a for a in argv if a.startswith("--")}
    args = [a for a in argv if not a.startswith("--")]
    archive = archive or env.get("BYDMATE_TG_ARCHIVE") or None
    token = env.get("BYDMATE_TG_BOT_TOKEN")
    if not token:
        out("BYDMATE_TG_BOT_TOKEN is not set")
        return 2
    chat_id = (env.get("BYDMATE_TG_CHAT_ID") or "").strip()
    if not chat_id:
        out("BYDMATE_TG_CHAT_ID is not set. Set it to the chat the app is linked to: the script does"
            " not guess a chat, because the newest chat the bot saw may be someone else's.")
        return 2
    if archive and not os.path.isdir(archive):
        out(f"the archive {archive} does not exist; create it or pass the right directory")
        return 2
    bot = bot_factory(token)

    if "--peek" in flags:
        pinned = bot.call("getChat", chat_id=chat_id).get("pinned_message")
        if not pinned or not pinned.get("document"):
            out("nothing pinned")
        else:
            out(f"pinned now: {describe(pinned)}")
            out("Telegram shows only the latest pinned file; older ones surface after it is unpinned.")
        return 0

    keep = "--keep" in flags
    if not keep and (not archive or is_temporary(archive)):
        why = f"the archive {archive} is a temporary directory" if archive \
            else "no archive given (--archive DIR or BYDMATE_TG_ARCHIVE)"
        out(f"{why}: working as --keep, nothing is unpinned.")
        keep = True
    directory = archive or (args[0] if args else ".")
    os.makedirs(directory, exist_ok=True)

    seen = set()
    while True:
        pinned = bot.call("getChat", chat_id=chat_id).get("pinned_message")
        # Right after an unpin getChat may still report that message, or no pin at all, for a
        # while (seen >5 s), so wait up to 20 s for the next one once something was taken.
        for _ in range(20 if seen else 0):
            if pinned and pinned["message_id"] not in seen:
                break
            sleep(1)
            pinned = bot.call("getChat", chat_id=chat_id).get("pinned_message")
        document = (pinned or {}).get("document")
        if not document or pinned["message_id"] in seen:
            break
        seen.add(pinned["message_id"])
        path, problem = save(bot, document, directory)
        if problem:
            out(f"{describe(pinned)}: not trusted, left pinned: {problem} ({path})")
            return 1
        out(f"{path} ({document['file_size'] // 1024} KB, checked)")
        if keep:
            out("left pinned (--keep)")
            break
        bot.call("unpinChatMessage", chat_id=chat_id, message_id=pinned["message_id"])
    if not seen:
        out("nothing pinned")
    return 0


class FakeBot:
    """A chat with a stack of pinned documents; records every call. No network."""

    def __init__(self, files, corrupt=()):
        self.pins = [{"message_id": 9100 + i, "date": 1_790_000_000 + i,
                      "document": {"file_id": f"f{i}", "file_name": name, "file_size": len(data)}}
                     for i, (name, data) in enumerate(files)]
        self.data = {f"f{i}": data for i, (_, data) in enumerate(files)}
        self.corrupt = set(corrupt)
        self.calls = []

    def __call__(self, token):
        return self

    def call(self, method, **params):
        self.calls.append(method)
        if method == "getChat":
            return {"pinned_message": self.pins[-1]} if self.pins else {}
        if method == "getFile":
            return {"file_path": "documents/" + params["file_id"]}
        if method == "unpinChatMessage":
            assert self.pins and self.pins[-1]["message_id"] == params["message_id"]
            self.calls.append(("unpinned", self.pins.pop()["document"]["file_name"]))
            return True
        raise AssertionError(method)

    def download(self, file_path, out):
        file_id = file_path.rsplit("/", 1)[1]
        data = self.data[file_id]
        out.write(data[:-1] if file_id in self.corrupt else data)


def selftest():
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("old.log", "line\n" * 500)
    files = [("bydmate_logs_old.zip", buf.getvalue()), ("trip-new.log", b"trip\n" * 40)]
    token = "123:SECRET"
    env = {"BYDMATE_TG_BOT_TOKEN": token, "BYDMATE_TG_CHAT_ID": "42"}

    def run(argv, env, bot):
        lines = []
        code = main(argv, env, bot_factory=bot, sleep=lambda s: None, out=lines.append)
        text = "\n".join(lines)
        assert "SECRET" not in text and "910" not in text, text  # no token, no message ids
        return code, text

    def listing(d):
        return sorted(os.listdir(d))

    # The durable archive is a scratch directory outside the temp tree, removed afterwards.
    durable = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".selftest-archive")
    if is_temporary(durable):  # a checkout under /tmp
        durable = os.path.join(os.path.expanduser("~"), ".bydmate-fetch-selftest")
    shutil.rmtree(durable, ignore_errors=True)
    os.makedirs(durable)
    try:
        assert not is_temporary(durable), durable

        # Empty chat id: refused before any Bot API call.
        bot = FakeBot(files)
        code, text = run(["--archive", durable], dict(env, BYDMATE_TG_CHAT_ID=" "), bot)
        assert code == 2 and "BYDMATE_TG_CHAT_ID" in text and bot.calls == [], (code, text, bot.calls)

        with tempfile.TemporaryDirectory() as tmp:
            # No archive: works as --keep, downloads the latest file, unpins nothing.
            bot = FakeBot(files)
            code, text = run([tmp], env, bot)
            assert code == 0 and "working as --keep" in text, text
            assert "unpinChatMessage" not in bot.calls and len(bot.pins) == 2, bot.calls
            assert listing(tmp) == ["trip-new.log"], listing(tmp)
            os.remove(os.path.join(tmp, "trip-new.log"))

            # An archive in the temporary directory: nothing unpinned.
            bot = FakeBot(files)
            code, text = run(["--archive", tmp], env, bot)
            assert code == 0 and "temporary directory" in text, text
            assert "unpinChatMessage" not in bot.calls and len(bot.pins) == 2, bot.calls

        # An archive that does not exist: refused, nothing called.
        bot = FakeBot(files)
        code, text = run(["--archive", os.path.join(durable, "missing")], env, bot)
        assert code == 2 and "does not exist" in text and bot.calls == [], (text, bot.calls)

        # --peek: one getChat, nothing downloaded or changed.
        bot = FakeBot(files)
        code, text = run(["--peek"], dict(env, BYDMATE_TG_ARCHIVE=durable), bot)
        assert code == 0 and "trip-new.log" in text and "sent 2026-" in text, text
        assert bot.calls == ["getChat"] and listing(durable) == [], (bot.calls, listing(durable))

        # --keep with an archive: saved and checked there, still pinned.
        bot = FakeBot(files)
        code, text = run(["--archive", durable, "--keep"], env, bot)
        assert code == 0 and "unpinChatMessage" not in bot.calls and len(bot.pins) == 2, bot.calls
        assert listing(durable) == ["trip-new.log"], listing(durable)
        os.remove(os.path.join(durable, "trip-new.log"))

        # The size does not match: never renamed into place, nothing unpinned.
        bot = FakeBot(files, corrupt={"f1"})
        code, text = run(["--archive", durable], env, bot)
        assert code == 1 and "left pinned" in text and "unpinChatMessage" not in bot.calls, (text, bot.calls)
        assert listing(durable) == ["trip-new.log.part"], listing(durable)
        os.remove(os.path.join(durable, "trip-new.log.part"))

        # A damaged zip of the right size: nothing unpinned.
        broken = bytearray(files[0][1])
        broken[len(broken) // 3] ^= 0xFF
        bot = FakeBot([("bydmate_logs_bad.zip", bytes(broken))])
        code, text = run(["--archive", durable], env, bot)
        assert code == 1 and "unpinChatMessage" not in bot.calls, (text, bot.calls)
        for name in os.listdir(durable):
            os.remove(os.path.join(durable, name))

        # Success through BYDMATE_TG_ARCHIVE: each file unpinned exactly once, after it is saved.
        kept = os.path.join(durable, "trip-new.log")
        with open(kept, "wb") as f:
            f.write(files[1][1])  # already archived with the same size: kept, not rewritten
        os.utime(kept, (1_000_000_000, 1_000_000_000))
        bot = FakeBot(files)
        code, text = run([], dict(env, BYDMATE_TG_ARCHIVE=durable), bot)
        assert code == 0, text
        unpinned = [c[1] for c in bot.calls if isinstance(c, tuple)]
        assert unpinned == ["trip-new.log", "bydmate_logs_old.zip"] and bot.pins == [], bot.calls
        assert listing(durable) == ["bydmate_logs_old.zip", "trip-new.log"], listing(durable)
        assert os.path.getmtime(kept) == 1_000_000_000
        with open(os.path.join(durable, "bydmate_logs_old.zip"), "rb") as f:
            assert f.read() == files[0][1]
        for i, call in enumerate(bot.calls):
            if call == "unpinChatMessage":  # every unpin follows its own getFile (save + check)
                assert bot.calls[i - 1] == "getFile", bot.calls
    finally:
        shutil.rmtree(durable, ignore_errors=True)
    print("selftest ok")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    else:
        sys.exit(main(sys.argv[1:], os.environ))
