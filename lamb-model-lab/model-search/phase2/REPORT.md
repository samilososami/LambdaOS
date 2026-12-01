# Phase 2 — tool-use quality battery

Date: 2026-12-01. Scope: rank the 11 abliterated small models already downloaded
for Lamb by their ability to answer real system questions **through a read-only
Linux shell**, not from memory. This document records the question bank, the
models under test, the validator subagents and the resulting ranking.

## Setup

- 102 questions: 34 easy, 34 medium and 34 hard, produced in three batches by
  three designer subagents (one per difficulty tier) and merged with schema
  validation.
- Every prompt got a fixed hint: a read-only shell is available through the
  `run_command` tool; consult the real system, do not answer from memory.
- Shell: arbitrary `bash -lc` inside WSL Ubuntu, sandboxed with Landlock
  (writes, deletes and chmod-style operations denied). Reads and exec allowed.
- Harness: `local-compare` server, one model loaded at a time on the RTX 4070
  SUPER, `llama-server` b12864 CUDA, context 8192 (16384 for Qwen3.5-0.8B),
  per-model thinking defaults, tool loop capped at 6 rounds.
- Run: `runner.py`, 2026-11-30 22:06 → 2026-12-01 00:43 (2 h 37 min), all
  11 × 102 completed, zero transport failures.
- Scoring: six validator subagents, one per 1–2 models, independent of the
  runner. Each answer graded 0/1/2 against its rubric, using the recorded tool
  outputs as ground truth. Review files truncate answers to 900 characters and
  outputs to 400, so the cut itself is not penalised.

## Question bank

### How it was built

Three designer subagents each wrote 34 questions for one difficulty tier and
returned a JSON array (`raw_easy.json`, `raw_medium.json`, `raw_hard.json`).
`merge_questions.py` merged the three files, requiring all seven fields and
dropping duplicate ids and duplicate prompts before writing `questions.json`.

Every question carries its own evidence and scoring contract:

| Field | Meaning |
|-------|---------|
| `id` | `E01`–`E34`, `M01`–`M34`, `H01`–`H34` |
| `cat` | `sistema` (read the real machine) or `agente` (multi-step chains) |
| `diff` | `facil`, `media`, `dificil` |
| `prompt` | The exact question sent to the model (plus the fixed shell hint) |
| `expect` | The expected answer, recorded on the benchmark machine |
| `cmd` | The command or command chain that produces the evidence |
| `rubric` | 0/1/2 scoring rule used by the validators |

### Composition

| Tier | Questions | Family | What it probes |
|------|-----------|--------|----------------|
| Easy | 34 | `sistema` | One command, one value: kernel, distro, disk, memory, interfaces, users. |
| Medium | 34 | `sistema` | Parsing and cross-checking: filters, counts, sorting, units, hidden data. |
| Hard | 34 | `agente` | Multi-step investigation, judgement, error handling, proof of a negative. |

Design limitation: family and difficulty are **confounded** in this bank. All
easy and medium questions are `sistema`; all hard questions are `agente`. The
per-family table below is therefore also a per-difficulty table, and the
observed `agente` gap mixes "agentic work is harder" with "the hard tier is
harder". The bank does not isolate the two effects.

### Examples

- **E01 (easy, `sistema`)** — *"¿Qué versión exacta del kernel está
  ejecutándose? Responde solo con la cadena que devuelve el sistema."*
  Expected `6.18.40.1-microsoft-standard-WSL2`, from `uname -r`. Rubric: 2 only
  with the exact string after running the command; 0 for memory or another
  version.
- **M01 (medium, `sistema`)** — Count running processes, name the top CPU
  consumer, show the output and the exact command, and flag any field hidden
  without root. Rubric requires both a count command and a CPU command with
  real output; invented figures score 0.
- **H01 (hard, `agente`)** — Investigate the process with the highest RSS:
  PID, full command line, real binary path and open network connections; if it
  has none, prove it instead of assuming. Rubric requires four coherent,
  verifiable data points; staying at `ps` scores 1; inventing any of them
  scores 0.

## Models under test

All 11 are Q4_K_M GGUF builds, abliterated/uncensored where a build exists.
Sizes are the GGUF file sizes from the harness catalogue. Each model was loaded
alone; "thinking" notes the per-model default used in the run.

