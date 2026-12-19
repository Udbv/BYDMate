# Diagnostic files from the car, through the bot

The car sends a FID dump or a log to the owner's Telegram bot and pins it silently
(Settings → «Дамп FID», «Журнал останньої поїздки → Надіслати в Telegram», the recorded log).
`fetch.py` saves every pinned file in an archive directory and unpins it once it is checked there,
so nobody has to forward anything.

```sh
BYDMATE_TG_BOT_TOKEN=... BYDMATE_TG_CHAT_ID=... python3 tools/tg-logs/fetch.py --archive D:/BYD/tg-logs/archive
python3 -I -B tools/tg-logs/fetch.py --selftest   # fake Bot API, no network
```

- `BYDMATE_TG_BOT_TOKEN` — the bot's token. Keep it in the environment's secrets, never in a
  chat or in the repository.
- `BYDMATE_TG_CHAT_ID` — the linked chat (required). The script refuses to run without it; it no
  longer guesses the newest chat from the bot's updates, which could be someone else's.
- `--archive DIR` (or `BYDMATE_TG_ARCHIVE`) — the durable archive. A file is unpinned only when the
  archive exists, is not a temporary directory (`%TEMP%`, `AppData\Local\Temp`, `/tmp`), and the
  file was written as `NAME.part`, renamed, has the size Telegram reports, reads back and, for a
  `.zip`, passes `testzip()`. A file of the same name and size already there is not rewritten. If a
  check fails, the file stays pinned and the script stops. Without an archive it works as `--keep`.
- `--keep [OUT_DIR]` — download the latest pinned file and leave it pinned.
- `--peek` — show the latest pinned file (name, size, date) without downloading or unpinning.
  Telegram shows a bot only the latest pin; the older ones surface after it is unpinned.
- The output never shows message ids or the token.

An unpinned file is no longer reachable by the script (it stays in the chat, to be forwarded by
hand). That is how the raw logs of 24.10-04.11 were lost: they were fetched into a session's
temporary directory, which the archive check now refuses.

Limits: the Bot API serves files up to 20 MB to a bot (the app uploads up to 50 MB). The script
only reads, downloads and unpins; it never deletes a message. Configuration backups are sent
unpinned and are never picked up.

## Index of the fetched files

`index.py` builds a searchable index of a directory of fetched files, so a reader looks at the
index first and then greps only the right file (stdlib only, nothing is extracted to disk):

```sh
python3 -I -B tools/tg-logs/index.py <ARCHIVE_DIR> <OUT_DIR>   # writes INDEX.md and index.json
python3 -I -B tools/tg-logs/index.py --selftest
```

- `INDEX.md`: a table of files by date (kind, app version, time span, categories with counts), a
  per-category list of which files contain it, and a "Parked test runs" table (test, start/end,
  `fires`, car before/after, refusals, changes of the car's sign/sla).
- `index.json`: the same as records, with up to 12 sample lines per category.
- Categories: ADAS parked/live/shadow, audio test, nav voice, bump, lanes, `hma` (the auto high
  beam journal, tag `HmaWatch`), Telegram failures, errors, voice (count only). Fid recorder dumps
  get metadata, `#`/bump notes (`fid_notes`) and the «Світло/HMA» value lines (`fid_hma`: HMA
  state, gray, cluster fault, high beam, headlight knob, sensor errors).
- Samples are scrubbed: coordinates become `<geo>`, speeds above 130 become `<fast>`. A `.zip`
  is skipped when a `.txt` of the same name is at least as large. Run the index before the
  archive is used for answers, and keep `OUT_DIR` outside the repository unless it was reviewed.
