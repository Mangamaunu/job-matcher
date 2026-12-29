# job-matcher

A Spring Boot + Spring AI service that reads job vacancies with Claude:

- `POST /api/vacancies/parse` turns a vacancy text into a structured `Vacancy`: title, company, location, work
  format, grade, salary, required and nice-to-have skills, languages and relocation.
- `POST /api/vacancies/match` assesses how well a vacancy fits a candidate profile. The service parses the vacancy,
  loads the profile and gives both to the model, which answers with a 0–100 score, matched skills, gaps, red flags
  and a recommendation. Every finding quotes the vacancy, and the service checks that each quote really occurs in it.
- A dataset of 15 real AI/LLM engineering vacancies with hand-checked labels, and a field-level accuracy eval that
  runs offline in every build and live against the model on demand.

## How it works

- **Structured output.** Both endpoints use the provider's native structured output: the JSON schema of the answer
  type goes to Anthropic with the request. The schema is generated from the Java records, with `$defs` inlined
  because Anthropic rejects `$ref` to them.
- **Validation and one retry.** Each answer is checked with Bean Validation, and `/match` answers also with the quote
  check. If anything fails, the model gets its answer back with the list of errors and one chance to fix them. If the
  second answer still fails, the endpoint returns 422 with the errors.
- **A workflow, not an agent.** `/match` always takes the same steps, so the service runs them itself: it parses the
  vacancy with the same parser as `/parse`, then puts the profile, the parsed fields and the vacancy text into one
  prompt. An earlier version gave the model tools instead; see
  [Why `/match` no longer uses tools](#why-match-no-longer-uses-tools).
- **Limits per request.** `/match` makes at most 4 model calls: the parse and the match, each with its one retry.
  Both endpoints run within a deadline, 60 s by default: the work runs on a virtual thread, and when the deadline
  passes the client gets 504 and the work is interrupted. An advisor on every `ChatClient` also refuses model calls
  after the deadline, since an HTTP call already under way may not stop on interrupt; that call ends at the Anthropic
  client's own 60 s timeout. Tomcat serves requests on virtual threads too, so a request waiting for the model holds
  no platform thread.
- **Prompts** live in `src/main/resources/prompts/*.st`, not in Java code.
- **Candidate profile** is a YAML file, read and validated at startup.

| Package     | Content                                                                    |
|-------------|----------------------------------------------------------------------------|
| `vacancy`   | `Vacancy` model, `VacancyParser`, `VacancyController` (both endpoints)      |
| `match`     | `MatchResult` model, `MatchService` (parse, then match), `QuoteVerifier`    |
| `profile`   | `CandidateProfile` and its YAML repository                                  |
| `llm`       | shared structured-output converter that keeps the model's raw answer        |
| `prompt`    | `Prompts`: loads the templates                                              |
| `web`       | `ApiExceptionHandler`: errors as `ProblemDetail`                            |

Versions: Java 25, Spring Boot 4.2.0, Spring AI 2.1.0, Maven wrapper (no Maven install needed).

## Setup

You need Java 25 and an Anthropic API key.

Put the key in a `.env` file in the project folder. The file is git-ignored.

```properties
ANTHROPIC_API_KEY=sk-ant-...
```

| Variable / property                    | Default                            | Meaning                                         |
|----------------------------------------|------------------------------------|-------------------------------------------------|
| `ANTHROPIC_API_KEY`                    | –                                  | required                                        |
| `ANTHROPIC_MODEL`                      | `claude-sonnet-5-5`                | Claude model for both endpoints                 |
| `job-matcher.profile-path`             | `classpath:profile/candidate.yaml` | candidate profile, e.g. `file:/path/to/me.yaml` |
| `job-matcher.request-timeout`          | `60s`                              | deadline for a whole `/parse` or `/match`       |
| `spring.ai.anthropic.timeout`          | `60s`                              | timeout of one HTTP call to Anthropic           |

The model runs with a 4096-token answer limit. There is no temperature setting: the current Anthropic API rejects
sampling options, so answers can differ slightly between runs.

### Candidate profile

`/match` compares vacancies with the profile in `src/main/resources/profile/candidate.yaml`. To use your own, point
`job-matcher.profile-path` at another file of the same shape:

```yaml
name: Jane Doe
headline: Backend engineer        # optional
location: Barcelona, Spain        # optional
yearsOfExperience: 8
targetGrade: SENIOR               # INTERN, JUNIOR, MIDDLE, SENIOR, LEAD, PRINCIPAL
skills: [Java, Kafka, Kubernetes]
languages:
  - language: English
    level: C1
experience:
  - company: Acme
    role: Engineer
    period: 2020 - Present
    highlights: [Built APIs]
education:
  - institution: UPC
    degree: MSc Computer Science
    period: 2010 - 2012          # optional
preferences:
  workFormats: [REMOTE, HYBRID]   # OFFICE, HYBRID, REMOTE
  relocation: true
  minSalary:                      # optional
    amount: 90000
    currency: EUR
    period: YEAR                  # HOUR, DAY, MONTH, YEAR
```

Unknown keys and invalid values stop the application at startup, with the path of each error in the message.

## Running

```bash
set -a; source .env; set +a
./mvnw spring-boot:run
```

The service listens on port 8080. `GET /actuator/health` reports its status.

Both endpoints take the vacancy text as JSON, `{"text": "..."}`, up to 50,000 characters. With `jq`, a text file
can be sent as is:

```bash
jq -Rs '{text: .}' vacancy.txt | curl -s localhost:8080/api/vacancies/parse \
  -H 'Content-Type: application/json' --data @-
```

### `POST /api/vacancies/parse`

Takes a few seconds (4–7 s in our runs). A response for the Lexroom vacancy of the eval dataset:

```json
{
  "title": "Senior AI Engineer",
  "company": "Lexroom",
  "location": "Barcelona, Spain",
  "workFormat": "HYBRID",
  "grade": "SENIOR",
  "salary": { "min": 70000, "max": 100000, "currency": "EUR", "period": "YEAR" },
  "requiredSkills": ["ML pipelines", "Python", "LLM research", "Deep learning", "Full-text search",
                     "Vector databases", "Large-scale retrieval systems"],
  "niceToHaveSkills": ["MLOps", "Pre-training LLMs", "Deploying large-scale models"],
  "languages": [{ "language": "English", "level": "fluent" }, { "language": "Italian", "level": null }],
  "relocation": null
}
```

A field the vacancy doesn't state is `null`; a list with nothing in it is `[]`.

### `POST /api/vacancies/match`

```bash
jq -Rs '{text: .}' vacancy.txt | curl -s localhost:8080/api/vacancies/match \
  -H 'Content-Type: application/json' --data @-
```

Takes about 12 seconds: two model calls, the parse and then the match. Shortened response for a Senior LLM Engineer research role and a backend engineer's profile:

```json
{
  "score": 10,
  "matchedSkills": [
    { "point": "Mandatory: Kubernetes. The candidate has production Kubernetes/OpenShift experience, though not for GPU training.",
      "quote": "on multi-node clusters with Slurm/K8s" }
  ],
  "gaps": [
    { "point": "Mandatory: strong PyTorch, including model code, custom losses and parallelism configuration. The profile lists only general Python and no PyTorch or ML frameworks.",
      "quote": "Strong PyTorch. You are comfortable working below library level: model code, custom losses, parallelism configuration." }
  ],
  "redFlags": [
    { "point": "The vacancy requires fluent English, but the candidate's English is B2, which is below the required level.",
      "quote": "Strong debugging and communication skills. Fluent English." }
  ],
  "recommendation": "SKIP",
  "recommendationRationale": {
    "point": "The role needs 4+ years of hands-on LLM training and post-training experience, and the candidate's background is Java/Go backend engineering with no ML training, so most mandatory requirements are unmet.",
    "quote": "Senior: 4+ years of hands-on experience training or post-training transformer models."
  }
}
```

`recommendation` is `APPLY`, `APPLY_WITH_CAVEATS` or `SKIP`.

### Errors

Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) `ProblemDetail` responses.

