# Working in this repository

Sovereign Rescue proves whether a Kubernetes workload can actually recover when everything
outside the sovereign boundary stops answering. It onboards a workload, discovers its
dependencies, disrupts a non-production copy, records what really happened, proposes a fix,
and retests.

Read `README.md` for what the product is and how to run it. This file covers what you must
not break while changing it.

## The one rule

**The platform may only assert what it observed, at the confidence the evidence supports.**

Every other rule follows from that. The product's value is that its numbers can be trusted,
so a confidently wrong green score is a worse defect here than a crash. In particular:

- Nothing is ever `READY`. `RECOVERY_OBSERVED` - "we watched it recover once" - is the
  ceiling, on purpose.
- An unmeasured requirement is `UNKNOWN`, scores as not-passed, and renders as unmeasured.
  Never let a missing measurement default to success.
- Simulated and live-observed results carry different confidence and must always be
  labelled differently.
- The AI advises. It never sets a verdict, moves a score, or acts outside the allowlist.
- Live cluster mutation requires explicit approval, an allowlisted non-production target,
  and a rollback path. Never add a shortcut past any of those.
- The platform is workload-agnostic. `orders-api` is a deliberately imperfect specimen, not
  the subject - a hardcoded workload name in platform or UI code is a defect.

## Agent skills

`.github/skills/sovereign-rescue-anomaly-sweep/` holds the principal-engineer anomaly sweep:
an iterative find-prove-fix-test-push loop, the full invariant catalogue with the code that
enforces each promise, and the exact verification commands per module.

**Load it before auditing, bug-hunting, or reviewing correctness in this repository.** It
also documents the anomaly patterns that have actually been found here, which are mostly
invisible to the test suite.

## Verification

Run the smallest suite that covers your change; `reference/verification.md` in the skill has
every command.

```
mvn -B -f app/sovereign-rescue-api/pom.xml verify            # platform API, Java 21
cd app/sovereign-rescue-dashboard && npm test && npm run lint  # UI logic, Node 22
python scripts/validate_contracts.py                         # graph, policy, scenarios
```

`orders-api` builds on **JDK 17**; everything else on **JDK 21**.

> Hosted GitHub Actions runners are disabled for this enterprise, so CI fails within seconds
> on every branch including `main`. A red check is not a result. Verify locally and paste
> the output as your evidence.

## Expectations

- Prove a defect before fixing it. A failing test or a script that prints the wrong answer -
  not an argument.
- Never weaken an assertion to get green.
- Never invent a value. No placeholder scores, sample evidence, or guessed config keys.
- Keep changes surgical, and say plainly what you did not verify.