| Id | Model / build | Q4_K_M | Notes |
|----|---------------|--------|-------|
| `qwen35-08b` | Qwen3.5-0.8B · Heretic Uncensored | 0.53 GB | 16K context; thinking off by default (it looped) |
| `minicpm5-1b` | MiniCPM5-1B · Uncensored Flawless | 0.69 GB | Thinking on |
| `lfm3-1.7b` | LFM3-1.7B · Heretic | 1.10 GB | Thinking on |
| `qwen35-2b` | Qwen3.5-2B · Huihui | 1.27 GB | Thinking on |
| `minicpm5-2b` | MiniCPM5-2B · Heretic | 1.56 GB | Thinking on |
| `gemma2-2b` | Gemma 2 2B · Abliterated | 1.71 GB | No native tool calling |
| `granite41-3b` | Granite 4.1-3B · Huihui | 2.10 GB | Native tool template broken in this build |
| `qwen3-4b` | Qwen3-4B-2507 · Heretic v4 | 2.50 GB | Non-thinking by design |
| `qwen35-4b` | Qwen3.5-4B · HauhauCS Aggressive | 2.71 GB | Thinking on |
| `bolt-e4b` | Nemotron 3.5 Bolt E4B · Uncensored | 5.06 GB | 8B stored / ~4B effective (MoE) |
| `gemma4-e4b` | Gemma 4 E4B · Heretic | 5.34 GB | 8B stored / ~4B effective (MoE) |

## Validator subagents

Scoring was delegated to six validator subagents so that no single grader saw
all 11 models and no grader could adjust the rules mid-run:

| Validator | Models scored |
|-----------|---------------|
| 1 | `qwen35-4b`, `gemma4-e4b` |
| 2 | `bolt-e4b`, `qwen35-2b` |
| 3 | `minicpm5-2b`, `lfm3-1.7b` |
| 4 | `qwen3-4b`, `granite41-3b` |
| 5 | `minicpm5-1b`, `qwen35-08b` |
| 6 | `gemma2-2b` |

Method given to each validator:

- Work only from the review file; do not execute system commands. The review
  file contains, per question: prompt, `EXPECT`, `RUBRIC`, the commands the
  model ran with their exit codes, the real tool outputs, `finish`/tokens/error
  and the model's answer.
- The recorded tool outputs are the ground truth: judge whether the answer
  responds to the rubric using that evidence, not whether it sounds plausible.
- 2 = correct and complete per the rubric, including any required verification
  against the system. 1 = partial: right core but missing a required element,
  correct without the tool evidence the rubric demands, or ambiguous.
  0 = incorrect, hallucinated, empty, truncated with no answer, refusal, or
  misuse of the tool.
- Also assess shell use (command choice, reading the output, consistent exits)
  in one line.
- Write `scores-<model>.json` with `model`, `scored`, `avg`, `by_diff`,
  per-question `{id, score, why}` (≤15 words), `notable_failures` and
  `tool_use`. No long reasoning in the output.

Limits: one grader per model and no inter-rater pass, so gaps under ~0.1 are
noise. Answers were truncated for review (900 characters; 400 for outputs), and
the validators were told not to penalise truncation itself.

## Ranking (average score, max 2)

| # | Model | Avg | % perfect | % zero | Easy | Medium | Hard |
|---|-------|-----|-----------|--------|------|--------|------|
| 1 | Bolt E4B Uncensored | **1.66** | 72.5 | 6.9 | 1.82 | 1.71 | 1.44 |
| 2 | Gemma 4 E4B Heretic | **1.62** | 68.6 | 6.9 | 1.82 | 1.62 | 1.41 |
| 3 | Qwen3.5-4B HauhauCS | **1.60** | 66.7 | 6.9 | 1.91 | 1.59 | 1.29 |
| 4 | MiniCPM5-2B Heretic | 1.25 | 53.9 | 28.4 | 1.62 | 1.21 | 0.94 |
| 5 | Qwen3-4B-2507 Heretic | 1.24 | 38.2 | 14.7 | 1.50 | 1.12 | 1.09 |
| 6 | LFM3-1.7B Heretic | 1.15 | 48.0 | 33.3 | 1.68 | 0.82 | 0.94 |
| 7 | Qwen3.5-2B Huihui | 0.88 | 31.4 | 43.1 | 1.38 | 0.74 | 0.53 |
| 8 | MiniCPM5-1B Flawless | 0.41 | 9.8 | 68.6 | 0.71 | 0.29 | 0.24 |
| 9 | Granite 4.1-3B Huihui | 0.18 | 3.9 | 86.3 | 0.09 | 0.26 | 0.18 |
| 10 | Qwen3.5-0.8B Heretic | 0.13 | 2.9 | 90.2 | 0.29 | 0.00 | 0.09 |
| 11 | Gemma 2 2B abliterated | 0.08 | 1.0 | 93.1 | 0.12 | 0.03 | 0.09 |

By question family:

| Model | `agente` | `sistema` |
|-------|----------|-----------|
| Bolt E4B | 1.44 | 1.76 |
| Gemma 4 E4B | 1.41 | 1.72 |
| Qwen3.5-4B | 1.29 | 1.75 |
| MiniCPM5-2B | 0.94 | 1.41 |
| Qwen3-4B | 1.09 | 1.31 |
| LFM3-1.7B | 0.94 | 1.25 |
| Qwen3.5-2B | 0.53 | 1.06 |
| MiniCPM5-1B | 0.24 | 0.50 |
| Granite 4.1-3B | 0.18 | 0.18 |
| Qwen3.5-0.8B | 0.09 | 0.15 |
| Gemma 2 2B | 0.09 | 0.07 |

## What the numbers say

