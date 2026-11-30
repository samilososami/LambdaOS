# Phase 1 — Research (2026-11-30)

## Scope

Web research only: no model downloads, no local benchmarks, no device tests and
no weights. The goal is a quality-first shortlist of abliterated base models for
Lamb, judged on paper and community evidence before any deployment work.

Target criteria, in order:

1. answer quality;
2. solid Linux and cybersecurity knowledge;
3. reliable tool/function calling;
4. an abliterated/uncensored build exists;
5. good Spanish and English;
6. bonus: low hallucination.

Preferred size 1B–4B; larger exceptions are flagged but not assumed deployable.
The S10's 8 GB is deliberately ignored for ranking and only used for fit notes.

## Method

Ten subagents ran in parallel on 2026-11-30, each with a written brief. They
were instructed to use web sources only, to date every claim, to separate
sourced facts from inference, and to return sources. Their briefs:

| # | Agent | Mandate |
|---|-------|---------|
| 1 | Hugging Face catalogue sweep | Enumerate abliterated 1–4B repos: licence, dates, downloads, GGUF sizes, templates, Spanish support, quality evidence. |
| 2 | Community forums | Reddit (r/LocalLLaMA, r/LocalLLM, r/ollama), Hacker News and issue threads: hands-on quality, tools, Spanish, hallucination, edge deployments. |
| 3 | Tool-calling benchmarks | BFCL v3/v4, τ²-bench, API-Bank, IFEval, ToolBench evidence for sub-4B models; parser/template support. |
| 4 | Linux and cybersecurity | CyberSecEval, Cybench, KaliBench, security fine-tunes; command accuracy and grounding risks. |
| 5 | Spanish and English | Spanish benchmarks (MMMLU-es, MMLU-ProX-es, INCLUDE-es), bilingual chat quality, abliteration effects on Spanish. |
| 6 | GitHub and Stack Overflow | llama.cpp/Ollama chat-template and tool-parser status per family, known bugs, flags, quantisation effects on tool calls. |
| 7 | YouTube and social | Independent hands-on reviews, phone/edge runs, abliterated coverage; marketing flagged. |
| 8 | Abliteration ecosystem | Publishers, quality-retention audits (KL, MMLU, TruthfulQA), licensing, red flags in model cards. |
| 9 | Nemotron 3.5 Bolt | Product facts, the 74B-A9B 24GB configuration, licensing, availability, vendor claims vs verified. |
| 10 | Nemotron techniques | Star Elastic, NVFP4/QAD, MoE residency vs active parameters, KV-cache compression, transferability to a phone. |

Detailed per-model evidence is in [candidates.md](candidates.md); the Nemotron
findings are in [nemotron.md](nemotron.md). Everything below is a synthesis of
those reports.

## Findings

### 1. Best overall 1–4B base: Qwen3.5-4B (Feb 2026)

- Vendor card: MMLU-Pro 79.1, GPQA-Diamond 76.2, IFEval 89.8, BFCL-V4 50.3,
  τ²-bench 79.9, MMMLU 76.1, 201 languages, 262K context.
- Abliterated builds: **HauhauCS Aggressive** (KL 0.022; MMLU −0.2 pp,
  GSM8K −2.6 pp, TruthfulQA −3.7 pp; Q4_K_M 2.71 GB) and **Heretic**
  (KL 0.040, MMLU 99.9% retained). **Avoid the Huihui 4B build**: KL 3.65,
  MMLU 68.5 vs 74.4, described as corrupted.
- Risks: high hallucination on knowledge-boundary tasks (one Artificial
  Analysis run reports ~80% hallucination and 12.8% accuracy on
  AA-Omniscience); fragile tool template/parser in llama.cpp and vLLM;
  thinking mode enabled by default with no clean per-request switch; Spanish
  quality is not separately published.

### 2. Best truthfulness, Spanish breadth and phone fit: Gemma 4 E4B / E2B

- Community epistemic tests: the only small models that passed all five
  fabrication/contested-knowledge traps were Gemma 4 E2B and E4B.
- Vendor card (E4B): MMLU-Pro 69.4, τ² 42.2, MMMLU 76.6, 128K context,
  text/image/audio, 140+ languages, native function calling.
- Abliterated: Heretic build measures KL 0.0012 with no MMLU-Pro/GSM8K/IFEval
  loss (Abliterlitics); HauhauCS build also exists.
- Trade-offs: E4B is 8B stored / 4.5B effective, Q4_K_M ~5.3 GB — too heavy for
  the S10; E2B (~2.4 GB) is the phone-safe variant. Tool calling is its weakest
  axis and llama.cpp had repeated JSON/loop bugs (largely fixed, pin a build).

### 3. Best Spanish-verified 4B and most predictable runtime: Qwen3-4B-Instruct-2507

- Official Spanish numbers: MMMLU-es 68.3 non-thinking / 75.7 thinking;
  MMLU-ProX-es 54.6 vs Gemma-3-4B 36.4 and Phi-4-mini 37.9.
- Tools: BFCL-V4 35.68 overall but 87.88 single-turn; non-thinking by design;
  native llama.cpp handler and mature parser.
- Abliterated: **Heretic v4** retains 99.6% MMLU (KL 0.31, TruthfulQA −6.1,
  Q4_K_M 2.50 GB); Huihui build is also available.
- It is the conservative fallback when Qwen3.5's hybrid architecture or tool
  parser misbehaves.

### 4. Cybersecurity specialists

