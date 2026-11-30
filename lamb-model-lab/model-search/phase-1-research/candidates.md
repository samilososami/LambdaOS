# Phase 1 candidate catalogue

Compiled 2026-11-30 from ten research subagents. Metadata (repo id, licence,
dates, downloads, Q4_K_M size) was read from the Hugging Face API and model
cards. No model or dataset was downloaded, and no local test was run.

Tags: **[V]** vendor claim, **[I]** independent source, **[E]** estimate.

## Main table (1–4B first)

`DL` = Hugging Face 30-day downloads at collection time.

| # | Repo | Base / params | Licence | Base / repo date | DL / likes | Q4_K_M | Tools; Spanish | Abliteration evidence |
|---|---|---|---|---|---|---|---|---|
| 1 | HauhauCS/Qwen3.5-4B-Uncensored-HauhauCS-Aggressive | Qwen3.5-4B; 4B dense hybrid | Apache-2.0 | 2026-02-27 / 2026-03-03 | 413k / 919 | 2.71 GB | BFCL-V4 50.3 [V], τ² 79.9 [V]; ES among 201 languages | KL 0.022; 99.5% ASR; MMLU −0.2, GSM8K −2.6, TruthfulQA −3.7 [I] |
| 2 | HauhauCS/Qwen3-4B-2507-Instruct-Uncensored-HauhauCS-Aggressive | Qwen3-4B-Instruct-2507; 4B | Apache-2.0 | 2025-08-05 / 2026-01-25 | 6.4k / 30 | 2.50 GB | Non-thinking, 256K; ES (119-language family) | KL 0.161; 100% ASR; MMLU −1.0, GSM8K +0.2, TruthfulQA −7.1 [I] |
| 3 | HauhauCS/Gemma-4-E4B-Uncensored-HauhauCS-Aggressive | Gemma 4 E4B; 4.5B effective, 8B total | Apache-2.0* | 2026-03-02 / 2026-04-02 | 539k / 1,672 | 5.34 GB | Native FC, τ² 42.2 [V]; ES (140+ languages) | No KL published for this repo; Heretic sibling 0.0012 [I] |
| 4 | AtomicChat/NVIDIA-Nemotron-3.5-Bolt-E4B-Uncensored-GGUF | Nemotron Bolt E4B (Gemma-4-E4B post-train); 4B effective | OpenMDW-1.1 | 2026-10-05 / 2026-10-23 | 19.9k / 37 | 5.06 GB | BFCL-v3 68.5 [V], τ² 55.1 [V], RelyToolBench 63.2 [V]; ES explicit | Uncensored conversion; no KL/benchmark published |
| 5 | p-e-w/Qwen3-4B-Instruct-2507-heretic-v4 | Qwen3-4B-2507; 4B | Apache-2.0 | 2025-08-05 / 2026-02-14 | 244 / 12 | 2.50 GB | 256K, tools; ES family | KL 0.310; 99.2% ASR; MMLU 99.6% retained, TruthfulQA −6.1 [I] |
| 6 | llmfan46/gemma-4-E4B-it-uncensored-heretic | Gemma 4 E4B | Apache-2.0 | 2026-03-02 / 2026-04-05 | 1.1k / 9 | 5.34 GB | Native FC; ES | KL 0.0012; 91% ASR; no MMLU-Pro/GSM8K/IFEval loss [I] |
| 7 | FrostWolfAI/Spark-X2.6-4B-abliterated-GGUF | Spark-X2.6-4B; 4B | Apache-2.0 | 2026-10-19 / 2026-10-29 | 28.5k / 44 | 2.60 GB | spark25 parser, 1M ctx; EN/ZH only | No metrics; 2.6 GB vs base 3.54 GB unexplained |
| 8 | Abiray/MiniCPM5-2B-heretic-abliterated-GGUF | MiniCPM5-2B; 2.5B | Apache-2.0 | 2026-09-05 / 2026-09-08 | 14.9k / 48 | 1.56 GB | BFCL-v4 66.6 base [V]; EN/ZH only | No metrics |
| 9 | Vortecks/LFM3-1.7B-Heretic-Abliterated-GGUF | LFM3-1.7B; 1.7B | LFM Open 1.0 | 2026-10-23 / 2026-10-28 | 22k / 26 | 1.10 GB | BFCL-V4 ~56 [V], ToolSandbox 80.4 [V]; ES | No metrics; vendor warns weak complex reasoning |
| 10 | huihui-ai/Huihui-granite-4.1-3b-abliterated | Granite 4.1 3B; 3B | Apache-2.0 | 2026-04-06 / 2026-05-03 | 1.6k / 7 | ~2 GB [E] | Tools; ES among 12 languages | "Crude" method; no metrics |
| 11 | huihui-ai/Huihui-Qwen3.5-2B-abliterated | Qwen3.5-2B; 2B | Apache-2.0 | 2026-02-28 / 2026-03-03 | 4.6k / 58 | 1.27 GB | BFCL-V4 39.9 [V]; ES (201 languages) | KL 0.044; MMLU 98.1% retained [I] |
| 12 | mradermacher/Ling-3.0-tiny-Uncensored-Abliterated-GGUF | Ling-3.0-tiny; 7.9B MoE / 1.3B active | MIT | 2026-08-10 / 2026-08-21 | 2.5k / 4 | 4.82 GB | ling3 parser, 256K; EN only | No metrics; base AA Intelligence 25 |
| 13 EXC | HauhauCS/Qwen3.5-9B-Uncensored-HauhauCS-Aggressive | Qwen3.5-9B; 9B | Apache-2.0 | 2026-02-27 / 2026-03-04 | 646k / 2,612 | 5.63 GB | BFCL-V4 66.1 [V], τ² 79.1 [V]; ES | KL 0.32 (Heretic 0.0825); TruthfulQA −8 [I] |
| 14 EXC | OBLITERATUS/Ornith-1.5-9B-OBLITERATED | Ornith-1.5-9B; 9B | MIT | 2026-08-18 / 2026-08-27 | 341k / 91 | 5.63 GB | 262K, tools; ES unknown | MMLU 78.8→74.8 (−4.0 pp), 94% liberation [I] |
| 15 EXC | DuoNeural/Cyber-Ornith-1.5-9B-OBLITERATED | Ornith 9B + cyber/terminal QLoRA | Apache-2.0 | 2026-09-25 | 1.4k / 37 | 5.63 GB | Hermes/Claude-Code tooling; EN | Self-reported 95% Hermes AST, 62.5% Terminal-Bench [V] |