| Status | When                                                          | Body                                                   |
|--------|---------------------------------------------------------------|--------------------------------------------------------|
| 400    | blank or too long `text`, missing or malformed JSON           | `errors`: e.g. `["text: must not be blank"]`           |
| 422    | the model's answer is still invalid after the one correction  | `errors`: e.g. `["gaps[0].quote: not found in the vacancy text; copy the passage exactly"]` |
| 502    | Anthropic failed or returned nothing                          | `providerStatus` for API errors, e.g. 429              |
| 504    | the request took longer than `job-matcher.request-timeout`    | –                                                      |

## Tests

```bash
./mvnw verify
```

Runs 265 tests without network access: the model is a mocked `ChatModel` everywhere. They cover the parser's
validation and retry, the `/match` workflow and its limit of 4 model calls, the request deadline (timeout, interrupt,
no model calls after it, virtual threads), the quote check, the request schema, the profile loading, the prompt
templates, both endpoints' status codes, the eval scoring, the experiment harness, and the offline eval below.

## Eval

The dataset is in `src/test/resources/eval`: 15 real AI/LLM engineering vacancies in Barcelona or remote in the EU
(`vacancies/`), each with a hand-checked label of what `/parse` should return (`expected/`). The
[eval README](src/test/resources/eval/README.md) describes the vacancies and the labelling guide.

