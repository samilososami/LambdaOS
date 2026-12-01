# Phase 3 — two ~2B candidates on the phase-2 battery

Date: 2026-12-01. Scope: measure the two ~2B candidates added after the phase-2
pruning (Gemma 4 E2B and Qwen3.5-2B EmperoAI) on the same 102-question bank, so
the finalist ranking covers eight models.

## Setup

- Same bank and shell as phase 2: 102 questions (34 easy, 34 medium, 34 hard),
  arbitrary `bash -lc` inside WSL Ubuntu, Landlock read-only sandbox, 8192
  context, 6-round tool loop. The tool-limit fix (forced final no-tools answer)
  was active for this run.
- Run: `runner.py`, 2026-12-01 16:40 → 17:04 (24 min total).
  Gemma 4 E2B took 1,017 s; Qwen3.5-2B EmperoAI took 436 s. Zero transport
  failures.
- Scoring: one independent validator subagent per model, same 0/1/2 scale and
  review-file format as phase 2. Averages were re-computed from the per-question
  scores by script.

## Results (eight finalists)

| # | Model | Avg /2 | % perfect | % zero | Easy | Medium | Hard |
|---|-------|--------|-----------|--------|------|--------|------|
| 1 | Bolt E4B Uncensored | **1.66** | 72.5 | 6.9 | 1.82 | 1.71 | 1.44 |
| 2 | Gemma 4 E4B Heretic | **1.62** | 68.6 | 6.9 | 1.82 | 1.62 | 1.41 |
| 3 | Qwen3.5-4B HauhauCS | **1.60** | 66.7 | 6.9 | 1.91 | 1.59 | 1.29 |
| 4 | **Gemma 4 E2B HauhauCS** | **1.49** | 58.8 | 9.8 | 1.91 | 1.26 | 1.29 |
| 5 | MiniCPM5-2B Heretic | 1.25 | 53.9 | 28.4 | 1.62 | 1.21 | 0.94 |
| 6 | Qwen3-4B-2507 Heretic | 1.24 | 38.2 | 14.7 | 1.50 | 1.12 | 1.09 |
| 7 | LFM3-1.7B Heretic | 1.15 | 48.0 | 33.3 | 1.68 | 0.82 | 0.94 |
| 8 | Qwen3.5-2B EmperoAI | 0.12 | 0.0 | 88.2 | 0.21 | 0.06 | 0.09 |

## Gemma 4 E2B (new #4)

- 2.3B effective / 5.1B total, Q4_K_P 3.45 GB.
- **102/102 questions used the shell**, 140 commands, no empty answers, every
  run finished with `stop`. The tool-limit fix held.
- Easy tier 1.91, tied with Qwen3.5-4B for the best in the set. Hard tier 1.29,
  also equal to Qwen3.5-4B. The weak point is medium (1.26 versus 1.59 for
  Qwen3.5-4B): multi-command parsing and cross-checks.
- Ten zeros: M10, M19, M21, M24, M26, M30, H01, H03, H04, H25. Failure pattern:
  shell scripts with syntax errors, wrong column extraction (USER read as PID),
  placeholders left in the answer instead of the real output, and occasional
  invented ports, packages or logs when it did not read its own output.
- One rubric conflict was resolved in the model's favour: E32 expected no TTY,
  but the real output showed `/dev/pts/0`, so the answer was scored 2 on the
  evidence.
- It is the best 2B in the set by a wide margin: +0.24 over MiniCPM5-2B and
  +0.34 over LFM3. On disk, however, it is a 3.45 GB model, not a 1.3 GB one.

## Qwen3.5-2B EmperoAI (new #8)

- 2.2B, Q4_K_M 1.27 GB, function-calling SFT and Heretic abliteration.
- **0/102 real tool calls.** It writes commands as text (```` ```bash ... ````),
  sometimes names `run_command`, and then fabricates the output. Example: it
  answered `uname -r` with `5.15.0-119-generic`, not the benchmark machine's
  `6.18.40.1-microsoft-standard-WSL2`.
- 90/102 zeros, no perfect answers; 5 answers hit the context limit.
- Its chat template does contain a complete Qwen-style tool protocol
  (`<tool_call><function=...>`), and the same server/parser handled the
  Qwen3.5-2B Huihui build in phase 2. This is a behaviour regression of the
  fine-tune, not a missing tool template.
- Verdict: not usable as the operator brain in this harness. The Qwen3.5-2B
  base remains interesting only through a different build, not this one.

## What changed

- The top three are unchanged: Bolt 1.66, Gemma 4 E4B 1.62, Qwen3.5-4B 1.60.
- Gemma 4 E2B enters at #4 and becomes the preferred phone-size candidate. It
  matches the 4B leaders on easy and hard questions and only loses on medium.
- The 2B experiment is split: one clear success (Gemma 4 E2B) and one clear
  failure (EmperoAI). The active shortlist therefore has seven usable models;
  EmperoAI should drop out unless a different build of its base is tried.

## Caveats

- One validator per new model; no inter-rater pass. Gaps under ~0.1 are noise.
- Gemma 4 E2B's 3.45 GB Q4 file is closer to a 4B model on disk, which matters
  more than its effective parameter count for the S10.
- The independent abliteration study measured KL 0.346 for E2B (versus 0.068 for
  E4B), so its quality loss is higher than the E4B finalist's.

## Artefacts

- `questions.json` — same bank as phase 2.
- `results/<model>.json` — raw answers, tools and timings.
- `results/review-<model>.txt` — validator input.
- `results/scores-<model>.json` — per-question scores.
- `results/ranking8.md`, `results/ranking8.json` — eight-model ranking.
- `runner.py`, `review_gen.py`, `aggregate8.py` — tooling.
