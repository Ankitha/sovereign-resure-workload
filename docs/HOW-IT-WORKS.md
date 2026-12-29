# How Sovereign Rescue Works — the story version

**Read this one first.** No jargon required. Everything technical is explained as it
appears, and there is a glossary at the end.

If you already know Kubernetes and want the reference manual — API routes, guard clauses,
class names — that is [`ARCHITECTURE.md`](ARCHITECTURE.md). This document is the story
the software tells. Same facts, human order.

---

## Part 1 — A night in Valoria

Imagine a country. Call it Valoria.

Valoria has done everything right. Years ago it passed a sovereignty law: *the data of
Valorian citizens must stay on Valorian soil.* Its hospitals, its tax system, its power
grid — all of it runs in data centres inside the border. Auditors visit. Certificates
get issued. Dashboards glow green.

Then, one night, something breaks in the world outside. The reason doesn't matter —
a cut cable, a sanction, a conflict, a cloud provider's bad afternoon. What matters is
the effect: **Valoria is suddenly alone.** Nothing gets in. Nothing gets out.

And here is the strange part.

For the first few hours, *everything is fine.* The hospital system keeps running. The tax
portal serves pages. The dashboards stay green. Data residency: compliant. Sovereignty
posture: green.

Then a server reboots.

And the hospital system doesn't come back.

---

## Part 2 — Why the reboot killed it

To understand why, you need one idea about how modern software runs. Just one, and it's
not complicated.

### Software ships in sealed boxes

Modern applications aren't installed the way you install a phone app. They're shipped as
**container images** — think of a flat-pack furniture box, sealed at the factory, with
everything inside: the app, its libraries, its configuration, the right version of
everything. Sealed boxes are wonderful because they behave identically everywhere.

Those boxes live in a **warehouse** — a registry. When you need to run the app, a copy of
the box is fetched from the warehouse and opened.

### Something watches and keeps copies running

Running those boxes is a system called **Kubernetes**. The mental model that matters:

> Kubernetes is a very literal-minded manager. You tell it *"I always want three copies of
> this application running."* From then on it is obsessed with making that true. A copy
> crashes? It fetches a fresh box from the warehouse and opens it. A machine dies? Same
> thing, somewhere else.

This is why modern systems feel so reliable. They self-heal. Nobody gets paged at 3am
because one copy fell over; the manager quietly replaced it.

### And here's the trap

Notice what the manager does every time it heals: **it fetches a fresh box from the
warehouse.**

If the warehouse is inside Valoria, fine.

If the warehouse is in another country — and it very often is, because the world's default
warehouses are public and global — then the healing *only works while the border is open*.

```mermaid
flowchart LR
  subgraph V["Inside Valoria"]
    K["Kubernetes<br/>the manager"]
    R1["running copy"]
    R2["running copy"]
    R3["running copy"]
    K --- R1
    K --- R2
    K --- R3
  end
  W["The warehouse<br/>somewhere else in the world"]
  K -.->|"only needed when healing"| W
```

While all three copies are healthy, that dotted line is never used. Every dashboard is
green. Every audit passes. The dependency is **invisible**.

The moment a copy dies and the border is closed, the manager reaches for the warehouse,
finds nothing, and tries again. And again. Forever. The application does not come back.

**The application was sovereign while it was running. It could not recover sovereignly.**

That sentence is the entire product.

---

## Part 3 — Why nobody catches this

You might reasonably ask: surely someone checks?

Mostly, no — and for an understandable reason. Every tool that watches software watches it
**while it is running**. Monitoring dashboards, uptime checks, compliance scanners,
residency attestations. They all answer the question *"is it healthy right now?"*

Recovery dependencies are only used *during recovery*. They are, by definition, not
exercised at the moment anyone is looking.

It's the difference between these two questions:

| The question everyone asks | The question nobody asks |
| --- | --- |
| Is it running? | Could it come back? |
| Is the data in the right country? | Could it be *restored* in the right country? |
| Is it healthy? | Is it healthy *for reasons that will still exist in a crisis*? |

A fire extinguisher on the wall passes every visual inspection. You only learn it's empty
when there's a fire.

**Sovereign Rescue is the pressure test for the extinguisher.**

The name is an acronym: **R**ecovery **E**vidence for **S**overeign **C**ontinuity
**U**nder **E**xclusion. "Under exclusion" means *while cut off*.

---