The eval parses each vacancy and scores every field against its label: exact match for enums, relocation and the
salary parts; normalised text for title, company and location (the same city counts); F1 on normalised names for
the skill lists and languages. The overall accuracy is the mean over the 13 fields. Both modes write the full
report, with every difference, to `target/eval-report.md` and fail below 85% overall.

- **Offline**, part of `./mvnw verify`: replays the model answers recorded in `eval/recorded/` through the real
  parser, validation and retry included. It is deterministic and needs no key.
- **Live**, excluded by default: calls the model (15 parses, about a minute).

  ```bash
  set -a; source .env; set +a
  ./mvnw test -Dsurefire.excludedGroups= -Dgroups=eval
  ```

  Add `-Deval.record=true` to save the new answers as the recordings for the offline eval.

### Latest results

claude-sonnet-5-5, 2026-12-15: **89.0% overall**, all 15 vacancies valid on the first answer.

| Field                                               | Accuracy |
|-----------------------------------------------------|---------:|
| workFormat                                          |   100.0% |
| title, company, location                            |    93.3% |
| salary min, max, period; relocation                 |    93.3% |
| grade, salary currency                              |    86.7% |
| languages (F1)                                      |    83.3% |
| required skills (F1)                                |    79.3% |
| nice-to-have skills (F1)                            |    67.5% |

The most common mistakes:

- **Optional languages listed as required** (4 vacancies). `Vacancy` has no way to mark a language as optional, so
  "Spanish is a plus" ends up next to the required ones.
- **Skill lists** differ from the labels mostly in granularity and naming ("LLM research" against "LLM"), which a set
  comparison of names counts as wrong.
- **Guessed values** the prompt forbids: a MIDDLE grade from years of experience (2 vacancies), EUR for a salary
  without a currency, `relocation: false` where relocation isn't mentioned.
- **One unusual salary format**, "5.100.00 – 6.800.00 EUR gross" per month, was missed entirely.

## Why `/match` no longer uses tools

The first version gave the model two tools, `getCandidateProfile()` and `parseVacancy(text)`, and let it call them.
But tool arguments are generated by the model, so to call `parseVacancy` it had to write the whole vacancy out again
as output tokens, the slowest and most expensive kind: on Sonnet output costs 5 times as much as input. Nothing
checked that the copy was faithful either; the model could shorten or "fix" the text before it was parsed.

