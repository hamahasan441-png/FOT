# 09 — Master Prompt Engineering Standard

Every implementation prompt for FOT follows this standard (directive §10). The prompt pack in `prompts/` contains one prompt per roadmap package (`08`), each written to this template.

## 1. How a prompt is issued

An issued prompt has three parts, in this order:

1. **Global Preamble** (§3), pasted verbatim.
2. **Package prompt** from `prompts/`, with §6 "Current implementation evidence" re-baselined (§4) on the day it is issued.
3. **Evidence Report template** (§5), which the implementer must return filled in.

A prompt is issued for **one package at a time**. One package produces one pull request.

## 2. The 20-section template

| # | Section | What it must contain | Rejected if |
|---|---|---|---|
| 1 | Task objective | One or two sentences: the outcome, not the activity | It describes activity only ("work on charts") |
| 2 | Product context | Why this matters for FOT; link to the directive section and roadmap package | Missing link to `08` package ID |
| 3 | Existing architecture | Modules, classes and flows the change touches, by name | It names components that do not exist (verify with §6 commands) |
| 4 | Relevant files and modules | Exact paths, with line ranges where known | Vague globs only |
| 5 | Current implementation evidence | Commands to run and the output observed at baseline; what exists, what is duplicated, what is missing | Not re-baselined within 7 days of issue |
| 6 | Exact scope | Bullet list of what will change | Open-ended verbs ("improve", "polish") without a measurable target |
| 7 | Required behaviour | Observable behaviour after the change, including state transitions | Behaviour is not testable |
| 8 | UI/UX requirements | Tokens, components, layouts per window class, states, copy rules from `06`; "N/A — no UI" if none | Literal sizes or colours specified instead of tokens |
| 9 | Data and API contracts | Types, fields, serialization, schema versions, migrations, backward compatibility | Persistence change without schema version and migration |
| 10 | Security requirements | Global invariants plus package-specific ones (input bounds, file access, no secrets) | Silent on input bounds for any parser or import |
| 11 | Performance requirements | Budgets (time, memory, allocation, frame time) and how they are measured | Uses "fast" or "smooth" without a number and a method |
| 12 | Dependencies | Packages that must be merged; libraries (new libraries need justification and licence) | New dependency without licence and size noted |
| 13 | Edge cases | Enumerated: empty, huge, malformed, concurrent, process death, clock skew, missing data | Fewer than five for any engine or parser change |
| 14 | Failure behaviour | What the user sees and what is persisted on each failure; fail-closed where risk is involved | Any failure path can produce a PASS or a fabricated value |
| 15 | Testing requirements | Unit, property, parity, Robolectric UI tests by name or behaviour; existing suites that must stay green | No new tests for new behaviour |
| 16 | Visual verification requirements | Roborazzi baselines to add or update, window classes, font scales, states; diff review rule | UI change without baseline update plan |
| 17 | Acceptance criteria | Numbered, binary, verifiable statements | Any criterion needs judgement to evaluate (unless it is an explicit owner review) |
| 18 | Explicit exclusions | What must not be touched or built | Missing |
| 19 | Documentation updates | Files to update (phase docs, README section, registers) | Missing |
| 20 | Final evidence report | Reference to §5; any package-specific evidence (screenshots, benchmark output) | Missing |

## 3. Global Preamble (paste verbatim at the top of every issued prompt)

```text
FOT GLOBAL PREAMBLE — applies to every task, overrides any conflicting instruction below.

Product boundary
1. FOT is research and simulated paper trading only. Do not add, enable or simulate any
   real-money, brokerage or live order path. Do not add functions named or behaving like
   placeOrder/submitOrder/executeOrder/sendOrder/liveExecute/brokerClient.
2. The deterministic Risk Engine has final veto. Only an exact PASS permits a simulated
   entry. WARNING is never PASS. Nothing you build may bypass, weaken or pre-empt it.
3. Never label synthetic, proxy, approximated or inferred data as LIVE, VERIFIED, real
   order flow or exchange volume. Missing data stays missing: never substitute 0, a default
   or an invented value. Show "—" with a reason.
4. No strategy, model or finding is promoted, replaced or rolled back without explicit
   human approval through the existing StrategyVersionStore confirmation path.
5. Never present a score, confidence or similarity as a probability of profit.
6. All 20 D13 decisions remain UNDECIDED. Do not resolve them by implementation.

Engineering rules
7. Preserve working architecture. Before creating any type, file, component, store or
   screen, search for an existing one (commands in section 5 of this prompt) and extend it.
   If you believe a duplicate is justified, stop and explain instead of creating it.
8. Do not delete, skip, @Ignore, weaken or loosen any existing test or guard scan to make
   CI pass. If an existing test encodes behaviour this task intentionally changes, update
   it in the same commit and list it in the evidence report with the reason.
9. Use design tokens and shared components from core/designsystem. No new literal .sp,
   .dp sizes outside tokens, Color(0x...) values or Configuration.screenWidthDp in feature
   modules.
10. Every persisted format change needs a schema version, a migration, and a test that loads
    the previous version.
11. All work stays on the assigned branch; one package per pull request; CI must be green.
12. Report only what you observed. Every number, test count, CI run ID or screenshot in your
    report must come from a run you performed in this task. Anything not run is reported as
    NOT RUN with the reason. Anything not testable here (device, live provider) is reported
    as NOT TESTED.
```

