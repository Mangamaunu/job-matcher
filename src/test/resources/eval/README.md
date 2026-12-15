# Vacancy parsing eval dataset

15 real AI/LLM engineering vacancies, Barcelona or EU-remote, each with a hand-made label of what
`POST /api/vacancies/parse` should return. The field-level accuracy eval compares the parser's output with these
labels.

## Layout

| Folder         | Content                                                                                    |
|----------------|--------------------------------------------------------------------------------------------|
| `vacancies/`   | `NN-company.txt`: the posting text                                                          |
| `expected/`    | `NN-company.yaml`: the label, same shape as `Vacancy`                                       |
| `recorded/`    | `NN-company.json`: recorded model answers that the offline eval replays (added in phase 10) |

A vacancy file has three parts:

1. Line 1: `# source: <link> | retrieved: <date>`. This is not part of the posting and must be stripped before the
   text goes to the parser.
2. A header block copied from the posting's header card (`title:`, `company:`, `location:`, `workplace type:`, and
   `salary:` where the card shows one). It is part of the posting text.
3. The description as published.

## Dataset

| #  | Company              | Grade     | Work format | Salary                 | Notable                                        |
|----|----------------------|-----------|-------------|------------------------|------------------------------------------------|
| 01 | Multiverse Computing | SENIOR    | HYBRID      | –                      | relocation package; Spanish only preferred     |
| 02 | Space Inch           | –         | REMOTE      | 5,100–6,800 EUR/month  | EU-only remote; B2B contract                   |
| 03 | Lifebit              | –         | REMOTE      | 65–90k EUR/year        | remote within Spain                            |
| 04 | HappyScribe          | –         | HYBRID      | –                      | very short requirement list                    |
| 05 | Siemens              | LEAD      | HYBRID      | –                      | evaluation and AI security rather than building |
| 06 | haddock              | –         | HYBRID      | –                      | Spanish required                               |
| 07 | Logicalis Spain      | JUNIOR    | HYBRID      | –                      | posting written in Spanish                     |
| 08 | SmartAssets          | LEAD      | HYBRID      | –                      | English and Spanish, no level                  |
| 09 | Applus+ Laboratories | LEAD      | OFFICE      | –                      | on-site, outside Barcelona city                |
| 10 | Visium               | PRINCIPAL | HYBRID      | –                      | –                                              |
| 11 | Robert Walters       | –         | HYBRID      | 45–55k, no currency    | agency, client not named                       |
| 12 | Impress              | –         | HYBRID      | –                      | –                                              |
| 13 | Qonto                | SENIOR    | HYBRID      | –                      | stack listed but not required                  |
| 14 | Lexroom              | SENIOR    | HYBRID      | 70–100k EUR/year       | –                                              |
| 15 | AXA Partners         | LEAD      | OFFICE      | –                      | work format not stated                         |

Not covered, because no suitable Barcelona or EU-remote AI posting was found: a currency other than EUR, a grade
named mid-level, and a posting that says relocation is not offered.

## Labelling guide

The labels follow the rules in `src/main/resources/prompts/vacancy-parse-system.st`, so the eval measures how well
the model follows them. The rules below settle the cases those rules leave open. A field that the posting doesn't
state is written as `null`, a list with nothing in it as `[]`.

### title, company

- `title`: from the header card. Gender markers and location or work-format suffixes are removed
  (`Senior AI Engineer (BCN)` → `Senior AI Engineer`, `AI Engineer - Remote (Spain)` → `AI Engineer`). Other
  suffixes stay (`AI Engineer (B2B)`).
- `company`: as written, without additions such as the accelerator batch (`haddock (YC W22)` → `haddock`). For an
  agency that doesn't name its client, the agency (11).

### location

- `City, Country` without the region (`Barcelona, Catalonia, Spain` → `Barcelona, Spain`). Only what the posting
  states: 01 says only `Barcelona`, so the label has no country.
- For a remote role, the region the posting allows (`EU`, `Spain`), not the header card's city.

### workFormat, grade

- `workFormat`: as in the prompt. A posting that says nothing about remote or hybrid work is `OFFICE` (15). A choice
  between remote and an office is the most remote option (02).
- `grade`: only from seniority words. A seniority word in the title wins over one in the text (09: title "AI Lead",
  text "senior engineering role" → `LEAD`). Years of experience don't count (02, 04 and 11 have none).

### salary

- Base salary only, in full numbers, with the period only when stated. A salary without a currency keeps
  `currency: null` (11).

### requiredSkills, niceToHaveSkills

- Only what the posting presents as a requirement or as a plus. Responsibilities ("What you'll do") and a
  description of the company's stack ("Our stack", "Stack") are not requirements, even when they name tools.
- One item per technology, tool, framework, method or technical domain, under its common name (`Kubernetes`, `RAG`,
  `LLM evaluation`, `scikit-learn`).
- Alternatives are listed one by one: "Python, Go, Java, or Rust" gives four items, "Claude Code, Cursor, Codex or
  similar" three.
- Examples in parentheses are listed. The category is listed too when it is a skill in its own right ("distributed
  training (FSDP, DeepSpeed or Megatron-LM)" → `Distributed training`, `FSDP`, `DeepSpeed`, `Megatron-LM`).
- Left out: years of experience, degrees, soft skills, generic engineering qualities ("debugging", "code quality",
  "problem-solving") and human languages.
- A requirement qualified by "ideally", "preferably" or "a strong plus" is nice-to-have for that part
  (09: "cloud environments, preferably Azure" → `Cloud` required, `Azure` nice-to-have).
- A skill in both lists is required only.
- Skills from a posting in another language are written in English (07).

### languages

- Only languages the posting requires. Languages that are "a plus" or "preferred" are left out, because the model has
  no field to mark them as optional (01, 10, 12, 14, 15).
- `level` as stated (`fluent`, `C1`, `professional`), or `null` when no level is given (08).
- A language mentioned only as a description of the team, not as a requirement, is left out (04: "International &
  English-fluent").

### relocation

- `true` only for relocation support or a package (01). Visa sponsorship alone doesn't count. `null` when relocation
  isn't mentioned.

## Reviewing the labels

The task asks for manual labels. The labels were drafted by Claude from the rules above and reviewed and accepted by
hand on 2026-12-15. When you change a label later, check it against the posting and this guide; when the change
alters a rule, update the guide too.