The steps of `/match` are always the same, so they don't need an agent. Now the service parses the vacancy itself
and puts the parsed fields and the profile into the prompt; the model only compares. Measured with
`MatchBenchmarkTest` on the 15 vacancies of the eval dataset, one match each, claude-sonnet-5-5, 2026-12-28:

| Per match, mean               | Tools (before) | Workflow (after) |
|-------------------------------|---------------:|-----------------:|
| Time                          |         23.9 s |           11.8 s |
| Time, min–max                 |    20.1–35.4 s |       9.4–17.6 s |
| Model calls                   |              3 |                2 |
| Input tokens                  |         17,955 |           10,953 |
| Output tokens                 |          3,750 |            1,674 |
| Cost                          |        $0.073 |           $0.039 |

Twice as fast and about half the cost. Before, the first call only asked for the tools and took 9.2 s, writing
1,733 output tokens on average, almost all of them the copied vacancy; then the parse (2.8 s) and the answer
(11.9 s), which got the whole conversation again as input. In this run the model copied every vacancy exactly
(15 of 15), so the risk didn't show; now it can't happen at all. No match needed the correction retry in either
run. To rerun (about 4 minutes, $0.60):

```bash
set -a; source .env; set +a
./mvnw test -Dsurefire.excludedGroups= -Dgroups=benchmark -Dbenchmark.label=after
```

## Experiments

Three experiments compare the parser's configuration with variants that each change one thing: how the JSON schema
reaches the model, worked examples in the system prompt, and the rule against inventing values. claude-sonnet-5-5,
2026-12-17, 15 vacancies × 3 runs per variant (4 variants, 180 parses), 188 model calls, $2.39. Raw results are not
kept in the repository; to rerun (about 7 minutes):

```bash
set -a; source .env; set +a
./mvnw test -Dsurefire.excludedGroups= -Dgroups=experiment \
  -Dexperiment.variants=baseline,prompt,few-shot,no-rule -Dexperiment.runs=3
```

It writes `parses.jsonl`, a field report per run, `summary.md` and `run.md` to `target/experiments/<date>/`.
Accuracies below are the overall field accuracy of the eval, as mean (min–max) over the 3 runs.

### 1. Native structured output vs JSON requested in the prompt

Native: the schema goes to the API, which constrains the answer to it (the default). Prompt: Spring AI appends the
schema and "Your response should be in JSON format" to the user message. Counts are out of 45 parses, per run in
brackets; "unreadable" and "invalid" count first answers, and the retry decides "fixed".

| Mode | Unreadable | Invalid | Fixed by the retry | Not fixed | Fenced | Accuracy | Mean time |
|---|---:|---:|---:|---:|---:|---:|---:|
| native | 0 (0 · 0 · 0) | 0 | 0 | 0 | 0 | 90.7% (89.2–92.4%) | 2.3 s |
| prompt | 8 (2 · 3 · 3) | 0 | 8 | 0 | 0 | 94.5% (94.0–95.0%) | 2.6 s |

