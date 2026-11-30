# Nemotron 3.5 Bolt and NVIDIA's memory techniques

Research note for phase 1. Sources are NVIDIA primary material (research page,
technical report, model cards) plus one independent listing; benchmarks are
vendor-run unless marked otherwise. Compiled 2026-11-30.

## Confirmed facts

| Field | Detail | Source |
|---|---|---|
| Product | NVIDIA Nemotron 3.5 Bolt 74B-A9B 24GB, released 2026-10-15; sibling Bolt E4B 4GB, 2026-10-23 | NVIDIA Research page, HF card |
| Parameters | 74B total, **9B active per token** | HF card, technical report |
| Architecture | Mamba-2 / Transformer hybrid LatentMoE: 40 Mamba, 40 MoE, 8 attention layers; top-K 9; C-RADIO v4-H vision encoder (VLM) | HF card, report Table 1 |
| Context | Up to 256K; the 24GB budget is specified at 128K, batch 1 | HF card, report §8.2 |
| Parent | Compressed from Nemotron 3.5 Super VL 120B-A12B using **Star Elastic** | Research page, report §2 |
| Quantisation | Routed + shared experts **IQ2_XXS (2.0625 bits)**; Mamba projections NVFP4; attention/LatentMoE/embeddings/LM head Q8_0; router/conv F32; recovered with quantisation-aware distillation (QAD) | Report Table 2 |
| Memory | Weights 22.01 GB + runtime 0.87 GB + drafter 0.96 GB = **23.83 GB** text-only; vision adds 1.68 GB | Report Table 2 |
| Licence | OpenMDW-1.1 (commercial and non-commercial) | HF card |
| Benchmarks (vendor) | GDPVal-AA-V2 28.47; Terminal-Bench 2.1 50.98; GPQA-Diamond 86.43; BrowseComp 66.75; PinchBench 87.82; MCP-Atlas 52.20 | HF card, report Table 7 |
| Speed | 83.99 tok/s, AIPerf SPEED-Bench-Coding with LiLiCorr drafter, RTX Spark | Report Table 8 |
| "Bolt" | Product tier for the local/edge line (alongside Lightning and Ultra); not an acronym or technique | NVIDIA blog |

Bolt E4B is a different model: 8B total / 4B effective, post-trained from
Gemma-4-E4B-it, 64K context, 4GB target; BFCL-v3 68.51, ToolSandbox 68.77,
τ² 55.10, RelyToolBench 63.16 (vendor). An uncensored GGUF conversion
(AtomicChat) exists at Q4_K_M ~5.06 GB.

## Why 74B fits in ~24 GB

The "4-bit at 74B = 37 GB" arithmetic is right; four things close the gap:

1. **Smaller checkpoint first.** Star Elastic compresses 120B to 74B (38%
   fewer parameters), cutting top-K from 22 to 9 with post-training recovery.
2. **2-bit experts for the bulk.** Routed + shared expert FC1/FC2 are IQ2_XXS
   at 2.0625 bits/element: 17.05 GB + 0.45 GB. The mixed scheme (2-bit experts,
   NVFP4 Mamba, Q8 attention/embeddings/LM head) lands at 22.01 GB of weights.
3. **KV-light architecture.** Only 8 of 88 layers hold a growing KV cache;
   Mamba layers keep a constant-size state. The report budgets a 0.54 GB FP8 KV
   cache at 128K.
4. **Drafter + runtime** add 1.83 GB, for 23.83 GB total at batch 1.

Corrections to the common shorthand:

- **MoE does not reduce weight memory.** All 74B parameters must be resident;
  9B active reduces compute and bytes read per token, not storage.
- **This is not 74B at 4 bits.**
- **"24 GB" is text-only, 128K, batch 1.** The vision tower pushes it to
  ~25.5 GB; at 256K the KV cache roughly doubles. NVIDIA's demo hardware is an
  RTX Spark / DGX Spark with 128 GB unified memory, where 24 GB is the model's
  share.
- Benchmarks are vendor-run; Artificial Analysis lists the model but had no
  independent Intelligence Index score at the time of research.

## Star Elastic — what it is

Real method, exact name: *Star Elastic: Many-in-One Reasoning LLMs with
Efficient Budget Control*, arXiv 2605.07182 (May 2026), building on Nemotron
Elastic, arXiv 2511.16664 (Nov 2025). It is post-training "elastification", not
plain pruning: one parent checkpoint contains N nested submodels that can be
sliced zero-shot.

- Axes: width (Mamba/SSM heads, embedding channels, MoE experts via REAP,
  FFN channels) and depth (per-layer selection vectors).
- A budget-conditioned trainable router chooses expert counts and widths; a
  two-stage curriculum plus logit distillation trains all budgets in one job.
- Quantised variants use quantisation-aware distillation: FP8 works with plain
  PTQ; NVFP4 PTQ loses ~4.1% and needs QAD.
- First applied to Nemotron Nano v3 (30B/3.6A → 23B/2.8A and 12B/2.0A).

## Transferability to an 8 GB Android phone

Transfers directly:

- **Weight quantisation** — the main lever; a 4B at Q4_K_M is ~2.3–2.5 GB, at
  2–3 bits ~1.5 GB. Integer kernels exist on ARM; NVFP4 does not.
- **KV-cache quantisation and hybrid attention/Mamba** — fewer KV-bearing
  layers is exactly what a memory-starved phone wants; llama.cpp already runs
  Mamba/hybrid models.
- **Distillation/pruning at training time** — a 4B distilled from a larger
  teacher maximises quality per byte; the phone only sees the result.

Does not transfer:

- **NVFP4** — needs Blackwell tensor cores; ARM phones have INT8/INT4 i8mm.
- **The 74B MoE trick** — sparsity saves bandwidth, not residency; an 8 GB
  phone is storage-bound.
- **Star Elastic slicing** — no Android runtime understands nested shared
  weights; research-stage for mobile.
- **QAD** — needs GPU training infrastructure, though its output (a quantised
  checkpoint) is deployable.

Feasibility for the S10: roughly 4–5 GB is available to apps. A 4B at Q4
(~2.4 GB) + 4K-token KV (~0.3–0.6 GB) + runtime (~0.3 GB) ≈ 3.2 GB fits with
headroom; Q8 (~4.3 GB) is tight; 2-bit (~1.5 GB) is comfortable. At LPDDR5
bandwidth expect roughly 5–15 tok/s, thermally limited. So a 4B on 8 GB is
practical; the large-model residency magic does not come along.

## Confidence

High on existence, names, dates, architecture, quantisation recipe and the
22.01/23.83 GB arithmetic (NVIDIA primary sources plus an independent
Artificial Analysis listing). Medium on benchmark superiority and real-world
speed (vendor-run, class-restricted). Low–medium on phone throughput
(estimated, not measured). No independent replication of NVIDIA's compression
benchmarks was found.
