# BYDMate agent team

Subagent definitions for Claude Code. The orchestrator (the main session) starts a role by
name (`subagent_type: <name>`); each role gets its own model, effort and tools from the
frontmatter of its file. Specs and reports live outside the repo, in `D:\BYD\specs\`.

| Role | Model / effort | Tools | Job |
|---|---|---|---|
| `byd-researcher` | fable / high | Read, Grep, Glob, Bash, WebFetch, WebSearch, Write (report only) | BYD / DiLink / ADAS / FID / SOME/IP / Waze research; adb read-only |
| `architect` | fable / high | Read, Grep, Glob, Bash, Write | Writes a spec from KNOWLEDGE.md and Sidegraph decisions; splits it into portions |
| `implementer` | sonnet / medium | all | Executes a spec: worktree, code, unit tests, PR with an issue |
| `tester` | sonnet / medium | all | WSL tests, emulator, preflight, a reproducing test per bug; gives the "ready to push" verdict |
| `reviewer` | fable / medium | Read, Grep, Glob, Bash | Independent review of a diff against its spec, findings with severity |
| `releaser` | sonnet / medium | all | Version, release notes, develop/main PRs, release and APK checks |
| `librarian` | haiku | Read, Grep, Glob, Bash, Edit, Write | Updates KNOWLEDGE.md after research; CI monitoring; TG log archive |

## Orchestrator chain

```
byd-researcher -> architect -> implementer -> tester -> reviewer -> releaser
                     \-> librarian (after every research report)
```

- The reviewer gets the spec and the diff only, never the implementer's or tester's conclusions.
- Tests on the car are the owner's: agents prepare the steps, the owner runs them.

## Shared rules (every role; the critical ones are repeated in each file)

1. **Car:** any write to the car or ADAS (adb `settings put`, `am`, `service call`, SOME/IP,
   parked tests) only with a separate explicit permission from the owner, obtained by the
   orchestrator in chat. Reading (`logcat`, `dumpsys`, `getprop`) is fine.
2. **Git/GitHub:** `gh` always with `--repo Udbv/BYDMate` (otherwise it goes to the upstream).
   Every PR has an issue in the fork (`Closes #N`). No force-push, no rebase, no
   `git push --tags`. Never `--admin` without the owner's permission. develop -> main is a
   merge commit, not a squash.
3. **Push gate:** nothing is pushed until `scripts/preflight.sh` says `verdict: ready to push`.
   Do not rerun preflight on unchanged code (only version, notes or docs changed).
4. **Tests:** WSL Ubuntu-26.04, your own `~/bydmate-<x>` directory and your own TMPDIR; never
   build in `/mnt/d`. Test failures are usually real bugs. Never run `./gradlew --stop` while
   another agent is building.
5. **Waiting:** no loops that wait only for a success line. Background jobs report through a
   completion notification, or have a time limit and check for failure.
6. **Privacy:** never print the Telegram bot token (from the local `.env`), GPS coordinates,
   home address or top speeds in public docs. Never change the donation wallet address.
7. **Commits:** no model identifiers except the line
   `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`; a PR body ends with
   `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.
8. **Specs/reports:** `D:\BYD\specs\<topic>.md` / `<topic>-report.md`; read `KNOWLEDGE.md`
   before writing a spec.
9. **Public repo:** no secrets, chat IDs or addresses in these files or anything committed.

Reports to the orchestrator are written in Ukrainian, short and to the point.