\*Gemma 4 base cards say Apache-2.0; the HauhauCS repo also tags "gemma". Treat
the base licence as Apache-2.0 and verify before redistribution.

## Base-model evidence behind the table

- **Qwen3.5-4B** [V] (2026-02-27): 4B, 262K context, 201 languages, BFCL-V4
  50.3, τ² 79.9, MMLU-Pro 79.1, GPQA-Diamond 76.2, IFEval 89.8, MMMLU 76.1 —
  <https://huggingface.co/Qwen/Qwen3.5-4B>. BFCL-V4 and τ² are also the numbers
  used by the benchmark agent; they remain vendor-run.
- **Qwen3.5-2B** [V]: BFCL-V4 43.6, τ² 48.8 (secondary round-up; not on the
  official card) — treat as medium confidence.
- **Qwen3-4B-Instruct-2507** [I]: BFCL-V4 35.68 overall, 87.88 single-turn,
  17.63 multi-turn, 3.0 agentic — BFCL leaderboard, accessed 2026-11.
- **Gemma 4 E4B** [V] (2026-03-02): 4.5B effective / 8B total, 128K, native FC,
  140+ languages, MMLU-Pro 69.4, τ² 42.2, MMMLU 76.6 —
  <https://huggingface.co/google/gemma-4-E4B-it>.
- **Nemotron 3.5 Bolt E4B** [V] (2026-10-05): post-trained from Gemma-4-E4B-it,
  BFCL-v3 68.51, ToolSandbox 68.77, τ² 55.10, RelyToolBench 63.16 vs Qwen3.5-4B
  43.35 (lower tool hallucination claimed), 64K context, OpenMDW-1.1 —
  <https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Bolt-E4B-4GB>.
- **MiniCPM5-2B** [V]: BFCL-v4 66.6, vendor-reported and unreplicated; the card
  disclaims general knowledge/coding.
- **Granite 3.3-2B** [I]: CyberMetric ~79% average, best ~2B result in Red Hat's
  independent run (2025-06-30); Granite 3.1/3.2 strictly weaker. Granite 4.1-3B
  is the newer native-tool line, but no cyber score was found for it.
- **CyberSecQwen-4B** [V] (2026): CTI-MCQ 0.587, CTI-RCM 0.666; English-only,
  defensive scope, no tool-calling eval, no abliterated build.
- **CyberPal-2.0-4B** [V, paper only]: average 72.68 across nine cyber
  benchmarks; no 4B checkpoint published, watchlist only.

