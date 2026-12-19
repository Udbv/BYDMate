# Car logs: what they contain (durable memory)

Purpose: a future assistant session has no access to the raw car logs (they live only in the Telegram
chat and in one old session's scratchpad). This file says what the logs contained as of 2026-11-04
(~20:41 car time) so questions can be answered from it, and tells how to get the raw files again.
Privacy: no coordinates, no top speeds, no bot token or chat id are written here. Limits such as
50/70/90/110 are road limits sent by the app, not vehicle speeds.

## 1. How to use

- Fetch: `BYDMATE_TG_BOT_TOKEN=... BYDMATE_TG_CHAT_ID=... python3 tools/tg-logs/fetch.py --archive <ARCHIVE_DIR>`
  (details in `tools/tg-logs/README.md`; `--peek` shows what is pinned without changing anything). It
  saves every pinned file in the archive and **unpins** it only after the saved copy is checked; without
  an archive, or with one in a temporary directory, it unpins nothing. It never deletes a message, so old
  files are still in the Telegram chat, only no longer pinned (and the Bot API serves files up to 20 MB).
  The next fetch returns only files sent after the previous one, so older files come from the archive or
  must be recovered from the chat by hand.
- Index: `python3 -I -B tools/tg-logs/index.py <ARCHIVE_DIR> <OUT_DIR>` writes `INDEX.md` + `index.json`
  (file, kind, version, time span, per-category counts, parked-test table, sample lines). Read the index
  first, then grep only the right file for the category regex.
- `docs/logs/FILES.md` is the machine-made file table from the last index run (262 files indexed on 2026-11-14, 308 in the archive; zips skipped when a same-named .txt exists). Files after 11-04 22:00 (dev.20-dev.22) are in FILES.md but not in the table of section 2; 3.12 covers 11-13/11-14. This file (`INDEX.md`) is the human reading of it.
- Where the raw files were: `/tmp/claude-0/-home-user-BYDMate/13bace2c-94d2-5318-a86b-71357b91e275/scratchpad/log-archive`
  (session scratchpad, will vanish).
- File kinds: `bydmate_logs_*` = 20-minute parts of the automatic logcat trip log (car local time, UTC+2;
  consecutive parts overlap by up to ~10 s); `trip-*.log` = app TripDebugLog (time only, date from the name);
  `bydmate_fidrec_*` = sensor recorder dumps (large; only metadata and `#` notes indexed).
- Category regexes: see `tools/tg-logs/README.md` and the task list in `index.py`.
- A log part can start a minute before its trip log (same session). One trip log = one service run; its header says
  `reason: service start` (34 times; dev.15 trip-20261103-213653 is `app update`) or `app update` (5 times) and the version.
- Caveats: the four oldest logs (2026-10-24/25) lack the version line (version "?"); `trip-20261025-113120.log`
  and `trip-20261029-142648.log` contain only a header. Fid dumps have no versionName, only versionCode.

## 2. Timeline by date and app version

Versions seen: 4.0.1-dev.2 (510) .. dev.9 (517), dev.10 (518) on 2026-10-24..29; 4.1.0-dev.15 (523) .. dev.23 (531)
on 2026-10-30/31; 4.2.0-dev.1 (533) .. dev.15 (547) on 2026-10-31..11-03, dev.18 (550) from 11-03 23:40 (new logs to 11-04 09:13), dev.19 (551) installed 11-04 20:38:14 (log to 20:41:32). Many dev builds were installed during the
2026-11-03 session (dev.2, .3, .6, .11, .15 within one afternoon). Lines in `categories` are counts of matching lines
(each parked/live/shadow line appears in both the trip log and the log part of the same time, so do not add them).
Kinds: trip = trip-*.log, log = bydmate_logs_*, fid = bydmate_fidrec_*.

| date | kind | file (without prefix) | version | local span | categories (count) |
|---|---|---|---|---|---|
| 2026-10-24 | log | `logs_20261024_163628` | ? | 16:34-16:36 | - |
| 2026-10-24 | trip | `trip-20261024-163440` | 4.0.1-dev.2 (510) | 16:34-16:36 | - |
| 2026-10-25 | trip | `trip-20261025-104822` | 4.0.1-dev.2 (510) | 10:48-10:49 | - |
| 2026-10-25 | trip | `trip-20261025-113120` | 4.0.1-dev.3 (511) | - | - |
| 2026-10-25 | log | `logs_20261025_115154` | ? | 11:50-11:52 | errors 1 |
| 2026-10-25 | fid | `fidrec_20261025_115150` | vc 511 | 11:51-14:18 | - |
| 2026-10-25 | log | `logs_20261025_140515` | ? | 14:04-14:05 | - |
| 2026-10-25 | trip | `trip-20261025-140410` | 4.0.1-dev.3 (511) | 14:04-14:05 | - |
| 2026-10-25 | trip | `trip-20261025-171450` | 4.0.1-dev.3 (511) | 17:14-17:15 | lanes_visual 2 |
| 2026-10-25 | trip | `trip-20261025-171535` | 4.0.1-dev.5 (513) | 17:15-17:36 | lanes_visual 295 |
| 2026-10-25 | log | `logs_20261025_173738` | ? | 17:36-17:38 | - |
| 2026-10-25 | trip | `trip-20261025-173626` | 4.0.1-dev.6 (514) | 17:36-17:38 | lanes_visual 2 |
| 2026-10-25 | trip | `trip-20261025-202228` | 4.0.1-dev.6 (514) | 20:22-20:24 | lanes_visual 1 |
| 2026-10-25 | trip | `trip-20261025-205233` | 4.0.1-dev.9 (517) | 20:52-20:53 | - |
| 2026-10-25 | log | `logs_20261025_205319` | 4.0.1-dev.9 (517) | 20:53-20:53 | - |
| 2026-10-27 | log | `logs_20261027_082501` | 4.0.1-dev.9 (517) | 08:24-08:34 | - |
| 2026-10-27 | trip | `trip-20261027-173929` | 4.0.1-dev.9 (517) | 17:39-17:47 | - |
| 2026-10-27 | log | `logs_20261027_174014` | 4.0.1-dev.9 (517) | 17:40-17:47 | errors 3, tg_fail 6 |
| 2026-10-28 | trip | `trip-20261028-131319` | 4.0.1-dev.9 (517) | 13:13-13:22 | lanes_visual 101 |
| 2026-10-28 | log | `logs_20261028_131407` | 4.0.1-dev.9 (517) | 13:14-13:22 | - |
| 2026-10-28 | log | `logs_20261028_182513` | 4.0.1-dev.9 (517) | 18:25-18:34 | - |
| 2026-10-29 | log | `logs_20261029_082708` (zip) | 4.0.1-dev.10 (518) | 08:26-08:40 | errors 6, lanes_visual 1, tg_fail 4 |
| 2026-10-29 | trip | `trip-20261029-082705` | 4.0.1-dev.10 (518) | 08:27-08:40 | lanes_visual 124 |
| 2026-10-29 | fid | `fidrec_20261029_082737` | vc 518 | 08:27-08:28 | - |
| 2026-10-29 | trip | `trip-20261029-140025` | 4.0.1-dev.10 (518) | 14:00-14:08 | - |
| 2026-10-29 | trip | `trip-20261029-142648` | 4.0.1-dev.10 (518) | - | - |
| 2026-10-30 | log | `logs_20261030_133938` | 4.0.1-dev.10 (518) | 13:39-13:41 | - |
| 2026-10-30 | log | `logs_20261030_141742` | 4.1.0-dev.15 (523) | 14:17-14:18 | - |
| 2026-10-30 | trip | `trip-20261030-141739` | 4.1.0-dev.15 (523) | 14:17-14:18 | - |
| 2026-10-30 | trip | `trip-20261030-142643` | 4.1.0-dev.15 (523) | 14:26-15:23 | lanes_visual 615 |
| 2026-10-30 | log | `logs_20261030_142652` | 4.1.0-dev.15 (523) | 14:26-15:23 | - |
| 2026-10-30 | trip | `trip-20261030-171230` | 4.1.0-dev.15 (523) | 17:12-19:49 | lanes_visual 2696 |
| 2026-10-30 | log | `logs_20261030_171237` | 4.1.0-dev.15 (523) | 17:12-19:12 | - |
| 2026-10-31 | trip | `trip-20261031-091953` | 4.1.0-dev.15 (523) | 09:19-09:22 | - |
| 2026-10-31 | log | `logs_20261031_092003` | 4.1.0-dev.15 (523) | 09:20-09:22 | - |
| 2026-10-31 | log | `logs_20261031_092301` | 4.1.0-dev.17 (525) | 09:22-10:23 | errors 1 |
| 2026-10-31 | trip | `trip-20261031-092256` | 4.1.0-dev.17 (525) | 09:23-10:22 | lanes_visual 974 |
| 2026-10-31 | trip | `trip-20261031-102914` | 4.1.0-dev.17 (525) | 10:29-10:32 | - |
| 2026-10-31 | log | `logs_20261031_102921` | 4.1.0-dev.17 (525) | 10:29-10:32 | - |
| 2026-10-31 | log | `logs_20261031_103228` | 4.1.0-dev.18 (526) | 10:29-12:32 | errors 4, lanes_visual 1 |
| 2026-10-31 | trip | `trip-20261031-103222` | 4.1.0-dev.18 (526) | 10:32-12:55 | lanes_visual 1925 |
| 2026-10-31 | log | `logs_20261031_123228` | 4.1.0-dev.18 (526) | 12:32-12:55 | - |
| 2026-10-31 | log | `logs_20261031_125559` | 4.1.0-dev.21 (529) | 12:55-13:33 | adas_shadow 179 |
| 2026-10-31 | trip | `trip-20261031-125552` | 4.1.0-dev.21 (529) | 12:55-13:33 | lanes_visual 559 |
| 2026-10-31 | trip | `trip-20261031-133346` | 4.1.0-dev.22 (530) | 13:33-13:45 | lanes_visual 348 |
| 2026-10-31 | trip | `trip-20261031-142916` | 4.1.0-dev.22 (530) | 14:29-14:29 | - |
| 2026-10-31 | log | `logs_20261031_142922` | 4.1.0-dev.22 (530) | 14:29-14:30 | adas_shadow 2 |
| 2026-10-31 | log | `logs_20261031_143016` | 4.1.0-dev.23 (531) | 14:30-15:24 | adas_shadow 272 |
| 2026-10-31 | trip | `trip-20261031-143012` | 4.1.0-dev.23 (531) | 14:30-15:23 | lanes_visual 1311 |
| 2026-10-31 | trip | `trip-20261031-152851` | 4.1.0-dev.23 (531) | 15:28-16:09 | lanes_visual 657 |
| 2026-10-31 | log | `logs_20261031_152855` | 4.1.0-dev.23 (531) | 15:28-16:10 | adas_shadow 164 |
| 2026-10-31 | log | `logs_20261031_161025` (zip) | 4.2.0-dev.1 (533) | 16:10-16:43 | adas_shadow 164 |
| 2026-10-31 | trip | `trip-20261031-161020` | 4.2.0-dev.1 (533) | 16:10-16:42 | lanes_visual 824 |
| 2026-10-31 | trip | `trip-20261031-170224` | 4.2.0-dev.1 (533) | 17:02-17:31 | adas_parked 12, lanes_visual 70 |
| 2026-10-31 | log | `logs_20261031_170230` (zip) | 4.2.0-dev.1 (533) | 17:02-17:32 | adas_parked 12, adas_shadow 47, errors 3, tg_fail 6 |
| 2026-11-01 | trip | `trip-20261101-105930` | 4.2.0-dev.1 (533) | 10:59-11:14 | - |
| 2026-11-01 | log | `logs_20261101_105938` (zip) | 4.2.0-dev.1 (533) | 10:59-11:14 | adas_shadow 25 |
| 2026-11-01 | log | `logs_20261101_111504` (zip) | 4.2.0-dev.2 (534) | 11:15-11:23 | adas_shadow 55 |
| 2026-11-01 | trip | `trip-20261101-111458` | 4.2.0-dev.2 (534) | 11:15-11:22 | adas_shadow 1, lanes_visual 259 |
| 2026-11-01 | trip | `trip-20261101-141535` | 4.2.0-dev.2 (534) | 14:15-14:43 | lanes_visual 517 |
| 2026-11-01 | log | `logs_20261101_141543` | 4.2.0-dev.2 (534) | 14:15-14:35 | adas_shadow 105, errors 3, tg_fail 6 |
| 2026-11-01 | log | `logs_20261101_143543` (zip) | 4.2.0-dev.2 (534) | 14:35-14:43 | adas_shadow 10, errors 1, tg_fail 2 |
| 2026-11-02 | trip | `trip-20261102-124540` | 4.2.0-dev.2 (534) | 12:45-12:52 | lanes_visual 74 |
| 2026-11-02 | log | `logs_20261102_124550` (zip) | 4.2.0-dev.2 (534) | 12:45-12:52 | adas_shadow 35 |
| 2026-11-03 | trip | `trip-20261103-152252` | 4.2.0-dev.2 (534) | 15:22-15:28 | adas_shadow 1, lanes_visual 165 |
| 2026-11-03 | log | `logs_20261103_152259` (zip) | 4.2.0-dev.2 (534) | 15:22-15:29 | adas_shadow 34, errors 1, tg_fail 2 |
| 2026-11-03 | log | `logs_20261103_152910` | 4.2.0-dev.3 (535) | 15:29-15:49 | adas_shadow 75, bump 1 |
| 2026-11-03 | trip | `trip-20261103-152906` | 4.2.0-dev.3 (535) | 15:29-17:15 | adas_shadow 1, lanes_visual 2550 |
| 2026-11-03 | fid | `fidrec_20261103_152910` | vc 535 | 15:29-15:49 | fid_notes 83 |
| 2026-11-03 | log | `logs_20261103_154911` | 4.2.0-dev.3 (535) | 15:49-16:09 | adas_shadow 108, bump 3, errors 1, tg_fail 2 |
| 2026-11-03 | fid | `fidrec_20261103_154919` | vc 535 | 15:49-16:09 | fid_notes 39 |
| 2026-11-03 | log | `logs_20261103_160912` | 4.2.0-dev.3 (535) | 16:09-16:29 | adas_shadow 123, bump 3, errors 2, tg_fail 4 |
| 2026-11-03 | fid | `fidrec_20261103_160923` | vc 535 | 16:09-16:29 | fid_notes 22 |
| 2026-11-03 | log | `logs_20261103_162913` | 4.2.0-dev.3 (535) | 16:29-16:49 | adas_shadow 114, bump 3, errors 1, tg_fail 2 |
| 2026-11-03 | fid | `fidrec_20261103_162928` | vc 535 | 16:29-16:49 | fid_notes 28 |
| 2026-11-03 | log | `logs_20261103_164914` | 4.2.0-dev.3 (535) | 16:49-17:09 | adas_shadow 118, bump 3 |
| 2026-11-03 | fid | `fidrec_20261103_164933` (zip) | vc 535 | 16:49-17:09 | fid_notes 29 |
| 2026-11-03 | log | `logs_20261103_170914` | 4.2.0-dev.3 (535) | 17:09-17:15 | adas_shadow 52, bump 3, tg_fail 3 |
| 2026-11-03 | fid | `fidrec_20261103_170943` (zip) | vc 535 | 17:09-17:43 | fid_notes 15 |
| 2026-11-03 | log | `logs_20261103_174304` | 4.2.0-dev.3 (535) | 17:43-17:51 | adas_shadow 62, bump 3, errors 1 |
| 2026-11-03 | trip | `trip-20261103-174301` | 4.2.0-dev.3 (535) | 17:43-17:51 | adas_shadow 1, lanes_visual 234 |
| 2026-11-03 | fid | `fidrec_20261103_174304` (zip) | vc 535 | 17:43-17:51 | fid_notes 5 |
| 2026-11-03 | log | `logs_20261103_175203` | 4.2.0-dev.6 (538) | 17:51-18:12 | adas_live 7, adas_shadow 90, bump 2, errors 1 |
| 2026-11-03 | trip | `trip-20261103-175157` | 4.2.0-dev.6 (538) | 17:52-19:45 | adas_live 36, adas_parked 7, adas_shadow 15, bump 1, lanes_visual 2617 |
| 2026-11-03 | fid | `fidrec_20261103_175203` | vc 538 | 17:52-18:12 | fid_notes 9 |
| 2026-11-03 | log | `logs_20261103_181204` | 4.2.0-dev.6 (538) | 18:12-18:32 | adas_live 5, adas_shadow 84, bump 3, errors 3, tg_fail 7 |
| 2026-11-03 | fid | `fidrec_20261103_181205` | vc 538 | 18:12-18:32 | fid_notes 7 |
| 2026-11-03 | log | `logs_20261103_183204` | 4.2.0-dev.6 (538) | 18:31-18:52 | adas_live 4, adas_shadow 57, bump 3 |
| 2026-11-03 | fid | `fidrec_20261103_183208` (zip) | vc 538 | 18:32-18:52 | fid_notes 5 |
| 2026-11-03 | log | `logs_20261103_185206` | 4.2.0-dev.6 (538) | 18:52-19:12 | adas_live 9, adas_parked 7, adas_shadow 27, bump 3, errors 1, tg_fail 3 |
| 2026-11-03 | fid | `fidrec_20261103_185211` (zip) | vc 538 | 18:52-19:12 | fid_notes 6 |
| 2026-11-03 | log | `logs_20261103_191207` | 4.2.0-dev.6 (538) | 19:11-19:32 | adas_live 4, adas_shadow 98, bump 4, tg_fail 1 |
| 2026-11-03 | fid | `fidrec_20261103_191212` (zip) | vc 538 | 19:12-19:32 | fid_notes 32 |
| 2026-11-03 | log | `logs_20261103_193207` | 4.2.0-dev.6 (538) | 19:32-19:45 | adas_live 7, adas_shadow 70, bump 3 |
| 2026-11-03 | fid | `fidrec_20261103_193215` (zip) | vc 538 | 19:32-19:45 | fid_notes 4 |
| 2026-11-03 | log | `logs_20261103_194548` | 4.2.0-dev.11 (543) | 19:45-20:05 | adas_live 16, adas_shadow 116, audio_test 93, bump 2, errors 1 |
| 2026-11-03 | trip | `trip-20261103-194542` | 4.2.0-dev.11 (543) | 19:45-21:28 | adas_live 118, adas_parked 22, adas_shadow 25, audio_test 93, bump 2, lanes_visual 2445 |
| 2026-11-03 | fid | `fidrec_20261103_194548` (zip) | vc 543 | 19:45-20:05 | fid_notes 17 |
| 2026-11-03 | log | `logs_20261103_200549` | 4.2.0-dev.11 (543) | 20:05-20:25 | adas_live 47, adas_shadow 115, bump 3, errors 1, tg_fail 2 |
| 2026-11-03 | fid | `fidrec_20261103_200550` (zip) | vc 543 | 20:05-20:25 | fid_notes 20 |
| 2026-11-03 | log | `logs_20261103_202549` | 4.2.0-dev.11 (543) | 20:25-20:45 | adas_live 20, adas_parked 22, adas_shadow 61, bump 3, errors 1, tg_fail 2 |
| 2026-11-03 | fid | `fidrec_20261103_202554` (zip) | vc 543 | 20:25-20:45 | fid_notes 7 |
| 2026-11-03 | log | `logs_20261103_204550` | 4.2.0-dev.11 (543) | 20:45-21:05 | adas_live 23, adas_shadow 100, bump 3, errors 1, tg_fail 2 |
| 2026-11-03 | fid | `fidrec_20261103_204554` (zip) | vc 543 | 20:45-21:05 | fid_notes 20 |
| 2026-11-03 | log | `logs_20261103_210550` | 4.2.0-dev.11 (543) | 21:05-21:25 | adas_live 14, adas_shadow 102, bump 3 |
| 2026-11-03 | fid | `fidrec_20261103_210555` | vc 543 | 21:05-21:25 | fid_notes 26 |
| 2026-11-03 | log | `logs_20261103_212553` | 4.2.0-dev.11 (543) | 21:25-21:28 | adas_shadow 2, bump 3 |
| 2026-11-03 | fid | `fidrec_20261103_212558` | vc 543 | 21:25-21:31 | fid_notes 2 |
| 2026-11-03 | trip | `trip-20261103-213134` | 4.2.0-dev.11 (543) | 21:31-21:36 | adas_live 5, adas_shadow 1, lanes_visual 29 |
| 2026-11-03 | log | `logs_20261103_213138` | 4.2.0-dev.11 (543) | 21:31-21:36 | adas_live 5, adas_shadow 9, bump 3, errors 1 |
| 2026-11-03 | fid | `fidrec_20261103_213138` | vc 543 | 21:31-21:36 | - |
| 2026-11-03 | trip | `trip-20261103-213653` | 4.2.0-dev.15 (547) | 21:36-22:12 | adas_live 7, adas_parked 27, lanes_visual 360 |
| 2026-11-03 | fid | `fidrec_20261103_213658` (zip) | vc 547 | 21:36-21:57 | - |
| 2026-11-03 | log | `logs_20261103_213658` (zip) | 4.2.0-dev.15 (547) | 21:41-21:56 | adas_live 2, adas_shadow 15, errors 1 |
| 2026-11-03 | log | `logs_20261103_215701` (zip) | 4.2.0-dev.15 (547) | 21:56-22:13 | adas_live 5, adas_shadow 17, bump 3 |
| 2026-11-03 | fid | `fidrec_20261103_215701` (zip) | vc 547 | 21:57-22:13 | fid_notes 13 |
| 2026-11-03 | log | `logs_20261103_221403` (zip) | 4.2.0-dev.15 (547) | 22:14-22:34 | adas_live 16, adas_shadow 63, bump 2, errors 2, tg_fail 2 |
| 2026-11-03 | fid | `fidrec_20261103_221403` (zip) | vc 547 | 22:14-22:34 | fid_notes 33 |
| 2026-11-03 | trip | `trip-20261103-221354` | 4.2.0-dev.15 (547) | 22:14-23:40 | adas_live 287, lanes_visual 1742 |
| 2026-11-03 | log | `logs_20261103_223404` | 4.2.0-dev.15 (547) | 22:34-22:54 | adas_live 113, adas_shadow 70, bump 3 |
| 2026-11-03 | log | `logs_20261103_225404` | 4.2.0-dev.15 (547) | 22:54-23:14 | adas_live 66, adas_shadow 54, tg_fail 14 |
| 2026-11-03 | log | `logs_20261103_231404` | 4.2.0-dev.15 (547) | 23:14-23:34 | adas_live 96, adas_shadow 74, tg_fail 14 |
| 2026-11-03 | log | `logs_20261103_233405` | 4.2.0-dev.15 (547) | 23:34-23:40 | adas_live 1, adas_shadow 12, tg_fail 8 |
| 2026-11-03 | fid | `fidrec_20261103_223404`, `_225405`, `_231408`, `_233409` | vc 547 | 22:34-23:40 | fid_notes 21/5/33/1 |
| 2026-11-03 | trip | `trip-20261103-234038` | 4.2.0-dev.18 (550) | 23:40-00:48 | adas_live 300 (270 with camera), lanes_visual 759 |
| 2026-11-03/04 | log | `logs_20261103_234043`, `_20261104_000043`, `_002044`, `_004045` | 4.2.0-dev.18 (550) | 23:40-00:48 | adas_live 264/14/22/0, adas_shadow 51/78/90/55 |
| 2026-11-04 | fid | `fidrec_20261103_234043`, `_20261104_000045`, `_002046`, `_004049` | vc 550 | 23:40-00:48 (+ tail to 03:40?) | fid_notes 3/2/55/39 |
| 2026-11-04 | trip | `trip-20261104-085953` | 4.2.0-dev.18 (550) | 09:00-09:13 | bump 5 |
| 2026-11-04 | log | `logs_20261104_090001` | 4.2.0-dev.18 (550) | 09:00-09:13 | adas_shadow 92, errors 1 |
| 2026-11-04 | fid | `fidrec_20261104_090001` | vc 550 | 09:00-09:52 (metadata span) | fid_notes 41 |

## 3. Findings by topic

Times are car local time, 2026-11-03 unless a date is given. File names are in `docs/logs/FILES.md` form.

### 3.1 ADAS parked tests (app builds 4.2.0-dev.1, dev.6, dev.11, dev.15)

Five distinct runs (the 10-31 pair is one session) in 4 sessions (each appears twice: trip log + log part). No `refused` or `frames refused` lines in any run
(refusals were not logged before 4.2.0-dev.18; the newest files, 22:34, are still dev.15 so run 5 is still the latest). Two test kinds exist: the single-limit test (limit + camera 300 m) and the limit change test
(`AdasLimitChangePlan`, variants plain/link/class/link+class, limits 70 and 110 alternating every 6 s).
`fires={rc=count}`: rc 0 = frame delivered, rc 11 = gateway refused (services not started or stopped by someone else).

| # | file (trip log) | time | kind | fires | car before -> after |
|---|---|---|---|---|---|
| 1 | trip-20261031-170224 (dev.1) | 10-31 17:02:59 | single-limit, `limit=70 camera=300m` | 0=438 | sign=- -> 70 within 1 s |
| 2 | same | 10-31 17:03:42 | single-limit, `limit=110 camera=300m` | 0=444 | 70 -> 110 within 2 s |
| 3 | trip-20261103-175157 (dev.6) | 19:04:23 | single-limit, `limit=110 camera=300m` | 0=444 | sign=50 -> 50, no change (acc=2) |
| 4 | trip-20261103-194542 (dev.11) | 20:27:22 | limit change test - INVALID | 0=2, 11=1694 | 50 -> 50, no change (acc=2) |
| 5 | trip-20261103-213653 (dev.15) | 21:37:40 | limit change test (`limit change pathID=...`) | 0=1681 (all delivered) | 5 -> 70 at 21:38:48 (acc 2 -> 1) |
| 6 | bydmate_logs_20261104_203818 (dev.19; no trip-log line, see 3.11) | 11-04 20:39:13 | limit change round 2 (`class`, `link+class`) | 0=1664 (all delivered) | sign=- -> sign=- (acc 2 -> 1 at 20:40:43) |

Details:
- Run 1 end line says "шлюз SOME/IP недоступний" although fires were all rc 0; run 2 says "завершено". The first-frames rc
  is `[11, 11, 11]` in every run (services not yet started), then `startService(...) rc=0` for 2-4 services.
- The single-limit test (runs 1-3) worked on 10-31 (dev.1) with acc=1, and did not on 11-03 (dev.6, run 3: car stayed at 50, the camera sign) with acc=2.
  Hypothesis, not proven: the car only takes a sign from the app when acc is 1 (ICA/ACC state) - the one successful run on 11-03 (run 5) also shows acc=1 after.
- Run 4 (dev.11, 20:27 session) is invalid: fires 0=2, 11=1694, because the drive-time sender stopped the gateway services (fixed in dev.14).
  "No change" says nothing about the limit change variants.
- Run 5 (dev.15, 21:37) delivered all 1681 frames. The car showed sign=5 before, took nothing in the plain and link variants, switched to 70 at 21:38:48
  during the `class` variant (2 s into the second 70 step, RoadClass=2) and stayed at 70 to the end. 110 was always sent with RoadClass 0
  (omitted by proto3) and was never taken. Only one `car:` line exists (21:38:48).
- The files fetched at ~22:34 (dev.15, trip-20261103-213653 now complete to 22:12:48, logs 215701 and 221403) hold no new parked test: the only `parked test` lines are still run 5.
- Round 2 (dev.16: class and link+class variants, RoadClass 1 and 2, 12 s per value) was run once, on 11-04 20:39 (dev.19): run 6, see 3.11. The car took none of the changes.
- There is no route test: the start line `parked test start route pathID=` does not occur in any log. Three attempts by the owner from the map left no
  trace because refusals were not logged (fixed in 4.2.0-dev.18).

### 3.2 ADAS live sending (from dev.6, 2026-11-03 18:03)

- First "ADAS live switched on" 18:03:38 (dev.6, trip-20261103-175157); off/on again 19:04:14; later builds do not log the switch
  but keep sending (trip-20261103-194542: 118 live lines 19:46..21:23; trip-20261103-213134: 5 lines; log part 213658: first frames 21:42:10).
- Each start logs `first frames rc=[11, 11, 11], services started rc=[0, 0, 0, 0]`, then `send SpdLmtSpeedValue=N ... rc=[0, 0, 0]`.
  From dev.11 a change of the Waze limit is sent as `restart for the new limit A -> B (services restarted=true)` (first at 19:57:52,
  70+ times until 21:23). `clear: no Waze limit` appears when Waze has no limit (e.g. 18:40:16, 18:50:11, 19:04:08, 20:22:10).
- Limits sent: 5, 20, 50, 60, 70, 90, 110 (5 and 20 are odd: 21:23:00 -> 20, 21:23:06 -> 5, 21:32:04 -> 5, tests of the car's low sign range).
- Did the car's sign follow? Measured on 86 sends (first car sign line within 90 s after each send): mostly **no**.
  The car kept its own sign (50, 70, 90, 40, 30 from its camera/map) in the large majority of cases, e.g. sends of 110 at 19:58:59,
  20:03:30, 20:09:10, 20:11:53, 21:12:03 were all answered by sign=50. Clear cases where it did follow: 20:08:34 send 90 -> sign=90 within 1 s
  (then back to 70 and 50 within 25 s); 21:23:00 send 20 -> sign=20 in 3 s; 21:32:04 send 5 -> sign=5 in 2 s (trip-20261103-213134, log 213138);
  and the car stayed at 5 after the next send of 50 at 21:32:27 (episode "waze>lost waze=50 car=5" at 21:34:46).
  Before 18:39 the car showed 90 while Waze said 50 and the app sent 50 (18:07:15, 18:10:31, 18:16:29, 18:23:40): no follow.
- dev.10-15 restarted navigation and the gateway services on every new limit; on 11-03 20:46-21:03 eleven restarts were never followed by the car.
- On the evening of 11-03 the head unit's ADAS view froze (car parked, no surroundings) until the multimedia was restarted. 4.2.0-dev.17 removed the restart
  and never stops the services.
- New in the 21:56-22:34 files (dev.15, no `waze limit change` after 21:34 in the app, restart-per-limit still active):
  - 21:42:10 first frames rc=[11,11,11] and the first send (50) also rc=[11,11,11] (not delivered). Next sends rc=[0,0,0]: 22:05:44 send 50, 22:10:27 restart 50 -> 110 send 110.
    Car sign was "-" the whole time 21:57-22:12 (acc=1 ica=1, mostly standing/slow, `both=0 wazeOnly=111`): no sign to follow, no change after the 50 or 110 sends.
    The 70 left by the parked test (21:38:48) was gone by 21:57.
  - Car restarted the app process 22:14:01 (`service_start: new process`, new pid; the 215701 part ends 22:13:07). 22:14:29 first frames rc=[11,11,11] and send 110 rc=[11,11,11]
    (not delivered, services started only now). Car sign "-" until 22:16:33, then sign=110 (Waze also 110; no send after 22:14:29 until 22:17:57, so probably the car's own value).
  - 22:17:57 restart 110 -> 90, send 90 rc 0: car sign went 110 -> 70 at 22:18:07 (not 90) and **stayed at 70 until the end of the log (22:34)**, through seven more sends:
    22:18:26 send 50, 22:20:27 send 110, 22:24:50 send 90, 22:26:48 send 50, 22:29:36 send 90, 22:29:51 send 110 (all rc 0, each with a service restart). Car acc 2/3, ica 1/3/5 flicker as before.
    Shadow stats at 22:33: 558 samples, 498 with both signs, agree 41 (8%), differ 457, top pairs waze/car 110/70 x235, 50/70 x142, 90/70 x75, 90/110 x5. So the car's sign stayed 70 over the whole drive
    while Waze said 50/90/110: either the car's own map limit, or a 70 stuck from the app's frames (the parked test also ended at 70); the logs cannot tell which.
- Conclusion so far: the live feed is accepted (rc 0) but the car's displayed sign is usually decided by the car itself; following happened
  only in short windows and for unusual values. No evidence in the logs of the car losing its own sign because of the app.

### 3.3 ADAS shadow (Waze limit vs the car's sign)

- Shadow logging (`AdasShadow`) is present from trip 2026-10-31 12:55 (dev.21) on; each ~2 s it logs `car sign=.. sla=.. acc=.. ica=.. waze=..`,
  and a periodic `alive route=... samples=.. agree=..% differ=.. topDiffer(waze/car)=[..]`. the trip log also has `limit episode` and `drive summary` lines
  (37 episodes: waze>waze 14, wazeFirst 8, waze>lost 8, carFirst 4, car>lost 4, car>car 3, waze>both 3).
- Agreement is low: bydmate_logs_20261031_125559 ends with agree 4% (941 of 1111 samples differ, top pairs waze/car 90/50 x469, 90/5 x272, 50/5 x89);
  bydmate_logs_20261031_143016 ends with 29% (90/50 x525, 110/50 x154, 90/70 x118, 90/40 x106); bydmate_logs_20261103_194548 ends with 22%
  (90/50 x284, 110/50 x102). The car most often shows 50 where Waze says 90 or 110 (car sign appears sticky at 50, also 5/10/30/40 appear).
- bydmate_logs_20261103_221403 ends at 8% agreement (110/70 x235, 50/70 x142, 90/70 x75): the car showed a constant 70 from 22:18:07 to 22:34 (see 3.2).
- bydmate_logs_20261103_215701 (21:57-22:12): car sign "-" throughout, `both=0 wazeOnly=111` of 124 samples (route=true, waze 50 then 110).
- Some windows have no car sign at all: bydmate_logs_20261103_154911 ends with `both=0 wazeOnly=1101` (car sign "-" for 42 km, route=true, waze=90).
- `trip-20261103-152252` / `152906`: `drive summary samples=0` at 15:23 and 17:00 (nothing to compare).

### 3.4 Audio channel test (dev.11, trip-20261103-194542 / bydmate_logs_20261103_194548)

- Ran twice, 19:46:41-19:47:19 and 19:47:22-19:48:00 (`start variants=8 voice_ready=false`, so the "voice" was a tone, `voice=tone`).
  Spotify (com.spotify.music) held audio focus (GAIN) throughout.
- During assistant+duck in the first run (19:47:01) the focus stack also held com.android.server.telecom client "AudioFocus_For_Phone_Ring_And_Calls"
  (GAIN_TRANSIENT, flags LOCK) and Spotify showed `loss: LOSS_TRANSIENT`. In the second run (19:47:42) assistant+duck had only Spotify (GAIN, loss none).
- Variants (each with and without focus request, "+duck" = focus granted, "-nofocus" = not requested): media, navigation, assistant, notification.
  Results are identical in both runs: media, navigation and assistant variants `played=true` (durations 2.1/2.5, 2.7/3.0, 3.3/3.6 s);
  notification+duck and notification-nofocus `played=false` (3.9 s, 4.2 s).
- `played` is the player state, not what the driver heard. What the owner heard per variant is **not in the logs** (see open questions).
  The focus-stack dumps ("before/during") are in the file; the ducking of Spotify (`ducked players piids:` list) is empty in all variants: no variant ducked.

### 3.5 Navigation voice

- No line matching `NAVVOICE|NavVoice` exists in any indexed file (all 118). The feature either was not enabled/instrumented in these builds
  or never ran; the voice-related data is only the audio test above (voice_ready=false).
- `NLU|VoiceController` (counts only): no matches in the indexed logs either.

### 3.6 Bump detection / recording (4.2.0-dev.3+, from 2026-11-03 15:29)

- Component `BumpRec` starts a fid recording per 20-minute part: `started bydmate_fidrec_<time>.txt: registered=2883` (registered signals; every part)
  and, when the part is done, `part done` + `<file> to telegram: sent`. Present in all log parts from 15:29 to 22:34 (24 files); 22:14:05 the 215701 recording was sent (`sent`), the 22:14 part ends with `stopped: manual events=808558` (22:34:04).
- Fid dumps carry `#detail` notes (detail windows -8000..+3000 ms) written when a sensor crosses a threshold: top triggers Adas.ADAS_WY_PITCH_RATE (101),
  ADAS_TLA_STRAIGHT_LIGHT_STATUS (78), ADAS_X_AXIS_ACCELERATION (77), ADAS_Y_AXIS_ACCELERATION (53), ADAS_WX_ROLL_RATE (50), Speed.SPEED_BRAKE_S (7).
  In dev.15 parts: 13 notes (21:57 part, 22:07-22:12, incl. 3 `bump? noted` pp 14.1-14.4) and 33 (22:14 part, mostly ADAS_TLA_STRAIGHT_LIGHT_STATUS 0/3 and pitch rate; no `bump? offered`). Note counts per 20-minute dump fall from 83 (15:29 part) to 2-30 later (see `fid_notes` in the timeline).
- `BUMP bump? pp=.. v=.. answer=none`: the prompter asked three times (18:40:41 trip-20261103-175157, 19:54:36 and 21:23:03 trip-20261103-194542); each time
  `answer=none` (no reply from the driver). The 21:23 case also has fid notes `bump? noted` x2 and `bump? offered` x1 (bydmate_fidrec_20261103_210555).
  Peak-to-peak value pp ~22 in all three offers.
- Telegram: recordings were sent per part; two were lost: `bydmate_fidrec_20261103_185211 to telegram: failed for good` (19:13:12).

### 3.7 Lanes / visual reader

- Present in 27 files (almost every trip log), 2026-10-25 17:15 onward. `VISUAL navBarDirection ... icon=N exit=.. name=big_trans_direction_*` lines
  (the arrow read from the Navigator nav bar: icons 1, 5, 11, 2, 25/26/27 with exit numbers) dominate: e.g. 3100 lines for icon=1, 2990 for icon=5.
- `VISUAL laneGuidanceView ... unmatched grid=...` (791 lines): the lane arrow view was read but no template matched.
- `LANES pixels src=tree display=0 container=0,84,960,180 cells=2 ...`: first seen at trip-20261031-103222 (dev.18) 10:39; a lane grid was read (cells=2, arrows `#0/#1`).
  1407 non-empty LANES lines overall; an early `container=- count=0` shape (empty) at 2026-10-30 17:12.
- The largest sessions: trip-20261030-171230 (2696 lines, 17:12-19:49), trip-20261103-175157 (2617), trip-20261103-152906 (2550).

### 3.8 Telegram sending problems

- 16 files with failures. Kinds and examples:
  - `UnknownHostException` / `failed NO_NETWORK` (no network at send time): 10-27 17:40, 10-29 08:30, 10-31 17:03, 11-01 14:15, 11-03 18:14-18:17.
  - `SocketTimeoutException`: 10-27 17:43, 11-03 20:07 and 20:36.
  - `FileNotFoundException` (the file to send was gone/unreadable): 11-01 14:37, 11-03 17:46 and 18:54, 21:41 (`recording to telegram: unreadable`).
  - `HTTP:400` once: 11-03 17:11:14 (bydmate_logs_20261103_170914), `log to telegram: failed HTTP:400`.
  - `failed for good` (AutoTripLog gave up): bydmate_logs_20261103_175203 (18:16:04), _183204 (18:56:06), _185206 (19:14:07); and the fid `_185211` (19:13:12).
- 22:16:56 `recording to telegram: unreadable FileNotFoundException` and 22:17:56 `log to telegram: failed NO_NETWORK` + `AutoBackup telegram rc=io SocketTimeoutException` (bydmate_logs_20261103_221403); 16:56 refers to the recording that was being sent, check the archive for what got lost.
- Consequence: the parts named "failed for good" were probably never delivered (check the archive for them before relying on them).
  Configuration backups are sent unpinned and are never picked up by `fetch.py`.

### 3.9 Errors and crashes

- 21:56-22:34 files: no `E/`, no Exception/FATAL except the Telegram failures above; `FidPush: subscribed=143 ok=123 failed=20` at 22:14 again; no NAVVOICE/NavVoice/AudioChannelTest lines (0 hits in the new files).
- No `FATAL`, `AndroidRuntime` or crash was found in any file (0 hits). `errors` counts are almost all Telegram failures (above).
- Other errors: `E/ActivityManager: Failure starting process com.bydmate.app.waze ... SecurityException: Package com.bydmate.app.waze is currently frozen!`
  (bydmate_logs_20261031_103228, 10:32:18, right after the dev.17 -> dev.18 update); `FidRec dev=1031 ...BYDAutoPanoramaDevice: registered=0/62 err=RemoteException`
  (2026-10-25 11:51 and 10-29 08:27, three times); `E/AbsBYDAutoSettingListener: onDataEventChanged` (10-31 09:35, a system listener, not the app);
  `FidPush: subscribed=143 ok=123 failed=20` at each app start from 17:43 on 11-03 (20 FIDs always fail to subscribe).

### 3.10 New files fetched 2026-11-04 (09:13 car time): dev.15 tail and dev.18

Files: trip-20261103-221354 (dev.15, now ends 23:40), logs 223404/225404/231404/233405 (dev.15), then dev.18 (550, installed 23:40:38 as `app update`, new process): trip-20261103-234038, logs 234043/000043/002044/004045, and after a gap (car off 00:48 - 08:59) trip-20261104-085953 + logs_20261104_090001 (new process 09:00). Matching fidrec zips for each. Car time 22:34-00:48 and 09:00-09:13.

**Parked tests: none.** No `parked test` line of any kind (start, now, car, refused, route, pressed, failed, end, frames refused, services left) and no `AdasLimitChangePlan` in any new file, in trip logs, log parts or fid notes. So the route test and limit change round 2 (class / link+class, RoadClass 1 for 110 and 2 for 70, 12 s per value) have **still not been run** (dev.18 was installed and driven, but nobody pressed the test). Verdict: no data on whether the car follows 70<->110, nor on whether the route send changes anything. Run 5 (3.1) stays the latest parked run.

**ADAS live, dev.15 22:34-23:40** (restart-per-limit still active, 42 `restart for the new limit` lines in trip-20261103-221354; all sends rc=[0,0,0]): the car's sign was 70 (sla=70, acc=2) at 22:36 and unchanged through every send of 90/50/110 until 23:19 (sends at 22:35:26 90, 22:38:05 50, 22:39:46 90, 22:39:56 110, ... 23:07:09 110). Then the car changed on its own: 23:19:47 sign=60, 23:20:21 50, 23:20:23 30 (acc 3 then 2), stuck at 30 through the sends 23:24-23:31 (90, 50, 90, 110, 10, 110). Only possible exception 23:20:21 car=50 with waze=50 (the send of 50 came at 23:20:22, one second AFTER the car). The odd value 10 was sent at 23:30:40 (car stayed 30). So over 22:35-23:40: ~35 limit changes sent, zero followed. This was the 'sign stuck at 70, then 30' period; again the car sign is the car's own, and ~40 restarts did not make it take app values.

**ADAS live, dev.18 23:40-00:32** (no restarts: 0 `restart for the new limit` lines; services started once at 23:40:43; 368 sends, all rc 0 except the first frames after start `first frames rc=[11,11,11]` and the first send, same as before). The new thing in dev.18: **camera frames**: sends with `cameraType=1 cameraDistance=N SpdLmtEleEyeDist=N` (270 sends 23:44:59-23:55:xx and 00:09-00:11, almost all limit 110, counts: 110 x254, 50 x8, 30 x3, 70 x2, 90 x2, 80 x1), distance counting down 2500 -> 20 (then jumping to 28400, 72400, 91400 etc: the value is not reset sensibly) about 1 frame/s near the camera, ~3 s far away. Car reaction: none visible: sign stayed 70 through the whole camera period (the shadow log has no camera field; the head unit sign was 70, acc=2).
  Limit sends vs car sign (all rc 0):
  | time | sent | car sign (own readings, `sla` same) |
  |---|---|---|
  | 23:41:00 / 23:41:03 | 90 / 70 | 30 until 23:41:10; 70 at 23:41:12 (9 s after the 70 send; the only candidate for 'car took a send') |
  | 23:41:27 | 110 | 70 (no change) |
  | 23:49:27 | 90 | 90 at 23:49:27.9, 0.4 s after the send (coincidence or taken), then 70 at :34.0 |
  | 23:49:34.5 / :38.5 | 70 / 50 | car showed 70 at :34.0 and 50 at :38.0, i.e. BEFORE each send (the app follows the car: waze=70/50 appears with the car) |
  | 23:49:48 | 110 | 70 at :46 before it; 70 through 23:56 (and 110 kept being sent) |
  | 23:56:33 | clear (no Waze limit) | car 70, then 70 with waze=- until 00:10 |
  | 00:10:34 | 110 | 70 (no change); 00:25-00:26 waze 50/30 vs car 70/50 |
  From 00:12 `waze=-`, from 00:26 car sign 70 -> 10 (00:27-00:30 own), then no sign '-' (acc=2). No sends 00:32-00:48 (the car stopped getting a limit). Conclusion: dev.18 without restarts and with camera frames delivered everything (rc 0) but the car never took 110, and the car sign again behaved as its own value (70 constant for ~30 min where Waze said 50/90/110).
  Exceptions where the car moved right after a send: the 23:41:12 case and 23:49:27. Both are weak (car-first cases in the same minute show the car leads Waze/app).
- 09:00-09:13 (dev.18, `route=false waze=-`): no Waze limit, no sends; car sign 30/40/5 (own), acc=2 (`carOnly=275 of 292`). Nothing sent.

**Head unit ADAS view:** no line about freezing; no restarts of gateway services in dev.18 (stop/start does not occur; only the one `services started rc=[0,0,0,0]` per app process). Process ids: 4608 (22:14-23:40 dev.15), 26216 (dev.18 23:40-00:48 at least), 4321 (09:00).

**Navigation voice / audio / TTS:** 0 hits for NAVVOICE|NavVoice|AudioChannelTest|TextToSpeech|Голос in all 12 new files (no voice id visible, no `said/focus/played/no voice` lines). Nothing new about voice.

**Errors:** no E/, no Exception/FATAL/AndroidRuntime other than Telegram: `AutoBackup telegram rc=io UnknownHostException` x19, `SocketTimeoutException` x3, `TgReport log to telegram: failed NO_NETWORK` (22:54-22:57, 23:14-23:17, 23:34-23:39, 00:02-00:05 - the parts resent later: `sent` 22:58:05, 23:17:10, 23:39:11, 00:06:21), `recording to telegram: unreadable FileNotFoundException` at 23:41:38 and 09:02:53. The 09:00 process also sent the last 00:40 recordings. All files were fetched, none lost. `FidPush` 143/123/20 as before.

### 3.11 New files fetched 2026-11-04 (~20:43 fetch): parked test round 2 on dev.19 and the second ADAS view freeze

Files: trip-20261104-203735 + logs_20261104_203739 (zip) + fidrec_20261104_203740 (zip), all dev.18 (550, process 23337, car on at 20:37:36);
logs_20261104_203818.txt (**dev.19 (551)**, process 25430, raw .txt not zip; it covers 20:38:14-20:41:32); fidrec_20261104_154711 (zip, 15:47-18:24, 5 MB, an
earlier session; its log part and trip log were never delivered, so 15:47-20:37 has no log at all). The dev.19 recording (fidrec_20261104_203818) is not in the archive.
Why the log ends at 20:41:32: it is a raw .txt with `--- end snapshot ---` after only 3 minutes (a normal 20-minute part comes zipped), i.e. the owner stopped the
recording by hand (Settings button) or sent it; it is not a crash or a process death (0 hits for `Process .* has died`, `ANR in`, `FATAL`, `am_crash`, `binderDied`, `DeadObject`).
Capture caveat: every line in these logs is from the app's own pid (23337 / 25430); system tags (ActivityManager, Adas/Hmi/Avm/NOA, ServiceManager, the ADAS display app) are not recorded, so the logs cannot show the head unit side.

**Session timeline (car time 11-04)**

| time | event |
|---|---|
| 20:37:36 | car on, dev.18 service start (pid 23337); `bind server rc=true`, `startService(0xb010a00010000) rc=0` (the HUD service only) |
| 20:37:41 | AdasShadow `car sign=- sla=- offset=9 acc=2 cruise=- ica=1 noaGray=0 waze=- speed=0`; the app's own `would send ... NavigationStatus=9` (shadow only) |
| 20:38:02-05 | `com.android.packageinstaller` in the foreground: the owner installs dev.19 |
| 20:38:14-17 | new process 25430 (dev.19); `bind server rc=true`, `startService(0xb010a00010000) rc=0` again; `adas-subscribe confirmed=7` |
| 20:39:13.842 | `parked test start limit change pathID=1793817553 car before: sign=- sla=- offset=9 acc=2 cruise=- ica=1 noaGray=0` |
| 20:39:13.847 | second `bind server` (new HudSomeIpBridge instance for the test); frames at start: `NavigationStatus_LinkInfoNotify {NavigationStatus=9}` 4 B + marker `variant {class}` |
| 20:39:14.050 | `parked test first frames rc=[11]` (the ADAS services were not running), then `startService` rc=0 for 0xb000700070000, 0xb820282020000, 0xb002b002b0000, 0xb002d002d0000 (20:39:14.051-.055); no `frames refused` line afterwards |
| 20:40:55.270 | `parked test: services left running`, then `parked test end: завершено fires={0=1664} car after: sign=- sla=- offset=9 acc=1 cruise=- ica=1 noaGray=0` |
| 20:41:19 | AdasShadow alive line: `sign=- ... acc=1 ica=1 noaGray=0` (unchanged, no sends, `route=false waze=-`) |
| 20:41:32 | `--- end snapshot ---`: hud `status=ON frames_sent=0`, `route_summary: (no route)`; last line of the file |

**Test steps (run 6; limit change round 2).** Test kind: limit change (`limit change pathID=1793817553`), not a route test (no `parked test route pressed` line; the route test still has not been run).
Frames are fired every 200 ms; each variant is 2 s `NavigationStatus=9` (stopped) + 4 limit steps of 12 s each. Limits are road limits, not speeds.

| time | variant | what was sent (changed frames only) |
|---|---|---|
| 20:39:13.8 | class | NavigationStatus=9 (stopped, 2 s gap) |
| 20:39:16.076 | class | NavigationStatus=8 + `TrafficInfoNotify {SpdLmtSpeedValue=70 SpdLmtEleEyeDist=0 DistToDsttn=2000 TimeToDsttn=120 RoadClass=2}` |
| 20:39:28.242 | class | limit 110, DistToDsttn=1800, RoadClass=1 |
| 20:39:40.214 | class | limit 70, DistToDsttn=1600, RoadClass=2 |
| 20:39:52.172 | class | limit 110, DistToDsttn=1400, RoadClass=1 |
| 20:40:04.133 | link+class | NavigationStatus=9 (2 s gap) |
| 20:40:06.154 | link+class | NavigationStatus=8, limit 70 RoadClass=2 DistToDsttn=2000, **plus** `naviSDRouteNotify {pathID=1793817553 links=7 m=1999 json=4639c}`, `NaviPathUserSelectStsNotify {pathID_Req=1793817553}`, `sdVehicleLocation {step=0 link=0 linkOffset=200}` |
| 20:40:18.146 | link+class | limit 110, DistToDsttn=1800, RoadClass=1, sdVehicleLocation link=1 |
| 20:40:30.100 | link+class | limit 70, 1600, RoadClass=2, link=2 |
| 20:40:42.166 | link+class | limit 110, 1400, RoadClass=1, link=3 |
| 20:40:55.2 | end | clearing frames (limit 0, camera 0, NavigationStatus=9); the route, path select and vehicle location frames are not part of the clear |

`fires={0=1664}`: all frames delivered after the first probe. Car readings (`parked test car:` prints only when the reading changes): before `sign=- sla=- offset=9 acc=2 cruise=- ica=1 noaGray=0`;
one change at 20:40:43.807 (`acc=1`, sign still `-`); after the same as at 20:40:43. The shadow lines at 20:40:44 and 20:41:19 agree.
**Verdict, round 2: the car followed none of the eight changes (class: 70, 110, 70, 110; link+class: 70, 110, 70, 110).** It never showed a sign at all (sign and sla `-` the whole test), so there was nothing to follow, neither with RoadClass alone nor with the route and car position.
The only reaction is acc 2 -> 1 at 20:40:43, 1.6 s after the last step (110, link=3) and 12 s before the end (the same acc=1 that went with the sign in runs 1, 2 and 5, but this time without a sign).
Whether the car displayed anything on the ADAS screen is not in the logs (the readings are the sign/ACC fids only).

**The freeze (owner: "the ADAS dropped out again").** Evidence: the logs contain **no** moment of freezing. After the test the shadow reads of the car stay normal (sign `-`, acc=1, ica=1, noaGray=0 at 20:40:44 and 20:41:19; no `no answer`), there are no gateway events after 20:39:14 (no `onServiceDisconnected`, `onBindingDied`, `stopService`, `re-startService`, `unbind` line), no ADAS live sends (route=false, waze=-), no crash/ANR/process-death line, no line from the ADAS display app, and the file stops at 20:41:32 (owner stop). So the time of the freeze is unknown: it happened some time after 20:40:55 (test end) or was already there during the test, and the app cannot see it.
Minute by minute: 20:37 car on, dev.18 binds and starts only the HUD service; 20:38 dev.19 installed (the old process is killed, the new one re-binds and re-starts the HUD service); 20:39:13 test starts, services 0xb000700070000/0xb820282020000/0xb002b002b0000/0xb002d002d0000 started for the first time in this boot (rc 0); 20:39:16-20:40:04 `class` variant, NavigationStatus 9 -> 8 -> 9; 20:40:04 navigation status stopped again; 20:40:06 a route of 7 links and the car on it are sent, link index moves 0 -> 3 until 20:40:42; 20:40:55 clear frames, services left running; 20:41:32 recording ended.
Guess, not evidence (most likely trigger): the **route frames of the `link+class` variant** (`naviSDRouteNotify` + `NaviPathUserSelectStsNotify` + `sdVehicleLocation`, pathID 1793817553) that the clear at the end does not retract: the car is left with a route and a vehicle position on it (link 3) with navigation status "stopped", and the ADAS view may hold that state until the multimedia restarts. Supporting facts: (a) every freeze report follows a parked test that sent a route/location (3.11 20:27 run 4 and 21:37 run 5 both had the `link` and `link+class` variants; today's run 6); (b) the drive-time sender (limits only, no route frames) ran for hours on dev.18 on 11-03 23:40-00:48 with ~370 sends and no freeze report; (c) dev.17 removed the service restarts and never stops the services, and the freeze happened again, so the restarts were not the (only) cause. Weaker alternatives: the first ever start of the four ADAS services (0xb000700070000 ...) by a non-factory client while the car's own ADAS was not running (but the drive-time sender does the same start with `rc=[0,0,0,0]` without freeze reports); the two `NavigationStatus` 9/8 toggles within 100 s; the route being built around the position the app had (the log shows no position and the code falls back to latitude 0 longitude 0 when the app has none: unknown which happened).
Not testable from these logs: whether the view froze during or after the test, and whether a multimedia restart or the process restart cleared it. Next step if the owner repeats it: run the `class` variant only (no route frames) and see whether the view freezes; and log the position used for the route (without printing it), `unbind` and the time the owner sees the freeze.

**Other facts in the new files:** `FidPush: subscribed=143 ok=123 failed=20` as before; `AutoBackup telegram rc=ok` (no Telegram failures); automation rules 2/7/8 ran at car on (Waze, Spotify at 20:37:37-42; a Waze start and a Spotify play); 0 hits for NAVVOICE / TextToSpeech; no bump offer except one `BUMP bump? pp=22.1 v=28 not offered: late` at 20:37:40 (trip-20261104-203735).

### 3.12 Missing trip on 2026-11-14 (warm-up, then ~1 h of driving not in the trip list)

Files (all 4.2.0-dev.22 (554), fetched 11-14 ~12:13 car time): trip-20261114-085840 / -094103 / -102110; logs_20261114_085843, _091843, _093846
(pid 16494), _094107, _100107 (pid 1634), _102135 (pid 31547), _110010, _112011, _114011 (pid 27017, to 12:00:11); fidrec zips for each part.
The night before: trip-20261113-225700 + logs_20261113_225709 (pid 4912). Nothing is missing from Telegram for the morning: every part from 08:58 to 12:00
was sent (`to telegram: sent`), the gaps between parts are times the head unit was off. The trip log of the 11:00 process is not sent yet (sent at its end).
Capture caveat: each process's first ~1-2 s is often not in the logcat part (the buffer is full of boot lines), so lines logged at process start
(`trip open:`, `driving session over a frozen energydata file (n/3)`, the start-up `Sync:` at 09:41 and 10:21) can be missing; the trip debug log (`trip-*.log`) does cover the start.

**Timeline (car time, odometer km / SoC % from TrackingService and TechPanel lines)**

| time | pid | event |
|---|---|---|
| 11-13 22:57:11 | 4912 | `driving session over a frozen energydata file (3/3)` -> `energydata marked DEAD for this device - native trip recording ON`; `TripRecorder trip open` (odo 35178.7, SoC 94) |
| 11-13 23:14 | 4912 | last line; car off. Overnight AC charging (session created at unplug: 89 -> 99 %) |
| 08:58:40 | 16494 | car on for the **warm-up**, plugged in (`gun=2 plugged=true`, `STILL_CHARGING`), powerState=3. Trip log: `TRIP open trip at restart: gap=35086s km=14.7 -> closed (gap over 5 min)` = last night's trip written at cold start (correct). `Sync: Без изменений` |
| 09:00:48-51 | 16494 | powerState 3 -> 2 (`push powerState -> evaluate`): first ignition edge of the day. 09:00:51.128 **`EnergyDataReader: dead-marked energydata changed on disk - healing back to passive`** |
| 09:00-09:38 | 16494 | standing, odo 35193.4, SoC 100 -> 99, powerState 2 |
| 09:38:41 | 16494 | unplugged: `SESSION_CREATED id=43 ... AC socStart=89 socEnd=99` |
| 09:40:50 | 16494 | last line (reverse camera up); process gone, no crash line |
| 09:41:03 | 1634 | new process (`reason: service start`, head unit restart). Trip log has **no** `open trip at restart` line |
| 09:50-10:19:57 | 1634 | **drive 1**: odo 35193.4 -> 35222.6 (29.2 km), SoC 99 -> 88 (`remain` 96.4 -> 86.4); TripTracker `flushPoints` ~1680 GPS points; no TripRecorder line |
| 10:19:57-10:21:10 | - | head unit off/on (stop, odo unchanged) |
| 10:21:10 | 31547 | new process; trip log again has **no** `open trip at restart` line |
| 10:21-10:37:18 | 31547 | **drive 2**: odo 35222.6 -> 35249.6 (27.0 km), SoC 87 -> 77 (`remain` 85.4 -> 75.0); ~900 GPS points; part ends 10:37:18 (car off) |
| 11:00:08 | 27017 | new process: `Widget session START (powerOn=true, mileageStart=35249.6, totalElecStart=9440.2)`, `marks: entry opened km=35249.6`; 11:00:10.737 **`Sync: .../files/vehicle_ec.db: open failed: ENOENT`** |
| 11:00-12:00:11 | 27017 | **drive 3** (still going at the end of the files): odo 35249.6 -> 35345.9, SoC 77 -> 42; ~3500 GPS points; no TripRecorder line; 11:38:56 the owner opened the app |

No FATAL / ANR / `has died` / DeadObject in any of these files. All process changes are head-unit restarts (the old pid's log just stops, the new one starts with `service start`).

**Root cause (evidence).** `TripRecorder.consume()` writes a trip only when it is *active*: `!energyDataReader.isAvailable() || deadDetector.isDead()`.
On this car `/storage/emulated/0/energydata/EC_database.db` exists (45056 B, constant size since 10-24) but does not record the drives: on 11-13 three driving
sessions (17:07, 19:14, 22:57) left its fingerprint unchanged, so it was marked dead and the 22:57 trip was recorded natively. `EnergyDataDeadDetector.evaluate()`
heals the verdict on **any** fingerprint change (mtime+size of db+wal). Between 23:14 and the 09:00:51 ignition edge the file was touched (the car was charging);
the detector healed, TripRecorder became passive, and from then on no trip was opened (proof: the 09:41 and 10:21 trip logs would show `open trip at restart ... continued`
if the previous process had an open trip; `reconcileColdStart()` logs that line whenever last_state holds one). In passive mode the only trip source is
`HistoryImporter` (energydata import). The only captured import attempt, 11:00:10, failed copying the DB to the app's private copy (`ENOENT` on
`Android/data/com.bydmate.app.waze/files/vehicle_ec.db`); the attempts at 09:41/10:21 are not in the capture. No `import odo` line (one per imported trip) exists in any of the 262 files,
so there is no evidence that an energydata import ever produced a trip on this car. Result: drives 1 and 2 (09:41-10:37, 56.2 km, SoC 99 -> 77) are not in the list, and drive 3 (from 11:00) will be missing too.
Not the cause: thresholds (56 km), a crash, the process being dead (the service ran and logged the whole drive), a DB write failure (no TripRecorder write was attempted), the cold-start reconciliation (it ran correctly at 08:58).

**Pattern (strong correlation, not proven):** the streak was reset (`1/3` again, or a heal) after charging sessions: 10-31 15:40 DC -> 16:10 1/3; 10-31 17:03-17:28 -> 11-01 1/3; 11-03 22:07 DC -> 22:14 1/3;
11-12 08:44 AC -> 20:37 1/3; 11-13 13:52 AC -> 17:07 1/3; 11-14 overnight AC -> heal 09:00. Exceptions: 11-03 19:08 DC -> 19:45 2/3 (no reset), 11-03 15:29 -> 17:52 reset with no charge seen.
The 10-24/25 dumps show the same file size 45056 B with the mtime moving (10-25 11:23, 13:54, 14:24). So after (some) charges the app goes passive and every drive is lost until three
frozen driving sessions (>= 1 km, >= 30 min apart) mark it dead again: the 11-11 18:15 heal -> 11-13 22:57 dead window (about 9 drives) is probably affected the same way (check the trip list for 11-11..11-13).

**Guess, not evidence:** the warm-up itself is not the cause; it only supplied the first ignition edge after the charge. Had the detector stayed dead, TripRecorder would have opened
a trip at 09:00:51 (powerState 2 during the warm-up) and resumed it across the 09:41 and 10:21 restarts (gaps < 5 min), closing it at the 11:00 cold start: one trip 09:00-10:37 with the 40-min warm-up merged in.
Why the 11:00 copy failed (ENOENT on the app's external files dir right after boot, or a race between the two `runSync()` calls at process start) is unknown; the error and stack lines of `HistoryImporter`/`EnergyDataReader` are not in the capture.

**Data to recover the trip (all on the head unit, none sent to Telegram):** `odometer_marks` prefs (one entry per process: first/last km and time; entries for pids 1634, 31547, 27017),
`trip_points` with `trip_id = 0` for 09:50-10:37 (unattached GPS points, thinned only after 7 days), `trip_minutes` (per-minute kWh and SoC), the last-session SoC bookmarks.
From the logs alone: drive 1 09:41:03-10:19:57, 35193.4 -> 35222.6 km, SoC 99 -> 88, ~10.0 kWh by `remain`; drive 2 10:21:10-10:37:18, 35222.6 -> 35249.6 km, SoC 87 -> 77, ~10.4 kWh.
Inserting trips with these start/end times lets `HistoryImporter.attachGpsPoints()` attach the route by itself (it matches `trip_id = 0` points by time). The trip can be recovered.

**Proposed fix (not implemented):**
1. Heal only on evidence of drives: on a fingerprint change, read the EnergyConsumption rows and heal only if a row with `trip > 0` ends inside a drive the app saw (odometer marks), not on any mtime/size change.
2. Safety net in passive mode: TripRecorder keeps a shadow open trip (persisted like the active one) even when passive; when it closes (or at the next cold start) it checks for an energydata row covering it,
   and inserts the native trip if none appears by the next successful sync (source `native_fallback`, dedup by time as `getSameTripByTime` already does).
3. Start the trip at the first odometer movement, not at powerState 2, so a warm-up is not merged into the drive.
4. `copyToLocal()`: create the external files dir (`mkdirs()`), fall back to `filesDir`, and log the import error with its tag.

**Proposed anomaly detector:** at every cold start (and at the power-off edge when seen) compare the odometer marks and last_state since the last recorded trip end with the trips table:
for each process entry with `lastKm - firstKm > 1 km`, and for each gap between entries where `firstKm(next) - lastKm(prev) > 1 km` (car driven while the app was not running),
sum the trip distances overlapping that window; if the uncovered distance is > 1 km or the SoC/totalElec fell by > 3 % without a trip, log `TRIP anomaly window=... odo=a->b soc=x->y covered=c km`,
insert a recovered trip (source `recovered`, from odometer marks, SoC/totalElec, trip_minutes; GPS points attach by time) and add a line to the Telegram power-off report. Today it would have fired at 10:21 (drive 1) and at 11:00 (drive 2).

## 4. Open questions the logs have not answered

0. What freezes the head unit's ADAS view (3.11 evening and 11-04 after run 6)? See 3.11: the route frames left behind by the parked test are the main suspect, unproven.
1. Does the car's SLA/ADAS display follow the live Waze limit at all while driving? Cases of following exist (5, 20, 90 once); the dev.16 round 2 (RoadClass 1/2) is pending, but the car's own sign
   usually wins; no test compared the car with the app on a stable stretch with the app sending and the car's own sign deliberately absent.
2. Is `acc=1` (or the ICA/ACC state) the condition under which the car takes the parked-test sign? Only runs 1, 2 and 5 had acc=1 afterwards. (22:14-22:34 drive: acc 2/3 and car sign stuck at 70 despite sends.)
   Run 5 only logged one `car:` line; 110 was sent with RoadClass 0 and never taken - does the car need RoadClass for 110?
3. Why does the car stay at 50 so often against Waze 90/110 (and show 5/10)? Is that the car's own map limit, or a stale value left by the app's earlier frames?
4. Audio test: which of the 8 variants was actually audible, and was Spotify ducked or paused? `played=true` does not say it. The owner's heard-result was not recorded.
   The notification variant `played=false` - is it blocked by the car's audio policy?
5. Navigation voice: no instrumented log at all. When does the feature run and what should be logged?
6. Bump prompter: three offers got `answer=none`; are the thresholds (pp ~22) right, and did the driver see the prompt? No bump was ever confirmed.
7. Lanes: 791 `unmatched` lane-view reads - which lane graphics are missing templates? A screenshot or the grid text would be needed per case.
8. Telegram: why `FileNotFoundException` on files the app itself just wrote (rotation race?) and why `HTTP:400` once?
9. 45 zips (duplicates of same-named .txt) were not indexed; the 2026-10-24/25 logs lack a version line. The parts between 2026-10-25 20:53 and 10-27 08:24
   and 11-01 (11:23-14:15) have no logs; unknown whether the car was off or files were lost.
10. Missing trip 11-14 (3.12): what writes EC_database.db on this car (charging, time sync, something else), and does it ever hold drive rows? An energydata diagnose dump from Settings
    (mtime, size, row count, newest row) right after a drive and right after a charge would answer it. Are the trips of 11-11 18:15 .. 11-13 22:57 in the list? Why did the 11:00 copy fail with ENOENT?