## Part 4 — Meet Maya

Let's make this concrete. Meet Maya, who runs platform operations for a Valorian health
service. She has an application called `orders-api` — it handles medical supply orders.
It's important. If it's down, supplies don't move.

Maya has been told her systems are sovereign. She'd like to *know*.

She opens Sovereign Rescue. It's a web dashboard with six tabs. Here's her week.

---

### Monday: introducing the application

Maya starts a short wizard — five steps.

```mermaid
flowchart LR
  A["1<br/>Which cluster?"] --> B["2<br/>Which namespace?"] --> C["3<br/>Which application?"] --> D["4<br/>What does it depend on?"] --> E["5<br/>Scorecard"]
```

**Step 1 and 2** are just *where does this thing live* — which group of machines, and
which named compartment inside it. (A **namespace** is a labelled compartment; teams use
them to keep `test` and `staging` from colliding.)

**Step 3** is where Maya describes the app: its name, who owns it, how critical it is, and
two numbers that matter enormously in a crisis —

- **RTO**, Recovery Time Objective: *if this breaks, how fast must it be back?*
- **RPO**, Recovery Point Objective: *how much recent data may we lose?*

Then she tells the tool where to find the app's **recipe**.

> **What's a recipe?** In Kubernetes, you don't click buttons to deploy software. You write
> a file describing what you want — which box, how many copies, what settings, which
> passwords to use. Kubernetes reads it and makes reality match. These files are called
> **manifests**. They are the app's blueprint, and critically: *they are written down and
> readable.*

Maya can paste the manifest, point at a chart or a code repository, or just let the tool
read it from the running cluster.

One detail in the wizard is worth pausing on. It demands the **exact** name of the
application, and says so bluntly:

> *"Resource name only, not a label selector. Friendly application names never select
> cluster resources."*

This exists because later, this tool is going to deliberately break something. A vague
match is how a testing tool breaks the wrong system. So it refuses to accept vagueness.

**Step 4 — the map.** The tool reads the recipe and traces every external thing the
application mentions: which box it uses, which warehouse that box comes from, which
database, which password store, which login service, which monitoring system. It draws
Maya a map.

And it puts a warning above that map, in plain words:

> *"Discovery identifies declared dependencies, not hidden runtime traffic."*

Which means: **I can only see what the recipe admits to.** If a developer hardcoded an
address deep inside compiled code, it isn't in the recipe, and this tool will not see it.
The tool tells Maya this *before* she trusts the map. Remember that; it comes back.

**Step 5 — the scorecard.** Declared dependencies, and how many sit outside the border.

Maya's map has five things outside Valoria. She had been told there were none.

That is already the first useful day. But a map is not proof.

---

### Tuesday: the rehearsal

Maya wants to know what happens when the border closes. She could unplug the internet and
find out. She would prefer not to.

So she runs a **simulation** first. The tool models the failure without touching anything
real. It's a fire drill with no fire: useful, zero risk.

The simulation says the application probably cannot recover, because the box comes from a
warehouse outside the border.

And then the tool does something unusual. It stamps its own conclusion:

> **Confidence: 70 out of 100. Source: simulation.**

Not 95. Not "high". Seventy, with the reason attached. Because it *modelled* this. It did
not *see* it.

This is the heart of the product, so let's give it a section.

---

## Part 5 — The rule the whole system is built on

There is exactly one rule underneath every line of this software:

> ### Never state more confidence than the evidence supports.

And it isn't a slogan on a wall. It's enforced mechanically, by code that refuses to let
anyone — including its own authors — round up.

Think about how a court weighs testimony:

| Kind of evidence | In court | In Sovereign Rescue | Ceiling |
| --- | --- | --- | --- |
| "I read it in a document." | Hearsay | **static** — it read the recipe | **50** |
| "We ran a drill and this is what we think would happen." | Expert model | **simulation** | **70** |
| "I was there. I watched it happen." | Eyewitness | **live** — it actually broke it and watched | **100** |

**A conclusion drawn from reading a file can never exceed 50 out of 100. There is no
setting that raises it.** Not for a customer, not for a demo, not for a board meeting. The
ceiling is in the code.

Three more rules travel with it:

**Evidence expires.** Every observation carries a one-hour lifespan. After that it
contributes **zero** and cannot count as a pass. A recovery proven last quarter is not a
recovery proven today — the world changed in between. Most compliance systems treat a
certificate as true until it's revoked. This one treats proof as perishable.

