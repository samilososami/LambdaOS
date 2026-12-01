# Lamb model search

This folder records, phase by phase, the search for the best base model for
Lamb, the LambdaOS assistant. The phases are split deliberately: first choose a
model for quality, then decide how to make it fit the S10. Optimisation is not
allowed to bias the quality selection.

- **Phase 1 — Research** (2026-11-30): literature and ecosystem research only.
  No model downloads, no local tests, no weights. Ten research subagents.
  Report: [phase-1-research/README.md](phase-1-research/README.md).
  Candidate catalogue: [phase-1-research/candidates.md](phase-1-research/candidates.md).
  Nemotron notes: [phase-1-research/nemotron.md](phase-1-research/nemotron.md).
- **Phase 2 — Tool-use battery** (2026-12-01): 102 questions against 11
  abliterated models through a read-only shell, scored by six validator
  subagents. Report: [phase2/REPORT.md](phase2/REPORT.md). Ranking:
  [phase2/results/ranking.md](phase2/results/ranking.md).
- **Phase 3 — Two ~2B candidates** (2026-12-01): Gemma 4 E2B and Qwen3.5-2B
  EmperoAI on the same 102-question bank. Report:
  [phase3/REPORT.md](phase3/REPORT.md). Eight-model ranking:
  [phase3/results/ranking8.md](phase3/results/ranking8.md).
- **Later phases**: not started. Each phase begins only on an explicit user
  request.

## Prior ad-hoc screening (context, not a phase)

Before this folder existed, a private screening on the S10 (2026-11-29/30)
measured abliterated GGUF models with a real 20-case Android tool suite and a
20-case text/quality suite. Its winners were MiniCPM5-2B Q4_K_M (19/20 tool
cases, about 9 tok/s at 3.1 GB PSS) and Qwen3.5-2B Q4_K_M (20/20 tool cases).
Those numbers are runtime evidence from the current phone, not a quality-first
selection; the underlying reports live in the private workspace and are not
part of the public snapshot. They remain useful as controls in later phases.