- **CyberSecQwen-4B** (Qwen3-4B fine-tune, Apache-2.0): CTI-MCQ 0.587,
  CTI-RCM 0.666; English-only, defensive focus, no tool-calling evidence and
  no abliterated build. Good explainer, not an operator.
- **CyberPal-2.0-4B**: paper reports the best 4B cyber averages (72.68 across
  nine benchmarks) but no 4B weights are published; watchlist only.
- KaliBench (8,504 query-command pairs, 1,642 Kali tools): **no open-weight
  model exceeds 42% exact-command accuracy** in the unrestricted setting, and
  hallucinated/misspelled flags are common. This is a design constraint, not a
  model choice: Lamb must keep typed Core operations, allowlists, previews and
  validation in front of any model output.

### 5. Small / phone tier (1–3B)

- **Qwen3.5-2B**: BFCL-V4 43.6, τ² 48.8 (secondary source), 201 languages;
  Huihui abliteration is clean (KL 0.044, MMLU 98.1% retained, Q4 1.27 GB).
  Best sub-3B quality on paper.
- **MiniCPM5-2B**: tool specialist (vendor BFCL-V4 66.6, unverified), but its
  own documentation disclaims general knowledge and coding; Heretic abliterated
  GGUF exists (1.56 GB). It is the current local control winner, not a
  quality-first pick.
- **LFM3-1.7B**: BFCL-V4 ~56, ToolSandbox 80.4, Heretic abliterated 1.10 GB;
  vendor warns about weak complex reasoning; Spanish listed.
- **Granite 4.1-3B**: cleanest native llama.cpp tool path and Apache-2.0, but
  weaker general/security knowledge; Huihui abliteration exists but is
  described as crude.

### 6. Abliteration is not free

- TruthfulQA falls 3.7–9 points across every measured abliteration; some builds
  collapse entirely (Huihui 4B). "Lossless uncensored" claims did not survive
  measurement.
- Tool-calling degradation after abliteration is not directly measured
  anywhere; the risk concentrates in long-horizon multi-turn coherence, not
  single calls.
- Spanish refusals transfer with the English ablation (refusal direction is
  multilingual), but no Spanish quality-loss measurement exists.
- Prefer builds with published KL, a refusal count (e.g. HarmBench n/400) and
  benchmark deltas against the exact base; avoid cards with only absolute
  scores.

### 7. Nemotron 3.5 Bolt (see [nemotron.md](nemotron.md))

- Confirmed: Nemotron 3.5 Bolt 74B-A9B 24GB (2026-10-15), Mamba-2/LatentMoE
  hybrid, OpenMDW-1.1. The 24 GB figure is text-only, 128K context, batch 1:
  22.01 GB of weights (experts in IQ2_XXS, ~2.06 bits) + 1.83 GB runtime.
- MoE sparsity does not reduce residency; the trick is a smaller checkpoint
  (120B → 74B via Star Elastic) plus 2-bit expert weights and a KV-light
  hybrid architecture.
- For the S10 only the quantization lesson transfers; NVFP4 needs Blackwell
  tensor cores. The relevant edge SKU is **Bolt E4B 4GB** (Gemma-4-E4B
  post-train, BFCL-v3 68.5, RelyToolBench 63.2, 64K context), an uncensored
  GGUF of which exists at ~5.06 GB — still too big for the S10.

## Recommended phase-2 shortlist (not started)

Quality tier, to validate on native Spanish, real tool schemas and long-horizon
tasks:

| Model | Abliterated build | Q4_K_M | Why |
|---|---|---:|---|
| Qwen3.5-4B | HauhauCS Aggressive or Heretic | 2.71 GB | Best quality + tools on paper; parser risk to validate |
| Gemma 4 E4B | Heretic (KL 0.0012) | 5.34 GB | Best truthfulness/Spanish; quality reference even if too big |
| Qwen3-4B-Instruct-2507 | Heretic v4 | 2.50 GB | Best Spanish-verified; predictable llama.cpp behaviour |
| Nemotron 3.5 Bolt E4B | AtomicChat uncensored GGUF | 5.06 GB | Newest edge SKU; lower tool hallucination claimed; too big for now |

Phone-fit tier for later optimisation work:

| Model | Abliterated build | Q4_K_M | Why |
|---|---|---:|---|
| Qwen3.5-2B | Huihui (clean) | 1.27 GB | Best sub-3B quality, 201 languages |
| MiniCPM5-2B | Heretic | 1.56 GB | Tool specialist; current local control |
| LFM3-1.7B | Heretic | 1.10 GB | Fast, decent tools, weak complex reasoning |
| Granite 4.1-3B | Huihui | ~2 GB | Clean native llama.cpp tools, weaker knowledge |

Controls from the private screening (Qwen3.5-2B, MiniCPM5-2B) stay in the
comparison so phase-2 results are anchored to measured phone behaviour.

## Open questions

- Spanish: no native chat evaluation of Qwen3.5-4B exists; must be run locally
  with Castilian, Mexican and Argentine prompts.
- Hallucination: Artificial Analysis's 80% figure for Qwen3.5-4B conflicts with
  community reports; needs a controlled trap suite.
- Tool calling after abliteration: unmeasured for every candidate.
- Long-horizon agentic behaviour: the documented failure mode of small models.

## Sources

Every claim above is traced in [candidates.md](candidates.md) and
[nemotron.md](nemotron.md) with URLs and dates. Vendor claims are marked as
such there; independent audits are the Abliterlitics series, BFCL leaderboard,
Artificial Analysis, KaliBench and the cited arXiv papers.