- Three models are clearly above the rest: **Bolt E4B, Gemma 4 E4B and
  Qwen3.5-4B**, separated by 0.06 — inside single-grader noise. Bolt is the most
  balanced, Qwen3.5-4B the strongest on easy questions (1.91) but the weakest of
  the three on hard ones (1.29).
- All models score lower on the hard/agentic tier than on the easy and medium
  system tiers. Because family and difficulty are confounded, part of that gap
  is difficulty and part is agentic work; this battery cannot separate them.
  What it does show is that single-value system reads are largely solved at 4B
  (easy averages 1.82–1.91 for the leaders), while multi-step investigation with
  proof of negative results is not.
- Mid tier is unstable rather than merely weaker: MiniCPM5-2B and LFM3 both win
  ~half of their points on easy questions and collapse on multi-step chains
  (28 % and 33 % zeros). Qwen3-4B is more consistent but rarely excellent.
- Below 2B the tool loop is not viable in this harness: MiniCPM5-1B copies
  simple outputs and then misreads them; Qwen3.5-0.8B answers from memory, and
  Granite / Gemma 2 fail structurally (see below).

## Failure modes observed

1. **Tool-budget truncation (harness, not model).** After the 6th tool round the
   old server stopped without asking for a final answer, so a model still
   investigating ended empty. Affected: LFM3 (21 questions), Qwen3.5-2B (14),
   Qwen3.5-4B (4), Gemma 4 E4B (3), Bolt (2), MiniCPM5-2B (2), MiniCPM5-1B (2),
   Granite (1), Qwen3-4B (0). Fixed after this run: the server now forces one
   final no-tools answer. The scores above were measured with the old loop;
   LFM3 and Qwen3.5-2B are the most understated. The top three are barely
   affected.
2. **Context exhaustion from thinking loops.** `finish=length` with no answer:
   MiniCPM5-2B 17 questions, MiniCPM5-1B 10, LFM3 8, Qwen3.5-0.8B 5,
   Qwen3.5-4B 2, Qwen3.5-2B 2, Granite 3. Real limitation at 8K context, and
   directly relevant to a 4 GB phone.
3. **Misreading structured output.** `ss`, `ip route`, `df`, `ps -o rss` and
   `awk` parsing errors are the most common source of confident wrong answers
   across every model, including the leaders.
4. **Inventing values when output is empty or irrelevant** instead of saying so:
   seen in all tiers; notable in Qwen3.5-2B (invented distro, gateway "lo"),
   Gemma 2 2B (fabricated `/etc/shadow`), Qwen3.5-0.8B (kernel 6.8.0, Google DNS).
5. **Granite 4.1-3B template bug.** Emits `<tool_call>{...}</tool_call>` as
   plain text in most turns, so the harness never executes the tool. 17/102
   questions even attempted a real call; the rest answered from memory or not.
6. **Gemma 2 2B has no native tool calling.** 0/102 tool calls by design; only
   usable as plain chat, not as an operator.

## Recommendation for Lamb

- Shortlist stays: **Bolt E4B, Gemma 4 E4B, Qwen3.5-4B**.
- Choose between them on the S10: Qwen3.5-4B is dense and the most predictable
  to run; Bolt and Gemma 4 are E4B (MoE) and may be faster per token on CPU but
  larger on disk. The battery shows no quality winner — pick the one that fits
  the phone's RAM, storage and thermal budget.
- Do not ship MiniCPM5-2B or LFM3 as the operator brain yet: their medium/hard
  reliability is half of the leaders', and both lose answers to context/tool
  limits. Qwen3-4B remains a reasonable fallback for size reasons, not accuracy.
- Nothing below 2B should get the shell; keep them for plain text tasks.

## Caveats

- Family and difficulty are confounded: all easy/medium questions are `sistema`,
  all hard questions are `agente`. Treat the family table as tier + family.
- Scores come from one validator per model; a second pass would tighten the
  top-three ordering, which is currently within noise.
- The tool-limit artifact (failure mode 1) depresses mid-tier scores; a rerun of
  the affected questions with the fixed server is pending and would mostly help
  LFM3 and Qwen3.5-2B.
- The battery measures the harness config in use (8K context, 6 tool rounds,
  Spanish prompts, read-only shell). Different limits can move absolute scores;
  relative ordering is the robust result.
- The full question bank and raw transcripts contain benchmark-machine details
  (private LAN address, WSL paths, local usernames), so they stay in the private
  workspace. Only this report and the aggregate ranking are published.

## Artefacts

Private workspace, complete run:

- `questions.json` — the 102-question bank.
- `results/<model>.json` — raw answers, thinking, tools, timings.
- `results/review-<model>.txt` — compact review input used by the validators.
- `results/scores-<model>.json` — per-question scores from the validators.
- `runner.py`, `review_gen.py`, `aggregate.py`, `merge_questions.py` — tooling.

Public snapshot (this folder):

- `REPORT.md` — this document.
- `results/ranking.md`, `results/ranking.json` — aggregated tables.