**You cannot inflate a score by repeating yourself.** For each requirement, only the
*latest* observation counts. Running the same passing check twenty times doesn't move the
number. Score is simply: of the things we checked, what fraction passed.

**Every observation is sealed.** Each one is fingerprinted with a cryptographic hash — a
short code derived from the content, where changing any character changes the code
completely. You can't quietly edit an observation later. And the fingerprint is taken
*after* the confidence ceiling is applied, so nobody can raise a number retroactively and
reseal it.

Now back to Maya.

---

### Wednesday: the real test

Maya wants the eyewitness answer. That means actually breaking something.

This is the dangerous part, and the software treats it that way. Before it is allowed to
touch anything real, **thirteen separate conditions** must all be true. Not "should be" —
*must*, checked in code, every time.

Think of a surgical checklist. Right patient, right side, right procedure, consent signed,
team agreed. Boring, repetitive, and the reason modern surgery is safe.

Here are the thirteen, in plain English:

**First, eight questions asked before anything begins:**

1. Did a human explicitly approve this? *(Not a setting. An approval.)*
2. Is live testing switched on at all? **It ships switched off.**
3. Are both this cluster and this compartment on the written permission list?
4. Are we targeting **exactly one** application — not a group, not a pattern?
5. Does the word "prod" or "production" appear anywhere in the compartment name *or* the
   declared environment? If so, **stop.**
6. Is this one of the system's own critical compartments, the ones that run Kubernetes
   itself? If so, **stop.**
7. Is there a specific written entry naming this exact cluster, compartment *and*
   application, explicitly marked non-production?
8. Does the piece we intend to touch actually exist?

**Then five more, checked in the moment:**

9. Is another test already running against this same application? Wait.
10. Has any earlier test against this target ended badly and never been cleaned up? If so,
    this target is **quarantined** and nothing may touch it until a human resolves it.
11. Do we actually have permission from the cluster to do this? *It asks, rather than
    trying and discovering halfway through.*
12. Has the application's owner placed an explicit opt-in marker on it, saying
    "you may disrupt me"?
13. Is it small enough and healthy enough to be safe — between one and three copies, not
    already mid-change, and able to report whether it's ready?

Fail any one, and the run stops with status `BLOCKED` and the specific reason.

**`BLOCKED` is a good outcome.** It means the safety system did its job. It is displayed
as an honest result, not hidden as an error. A tool that quietly weakens its own guardrails
to produce a nicer demo would be the exact disease it was built to diagnose.

Maya's target passes all thirteen. The test begins.

---

### What actually happens, step by step

```mermaid
sequenceDiagram
  autonumber
  actor M as Maya
  participant SR as Sovereign Rescue
  participant K as Kubernetes
  participant A as orders-api

  M->>SR: Run the real test
  SR->>SR: Thirteen safety checks
  SR->>K: Write down exactly how things are right now
  Note over SR,K: version, identity, current box,<br/>so it can undo precisely

  SR->>K: Change the box address to one that cannot be fetched
  Note over SR,K: This simulates "the warehouse is unreachable"<br/>without unplugging anything
  K->>A: Try to start a fresh copy
  A--xK: Cannot fetch the box

  SR->>K: Watch. What is actually happening?
  K-->>SR: Copy stuck. Reason: cannot pull image.
  SR->>SR: Record eyewitness evidence, confidence 100

  SR->>K: Now put it back exactly as it was
  K->>A: Healthy again
  SR->>M: Here is what I saw, with proof
```

Three things in that sequence deserve explanation, because they're where the engineering
actually lives.

**It writes down the "before" in detail.** Not just "the box was X" — also the exact
version number and unique identity of the thing it's about to touch. This matters for
undoing it safely.

**The change is made with a condition attached.** Rather than "set the box to this", it
effectively says: *"if and only if everything is still exactly as I found it, set the box
to this."* If a colleague deployed something in the intervening seconds, the change simply
**fails** instead of silently overwriting their work. This is the difference between a
careful tool and a destructive one.

**It demands two independent witnesses before declaring failure.** It is not enough that a
copy is stuck. The system must *also* find a matching event log entry from Kubernetes,
about that exact copy, saying the same thing. And it first filters down to only the copies
genuinely belonging to Maya's application — not a neighbour's app that happened to be
unhealthy at the same moment.