## 4. Re-baselining before issue

Section 5 of every package prompt lists commands. Before issuing the prompt:

1. Run each command on the current target branch.
2. If the output differs from the recorded baseline (files moved, counts changed, a dependency package merged), update sections 3–5 and 17 of the prompt first.
3. Record the re-baseline date and commit SHA at the top of the issued prompt.

This prevents the most common prompt failure: instructing work against code that has since changed, or assuming functionality that does not exist.

## 5. Final Evidence Report template (implementer returns this)

```markdown
# Evidence Report — <package ID> <package name>

## 1. Identity
- Branch / base commit / head commit:
- PR link:
- CI run ID(s) and conclusion (copied from GitHub, not predicted):

## 2. Scope delivered
| Scope item (from prompt §6) | Done? | Evidence (file:line, test name) |

## 3. Acceptance criteria
| # (from prompt §17) | PASS / FAIL / NOT RUN / NOT TESTED | Evidence |

## 4. Tests
- New tests (name → behaviour covered):
- Existing tests modified (name → reason):
- Commands run and their summarized output (counts, failures):

## 5. Visual evidence
- Baselines added/updated (path, window class, font scale, state):
- Diff review notes (what changed visually and why it is intended):

## 6. Performance evidence
- Measurements (metric, value, environment: JVM / emulator / device model):
- Environment caveats (emulator results are not acceptance evidence):

## 7. Guard scans
- tools/phase*/scan_*.py and verify_artifacts.py results:
- tools/v5/* results:

## 8. Deviations and open items
- Anything not done, done differently, or discovered (with reason):
- New risks or decisions needed:

## 9. Honesty statement
- No live execution path added: yes/no (evidence)
- No synthetic data labelled live: yes/no (evidence)
- No test skipped or weakened: yes/no (evidence)
```

## 6. Prompt-author checklist

Before a prompt enters `prompts/` or is issued:

- [ ] Every class, file and function named in sections 3–4 exists at the re-baseline commit, or is marked **NEW**.
- [ ] Section 5 contains runnable commands and their observed output.
- [ ] Every scope item maps to at least one acceptance criterion.
- [ ] Every acceptance criterion is binary and has a stated verification method.
- [ ] UI requirements reference `06` tokens and components by name.
- [ ] Performance requirements carry a number and a measurement method, or say N/A.
- [ ] Exclusions name the neighbouring packages this prompt must not absorb.
- [ ] The prompt does not ask for anything prohibited by the Global Preamble.
- [ ] The prompt does not assume a decision from `11` that is still open; if it depends on one, it states the default it uses and marks it as provisional.

## 7. Anti-patterns (from earlier phases' experience)

| Anti-pattern | Effect seen in FOT | Rule |
|---|---|---|
| "Add a new screen for X" without mapping | Four backtest surfaces, three paper surfaces (`01 §4`) | Map to `05` first; only `NEW` rows may create a screen |
| New phase = new shell | Four stacked shells (`01 §2`) | Shell changes only through N-track packages |
| Local tokens "for this screen" | 427 literal font sizes; a second token system | Tokens only from `FotTokens` |
| Diagnostic output as UI | Key–value dumps of enum strings (V-11) | `FotDecisionCard` + `FotDisclosure` |
| Repeating honesty labels everywhere | Five provenance badges on one screen (V-05) | Global badge + local exceptions |
| Second implementation for a new caller | Two Monte Carlo engines, three walk-forward paths | Extend and adapt the canonical one |
| Screenshot recorded but never compared | Regressions invisible to CI | G01 verify gate |