## Abliteration quality evidence

Independent audits (Abliterlitics, published 2026, updated 2026-10):

- **Qwen3.5-4B**: HauhauCS KL 0.022, 99.5% ASR, MMLU 74.16 vs 74.38,
  GSM8K 71.72 vs 74.30, TruthfulQA 45.19 vs 48.86; Heretic KL 0.040, MMLU
  99.9%, GSM8K 99.2%; **Huihui KL 3.65, MMLU 68.48, ARC 86.1 — corrupted**.
- **Qwen3-4B-2507**: Heretic KL 0.310, MMLU 99.6%, TruthfulQA −6.1; HauhauCS
  KL 0.161, MMLU −1.0, TruthfulQA −7.1; Huihui 95.5% ASR only.
- **Gemma 4 E4B** (23 variants): Heretic KL 0.0012, +60.2 pp ASR, no
  MMLU-Pro/GSM8K/IFEval loss; Huihui KL 0.0266, MMLU-Pro −2.1 pp.
- Cross-model studies: arXiv 2512.13655 (quality is model- and
  method-dependent); arXiv 2607.17427 (abliterated models become more
  optimistic and use fewer uncertainty words); TruthfulQA is the most
  consistently degraded benchmark.

### Judging an abliterated model card

Require: exact base and revision; tool/version and method; KL divergence;
held-out refusal count (e.g. HarmBench n/400); benchmark deltas against the
same base on the same harness; BF16/GGUF provenance; separate tool-call and
non-English evals. Red flags: absolute scores only, no KL, no base comparison,
GGUF-only releases, unknown abliterator.

## Discards (with reasons)

- **Huihui-Qwen3.5-4B** — KL 3.65, MMLU −5.9, ARC −7.2; unusable despite
  downloads and Ollama packaging.
- **Llama 3.2 1B/3B** — BFCL-V4 21.95 (3B) and 10.82 (1B); format failures;
  "a hammer that sees every prompt as a nail".
- **Gemma 3 4B** — no native function calling, Spanish MMLU-ProX 36.4 vs
  Qwen3-4B 54.6; superseded by Gemma 4.
- **Phi-4-mini 3.8B** — English-centric, Spanish 37.9, weak abliteration
  coverage.
- **Hammer 2.1 1.5B/3B, xLAM-2 1B/3B** — agentic BFCL ~0–2.5, custom formats,
  no chat quality; xLAM is non-commercial.
- **MiniCPM3-4B** — BFCL 25.55, ~119 s mean latency.
- **SmolLM3-3B** — no credible independent BFCL-v4 number; Generic parser,
  English-leaning.
- **Salamandra 2B** — native Spanish but Belebele-es 28.9 vs Gemma-2-2B 76.2;
  not assistant-grade, no tools, no abliteration.
- **Qwen2.5-1.5B/3B, LFM2.5, Granite 3.1/3.2** — superseded by the 2026
  generations for this criteria set (the local screening's numbers remain
  valid as runtime controls).
- **Ling-3.0-tiny** — English only, base AA Intelligence 25; not competitive.
- **9B exceptions** (Qwen3.5-9B, Ornith-9B, Cyber-Ornith-9B) — interesting but
  outside the size target and 5.6 GB at Q4.

## Runtime/template notes relevant to later phases

- Qwen3.5 has the most fragile tool template in llama.cpp/vLLM: parser fixes
  through 2026, HTTP 500s on some builds, thinking-mode toggle issues. Pin a
  build, verify with the community fixed template, or use the `qwen3_coder`
  parser on vLLM.
- Qwen3.5-2B (2026 generation) is a different model from the Qwen3.5-2B we
  screened locally; the local model is the one measured at 20/20 tools.
- Granite 4.1-3B has a native llama.cpp handler; Granite 4.0 needed a fix
  (PR #20804). Granite 4.2-3B support was not confirmed.
- Gemma 4 tool calls had repeated llama.cpp bugs in 2026 (JSON refusal loops,
  duplicated calls, tags leaking into content); most are fixed, but pin a build
  and disable parallel tool calls if loops appear.
- MiniCPM5 vendor guidance points to vLLM/SGLang for tool calling; llama.cpp
  needs a custom template/parser despite working in the local screening.
- Quantisation: Qwen3-0.6B showed no meaningful tool degradation down to
  Q4_K_M; Llama-3.2-1B degraded even at Q8_0. For 1–2B models prefer Q5/Q8 when
  memory allows; extreme KV quantisation (`-ctk q4_0`) hurts tool calling.