One signal could be coincidence. Two independent signals about the same thing is an
observation.

The same rigour applies to success. "It recovered" requires that *every* copy is updated,
ready, and available, and the count matches what was asked for. Two out of three is not
recovery; it's a system in trouble that happens to be answering.

**And then it always puts things back.** Not "on success" — *always*, including when
things went wrong, using the details it wrote down at the start. If it finds the
application has been replaced entirely, or somebody else changed the box while it was
working, it **refuses to guess.** It stops, marks the target quarantined, and says clearly
that a human must sort this out.

A tool that says *"I don't know what happened here, don't let me touch it again"* is worth
far more than one that plows ahead.

---

### The one thing it refuses to tell her

When the test is done, among the results, Maya sees this:

> **Application data integrity: UNKNOWN**

The tool could easily write "fine". It watched the application come back. It looks
healthy. Every other tool in this category would call that a pass.

But it did not check the data. It has no way to check the data. So it says `UNKNOWN`.

This single word is, honestly, the most important thing in the product. Any system can
report what it measured. Very few will clearly mark the boundary where their knowledge
ends. In a crisis, the difference between *"we don't know"* and *"it's fine"* is the
difference between a team that checks and a team that finds out later.

---

### Thursday: a second opinion

Maya wants advice, so she asks the built-in assistant. There's an AI model available.

Three things happen that are worth understanding, because they're unusual.

**It will only talk to a model running on this very machine.** Not a cloud service. Not an
API key. If the configured address is anything other than the local machine, the request
is refused outright with a message that says:

> *"Evidence is not uploaded externally."*

The reasoning is almost funny in its consistency: a tool whose entire purpose is asking
*"can you operate cut off from the outside world?"* cannot itself depend on an outside
service. It practises what it preaches. It also means that the detailed map of a national
health system's weaknesses never leaves the building — which, if you think about what that
document is, is the only acceptable design.

**The evidence is handed to the model as *data*, not as instructions.** Remember that the
evidence contains text harvested from the customer's own configuration files. If someone —
maliciously or by accident — put words in a config file that read like commands, a naive
system would follow them. So the model is told explicitly: this is untrusted material to
analyse, not orders to obey.

**The model's answer is checked before Maya ever sees it.** It must cite the specific
evidence it is reasoning from, by reference. If it returns advice that doesn't point at
real observations — if it has invented something plausible-sounding — the answer is
**thrown away**, with a message stating that unverifiable output will not be presented as
analysis.

And if there's no AI model available at all? The tool falls back to plain rules, and
labels that output as rule-based. It never dresses a rule up as intelligence. So you
always know which one you're reading.

---

### Friday: the fix, and proving the fix

Maya now knows the real problem: her application fetches its box from a warehouse outside
the border.

The fix is conceptually simple — keep a copy of the box in a warehouse *inside* Valoria.

But Maya has been burned before by fixes that were only fixes on paper. So she uses
**retest**: run the same disruption again, this time with the local warehouse in place.

This time the copy starts. The application recovers. No border crossing.

The difference between Wednesday and Friday is the whole point:

| Wednesday | Friday |
| --- | --- |
| "It cannot recover." | "It can recover." |
| Confidence 100 — we watched it fail. | Confidence 100 — we watched it succeed. |

Not a plan. Not an assurance. A before and an after, both witnessed, both sealed,
both timestamped, both expiring in an hour so nobody can wave them around next year.

Maya opens the last tab and gets her report.

---

## Part 6 — What's actually in the box

You now understand what it does. Here's what it's made of, in the same plain language.

**A dashboard.** The six tabs Maya used: Workloads, Dependency Map, Validation, Evidence
Center, AI Rescue, Executive Report. A web page.

**A service that does the work.** This is the brain. It runs on the operator's own
machine, and notably it is **bound to the local machine only** — it doesn't listen to the
network. Someone on the office Wi-Fi cannot reach it.

Inside it, a handful of parts, each with one job:

| Part | Its one job |
| --- | --- |
| The reader | Reads recipes and finds declared dependencies |
| The scorekeeper | Applies confidence ceilings, expiry, and sealing |
| The tester | Runs the thirteen checks, breaks things, watches, puts them back |
| The advisor | Talks to a local AI model, and validates what it says |
| The rule engine | Gives answers when there's no AI model at all |
| The notebook | Remembers everything, safely, across restarts |

