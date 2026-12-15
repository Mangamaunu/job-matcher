# job-matcher

A Spring Boot + Spring AI service that reads job vacancies with Claude:

- `POST /api/vacancies/parse` turns a vacancy text into a structured `Vacancy`: title, company, location, work
  format, grade, salary, required and nice-to-have skills, languages and relocation.
- `POST /api/vacancies/match` assesses how well a vacancy fits a candidate profile. The model calls two tools,
  `getCandidateProfile()` and `parseVacancy(text)`, and answers with a 0–100 score, matched skills, gaps, red flags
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
- **Tool calling.** `/match` runs the tool loop itself instead of leaving it to Spring AI's tool advisor: it executes
  the tools the model asks for with `ToolCallingManager`, at most 5 model calls per attempt, so the loop is visible
  in the logs and testable with a mocked model.
- **Prompts** live in `src/main/resources/prompts/*.st`, not in Java code.
- **Candidate profile** is a YAML file, read and validated at startup.

| Package     | Content                                                                    |
|-------------|----------------------------------------------------------------------------|
| `vacancy`   | `Vacancy` model, `VacancyParser`, `VacancyController` (both endpoints)      |
| `match`     | `MatchResult` model, `MatchService` (tool loop), `QuoteVerifier`            |
| `profile`   | `CandidateProfile` and its YAML repository                                  |
| `tools`     | `VacancyTools`: the two `@Tool` methods                                     |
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

Takes about 30 seconds: the model first calls both tools (the parse inside `parseVacancy` is a model call of its
own), then answers. Shortened response for a Senior LLM Engineer research role and a backend engineer's profile:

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
| 502    | Anthropic failed, returned nothing, or `/match` needed more than 5 model calls | `providerStatus` for API errors, e.g. 429 |

## Tests

```bash
./mvnw verify
```

Runs 135 tests without network access: the model is a mocked `ChatModel` everywhere. They cover the parser's
validation and retry, the `/match` tool loop and its cap, the quote check, the request schema, the profile loading,
the prompt templates, both endpoints' status codes, the eval scoring, and the offline eval below.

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