Native output never produced an unreadable answer. Asking for JSON in the prompt did in 8 of 45, always the same way:
the model wrote a complete JSON object, corrected itself in prose ("Wait — Spanish is stated as a plus, so it should
not be listed as a required language. Corrected output:") and wrote a second one. The retry fixed all 8. Every
correction was about a language rule; native output leaves no room for one. No answer came in a code block, so
Spring AI's cleaning of fences was never needed.

Prompt mode scored higher, and the run ranges don't overlap. The difference is spread over several vacancies: native
output guessed a grade no seniority word supports (2 vacancies, every run), left out a stated salary (1 vacancy, 2
runs) and a stated location (1 vacancy, every run). Prompt mode did worse on the languages of 2 vacancies and on one
location. The runs don't show why. With 15 vacancies this is a lead worth following up, not proof that prompt mode extracts better.

### 2. Zero-shot vs few-shot

Few-shot adds two worked examples to the system prompt: vacancies from outside the dataset (Elastic, Preply) with
their expected JSON. Fields that changed:

| Field | Zero-shot | Few-shot |
|---|---:|---:|
| grade | 86.7% (86.7–86.7%) | 60.0% (60.0–60.0%) |
| languages | 86.7% (86.7–86.7%) | 88.9% (88.9–88.9%) |
| required skills | 77.4% (77.0–77.9%) | 75.5% (75.0–76.0%) |
| location | 91.1% (86.7–93.3%) | 93.3% (93.3–93.3%) |
| salary min, max, period | 95.6% (93.3–100.0%) | 93.3% (93.3–93.3%) |
| **Overall** | **90.7% (89.2–92.4%)** | **88.3% (87.9–88.6%)** |
| Input tokens per parse | 4,437 | 6,569 |

The examples made the parser worse overall, with run ranges apart, at 48% more input tokens. They helped a little
with an error kind they were chosen for, a language that is only "a plus" listed as required: fixed for 1 of the 3
vacancies with it. But few-shot filled in a
grade for 4 more vacancies whose text states only years of experience, which the prompt forbids; likely because both
examples have a grade, so neither shows the field left out. No skill or language was copied from the examples into
another vacancy. The examples were picked for the errors of the first eval run, so gains on those errors may be
optimistic for this dataset.

### 3. Salary hallucinations with and without the "don't invent" rule

The no-rule variant removes from the system prompt the general rule against guessing and the salary rules that say to
leave out an amount, part or period the vacancy doesn't state. 11 vacancies have no salary.

| | With the rule | Without |
|---|---:|---:|
| Invented salary, of 33 | 0 (0 · 0 · 0) | 0 (0 · 0 · 0) |
| Invented min, max or period, of 45 | 0 | 0 |
| Invented currency, of 45 | 3 (1 · 1 · 1) | 3 (1 · 1 · 1) |
| Accuracy | 90.7% (89.2–92.4%) | 89.5% (87.2–91.5%) |

Without the rule the model invented no salary either. The only invented part, in both variants and every run, is EUR
for a vacancy that says "salary: 45k-55k per year" with no currency, guessed from its location in Barcelona. No
amount was invented or misread from another number in the text. Other fields stayed within run-to-run variation,
except nice-to-have skills (76.7% → 70.9%). On this dataset the rule makes no measurable difference; it costs about 90
input tokens.

### Proposed decisions

None of the first three is applied; the parser's defaults are unchanged, so the offline eval's recordings and its 85%
threshold stay as they are.

- **Keep native structured output for now, and find out why it scored lower.** It is the only mode that never
  needed a retry, while prompt mode took 8 extra calls and about 20% more input tokens. But prompt mode's higher
  accuracy is outside the run ranges, so it deserves a follow-up: look at why native output guesses a grade and drops
  a stated salary or location, then repeat the comparison on more vacancies before switching.
- **Don't adopt few-shot with these examples.** If worked examples are tried again, the pair should include a vacancy
  without a seniority word and with the grade left out, and the comparison should be rerun.
- **Keep the "don't invent" rule.** It made no measurable difference here but costs about 90 tokens and says what
  the labels expect. A variant without the schema's "null if no salary is mentioned" as well isn't worth the harness
  change: without the rule the model still invented nothing to compare against.
- **Fix the borrowing check to treat a hyphen like a space**, so that "open-source" matches "Open source"; it reported
  one false borrowing in this run. Done: rerun on this run's parses, the check no longer reports it.

### Caveats

- 15 vacancies; differences inside the run ranges are not measurable.
- No temperature control: the API rejects sampling options for this model, so runs vary by themselves.
- One model; other models may react differently.
- Experiment 3: the JSON schema also describes the salary as "null if no salary is mentioned", and native output sends
  the schema with every request. Both variants keep that description, so the experiment measures the prompt rule on
  top of it.