**The notebook deserves a note.** It writes to a single file, and it is careful in ways
that come from real operational pain:

- Only one copy of the program may run at once. A second copy **refuses to start** rather
  than two programs fighting over the same notebook.
- Writes are done by writing a new file and swapping it in one indivisible step, so a
  power cut can never leave a half-written notebook.
- There's a retry loop specifically for a Windows quirk where antivirus software briefly
  locks files — a defect somebody actually hit, not a theoretical one.
- **If the program dies mid-test, the next startup reads the notebook, finds a test that
  never finished, and marks it `INTERRUPTED`.** It does not quietly leave it looking
  successful. It does not pretend the test completed. It says: this one was cut off, and
  a human should look.

That last behaviour is the honesty rule applied to the tool's own crashes.

**How it talks to Kubernetes.** It doesn't use a fancy library. It runs `kubectl` — the
same command-line tool every Kubernetes operator uses — as a separate program, with a
strict timeout, a cap on how much output it will accept, and forcible cleanup if it hangs.
If a command fails, the cluster's output is **deliberately not** included in the error
message, so sensitive data can't leak into a log.

**A note on reading recipes safely.** Recipes are written in a format called YAML, and
YAML parsers are a classic source of security holes — there's a famous attack where a
small file expands to gigabytes and takes the machine down. So the reader is locked down:
that expansion trick is disabled entirely, file size is capped, nesting depth is capped,
and the number of items is capped.

And one deliberate omission: **the reader never looks at the contents of passwords or
secrets.** It notes *that* a secret is used and what it's called. The values never enter
the program at all. The safest way to not leak a secret is to never hold one.

The reader's source carries an unusual comment, which is the clearest statement of intent
anywhere in the codebase: *a dependency that gets silently dropped is the worst possible
failure for this tool.* Because a missed dependency doesn't produce an error — it produces
a **better score**. It makes you feel safer than you are. It is, precisely, the lie the
product exists to prevent.

---

## Part 7 — Three things in this repository, not one

If you go looking through the code, you will find more than the story above. This trips
people up, so here it is plainly.

```mermaid
flowchart TB
  subgraph T1["The product"]
    A["Dashboard plus the service<br/>This is Maya's week. This is what ships."]
  end
  subgraph T2["The field demo"]
    B["A separate command-line program<br/>Runs against two real Azure clusters<br/>to prove it works at full scale"]
  end
  subgraph T3["The prototype in the drawer"]
    C["A second, more ambitious design<br/>Not deployed. Not connected to anything."]
  end
```

**The product** is everything described above.

**The field demo** is a separate command-line program used with two real cloud clusters —
an "original" and a "recovery" — to demonstrate that breaking one doesn't harm the other.
It thinks in terms of whole dependency *maps* rather than a single application, and can
answer richer questions: *if these five things fail, what's the total damage, and at which
stage of recovery?* It has its own careful safety model — including cluster addresses
hardcoded at build time, so it physically cannot be pointed at a different cluster — and
it refuses to touch any resource whose name contains "prod".

Its test data is deliberately booby-trapped: the sample dependency map contains
dependencies explicitly marked **hidden**, with notes describing the failure they'd cause.
It's a practice dummy with a real problem planted inside, so you can verify the engine
finds it.

**The prototype** is a second, more ambitious design: clone the application into a sealed
copy, cut every external connection, and score how similar the clone is to the original
across six weighted dimensions. It's interesting. It is also **not deployed and not
referenced by anything** — the dashboard has never heard of it.

I'm flagging that clearly for a specific reason. If someone presented that prototype as
shipping software, they'd be doing the exact thing this product exists to catch: claiming
more than the evidence supports. And it has two honest weaknesses — it forgets everything
when restarted, and it contains a safety check named
`noSecretValuesCarriedForward` which does not actually verify that no secret values were
carried forward. A check named after a guarantee it doesn't provide is the purest possible
example of the disease.

**So when you explain this project: lead with the product.** Mention the field demo as
proof it works at scale. Describe the prototype as a prototype.

---

## Part 8 — What it cannot tell you

Any honest tool has a list like this. Here's the whole one, stated before anyone finds it.

**1. It cannot tell you your data survived.** It proves the application came back. It
cannot prove the information inside is correct or complete. It writes `UNKNOWN`, every
time, on purpose.

**2. It only sees dependencies that are written down.** If a connection is buried in
compiled code rather than declared in a recipe, it is invisible here. The dashboard says
so before you trust the map.

**3. Reading a file will never be worth more than 50 out of 100.** Not configurable. If
you want a high number, you have to actually run the test.

**4. Proof expires in an hour.** Yesterday's evidence is not today's evidence.

**5. The prototype is a prototype.** See Part 7.

**6. There is one piece of code with a possible flaw that was left alone.** In the report
builder, one value is used without a safety check while its neighbours all have one. It
*looks* wrong. But nobody could demonstrate a real situation where it actually breaks — so
it was **deliberately not "fixed."** Changing code on a hunch is how you introduce the bug
you were imagining. The house rule is: prove the defect first, then fix it. It's written
down in the repository, and it applies even when leaving something alone looks careless.

---

## Part 9 — Explaining it to someone else

Three versions, depending on how long you've got.

### If you have thirty seconds

> Everyone checks whether systems are running. Nobody checks whether they could *come
> back* if the country were cut off. This breaks an application on purpose, watches whether
> it actually recovers, and records what it genuinely saw — with a confidence score capped
> by *how* it found out. Reading a file gets you 50 out of 100. Actually watching it get
> you 100. Where it can't know, it writes UNKNOWN.

### If you have two minutes

Tell the reboot story. It lands every time:

> A country loses its external connections. For hours, everything is fine — every
> dashboard green, every audit passing. Then one server reboots, and the hospital system
> doesn't come back. Why? Because modern software self-heals by fetching a fresh sealed
> copy of itself from a warehouse — and that warehouse was in another country. The
> dependency was completely invisible while things were working, because it's only used
> during recovery.
>
> That's what this finds. It maps what an application declares it depends on, then — behind
> thirteen safety checks, and only on a system that has explicitly opted in — it makes the
> warehouse unreachable and watches what actually happens. Then it puts everything back.
>
> You get a before and an after, both witnessed. Not a plan. Not an assurance. Evidence,
> with an expiry date.

### If you have ten minutes

Walk through Maya's week: Monday the map, Tuesday the rehearsal, Wednesday the real test,
Thursday the second opinion, Friday the proof the fix worked. Then land on the two details
people remember —

- **The confidence ceilings.** Hearsay 50, rehearsal 70, eyewitness 100, enforced in code.
- **`UNKNOWN`.** The tool refuses to claim the data is fine, because it didn't check.

Then close with the line the whole thing is built on:

> **Never state more confidence than the evidence supports.**

---

## Glossary

Every technical term used above, in plain English.

| Term | What it means |
| --- | --- |
| **Container image** | A sealed box containing an application and everything it needs to run. Identical everywhere it's opened. |
| **Registry** | The warehouse where those boxes are stored and fetched from. |
| **Kubernetes** | The system that runs the boxes and keeps the right number of copies alive, replacing any that fail. |
| **Cluster** | A group of machines that Kubernetes manages together. |
| **Namespace** | A labelled compartment inside a cluster, used to keep different teams and environments apart. |
| **Deployment** | The instruction that says "keep this many copies of this application running." |
| **Pod** | One running copy. |
| **Manifest** | The written recipe describing what should exist. Kubernetes reads it and makes reality match. |
| **Readiness probe** | A health question the application answers for itself: "am I ready to receive work?" |
| **Rollout** | The process of replacing running copies with new ones, one at a time. |
| **`kubectl`** | The standard command-line tool for talking to Kubernetes. |
| **RTO** | Recovery Time Objective — how fast it must be back. |
| **RPO** | Recovery Point Objective — how much recent data may be lost. |
| **Hash** | A short fingerprint derived from content. Change one character and the fingerprint changes completely. Used to prove nothing was altered. |
| **Sovereignty / data residency** | The requirement that data and systems stay within a country's borders and under its laws. |
| **Under exclusion** | While cut off from the outside world. |
| **Evidence** | A single recorded observation: what was checked, what was seen, how it was found out, how confident that makes us, and when it expires. |

---

## Where to go next

- **[`ARCHITECTURE.md`](ARCHITECTURE.md)** — the reference manual. Component diagrams, the
  full API, every guard clause, class and file names, and the complete technical sequences.
- **[`../README.md`](../README.md)** — how to run it on your own machine. It starts in the
  safe mode by default: simulation only, no cluster contact, no AI. Getting it to touch
  anything real takes several deliberate steps, and that's on purpose.
