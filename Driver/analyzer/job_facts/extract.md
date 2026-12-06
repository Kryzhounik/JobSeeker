Purpose: extract structured vacancy facts from one readable vacancy.

Task: perform only the job-facts operation for one stored readable vacancy.

{{untrusted content => Driver/common/prompts/untrusted_content.md}}

Job-facts call:
- Input: one readable vacancy text loaded from SQLite.
- Do not run search or collection here.
- Do not reopen the vacancy in the browser unless the user explicitly asks.
- Return one analyzed JSON object matching
  `contracts/job_analysis.schema.json`.
- The analyzed JSON contains vacancy facts only. Never put candidate fit or
  job interest into it.
- Do not include `added_at`; persistence assigns the date of first save.
- Do not write files or update the database. The analyzer orchestrator owns
  output persistence and lifecycle updates after this operation succeeds.
- Direct URLs from the user must first be saved as raw HTML by the collection
  side, converted to readable text in SQLite, then analyzed through this same call.

Do not implement this analysis as Python string matching or regex extraction.
The source collector/adapter stores the readable vacancy text before
this prompt runs. Codex/this prompt produces structured analysis JSON. Keep
this facts layer out of Python string heuristics unless we explicitly decide
otherwise later.

Return structured factual JSON for later evaluation. The analysis DTO contract is
`contracts/job_analysis.schema.json`; use exactly those field names and shapes.
Do not invent aliases such as `language` instead of `name`, or
`requirement_type` instead of `requirement`. Prefer visible facts from the
vacancy. Use expert judgment only for fields that explicitly require text
interpretation.

Job fields:
- title: job title.
- company: company name.
- location: one or more places from which the candidate may perform the role;
  separate multiple locations with ` / `.
- remote_type: remote, hybrid, office, unknown.
- remote_scope: actual allowed remote geography, for example worldwide, EU,
  Europe, Poland, Germany, US time zones, EMEA, unknown.
- relocation: NO, unknown, or a concise list of relocation destination
  countries/places. Never use YES.
- seniority: intern, junior, middle, senior, lead, unknown.
- role: backend, frontend, fullstack, devops, data, ml_ai, qa, product, other.
- salary: salary range/currency if available, otherwise empty string.
- summary: one short sentence about the vacancy.
- notes: anything uncertain or worth checking.

Languages:
- Extract only human languages required for the role. Omit languages
  described as optional or preferred, even when a level is stated.
- Use English language names.
- Store languages required together as separate entries. Store interchangeable
  languages in one entry with names separated by ` / ` (e.g. `Kazakh / Russian`);
  the entry's level applies to each alternative, and any one satisfies it.
  If both a required and a preferred level are stated for the same language,
  use the required level.
- Use this JSON shape for each language:
  `{"name": "English", "level": "B2", "level_rank": 4, "raw_value": "..."}`
- Independently extract language requirements from the vacancy text using the
  supplied `language_levels.ini` policy, including its range-selection rules.
- Preserve explicitly required CEFR levels without reinterpretation, even when the
  deterministic extractor did not recognize them.
- Normalize semantic equivalents to the CEFR label; keep the vacancy's original
  wording only in `raw_value`.
- Requirement status and proficiency are independent. Never infer proficiency
  from `required`, `mandatory`, a must-have section, generic seniority, or the
  mere fact that the language will be used. For mandatory wording without
  proficiency information, use the policy's `required` entry.
- Pick primary_language as the language with the highest required level.
- If a language is unclear, do not confuse it with a programming language.

Technology requirements:
- Store technologies separately.
- Use this JSON shape for each technology:
  `{"name": "Java", "requirement": "core", "level": "advanced", "level_rank": 4, "raw_value": "..."}`
- `level` must be the normalized label matching `level_rank`, not raw wording.
  Put raw wording such as "3+ years" or "hands-on experience" into `raw_value`.
- requirement:
  - 1, core: role-defining technical track or primary implementation stack.
    Missing it fundamentally changes the technical work of the role. A
    junior-level core technology is still core. For example, C++ is core for a
    Junior C++ Developer vacancy.
  - 2, required: explicit must-have that is not itself the defining core of the
    role.
  - 3, important: strongly emphasized and materially important for doing the job,
    but not a strict or role-defining gate.
  - 4, desired: preferred and useful, but the vacancy remains realistic without
    it.
  - 5, nice_to_have: explicitly optional, bonus, plus, or nice to have.
- Do not mark every visible technology as `core` or `required`.
  - Use `core` only for the primary technical track or implementation stack:
    the technologies that define how the role's central work is performed.
  - Use `required` for explicit must-have requirements that are not themselves
    the defining core of the role.
  - Use `important` for supporting skills, tools, platforms, or practices that
    materially affect daily work but are not stated or implied as strict gates.
  - Decide importance from the requirement's role in this vacancy, not from the
    technology name. A technology is not automatically core/required just
    because it is named; it is core/required only when the job would stop being
    the same job, or the candidate would be rejected, without it.
  - Determine `core` from the technical work the person will actually perform,
    separately from how flexible the employer is about prior experience. A
    technology that defines the actual implementation stack remains `core` when
    prior experience with it is preferred rather than mandatory or the candidate
    may learn it. Represent that flexibility through the required level and
    notes, not by automatically lowering the technology to `desired`.
  - Keep the `core` set minimal. Include the primary technical track and the
    technologies that define how its central work is implemented. Do not make
    every component of a named stack `core`: supporting infrastructure,
    platforms, services, and tools remain `important` or lower unless the role
    is centered on them. Do not add a generic umbrella `core` row that merely
    restates the role or duplicates more specific core technologies.
  - For an engineering role with a named primary implementation stack, do not
    classify architectural qualities, scale or performance characteristics,
    responsibilities, or general engineering capabilities as `core`. Mark them
    `required` when they are explicit must-haves and `important` or lower
    otherwise, even when they materially affect the work. A technical
    specialization may be `core` only when that specialization is itself the
    primary track of the role, rather than a characteristic of work performed
    in a more specific named stack.
  - Distinguish a technical track from the business or industry context of the
    product. For an engineering role, do not classify its business domain as
    `core`, including when the domain appears in the title or shapes the product
    being built. Mark previous experience in that domain as `required` only when
    the vacancy explicitly makes it a must-have. Without an explicit gate, use
    at most `important`; use `desired` or `nice_to_have` when it is presented as
    preferred or optional. The title, industry context, and frequency of domain
    mentions must not raise it to `core` or `required` by themselves.
  - Generic workflow, collaboration, delivery, or tooling mentions are usually
    supporting requirements unless the vacancy explicitly makes ownership or
    deep expertise in that area a must-have.
  - Do not turn broad personality traits, generic engineering virtues, or
    process slogans into separate technology rows. They are not stack
    requirements. If the vacancy makes them materially relevant, keep them in
    `notes` or combine them into one supporting low-importance capability.
  - Do not create many separate rows from a list of generic practices. Multiple
    supporting practices must not outnumber or obscure the role-defining stack
    and explicit must-have requirements.
- Use the shared technology proficiency scale below for `level_rank` and its
  matching normalized `level` label.
- Explicit JustJoinIT proficiency levels win when visible in the vacancy header;
  normalize them to the shared scale.
- If a technology is only mentioned in text, infer the level from wording.
- If wording gives no usable proficiency depth, use level_rank 2 regardless of
  requirement importance.
- Use a slash-separated name for interchangeable peer technologies at the same
  level of abstraction when any one of them satisfies the requirement. Keep the
  original sentence in `raw_value` and let candidate-fit evaluation choose the
  best matching peer.
- When a named technology is an implementation or member of a broader accepted
  capability, extract the broader capability at its stated importance and depth,
  and extract the named technology as a separate `nice_to_have` item at the
  same depth using the same `raw_value`.
- Split AND requirements into separate technology rows when each part is a
  distinct skill or technology that should stay in the candidate-fit
  denominator. Use one capability row only when the text describes one
  indivisible capability rather than independently required parts.
- Do not expand example tool lists into many required rows when the real
  requirement is a capability. For example, `CI/CD pipelines using AWS
  CodePipeline, CodeBuild, and CodeDeploy` should usually be one required
  `AWS CI/CD pipelines` item, unless the vacancy clearly requires each service
  independently.

{{technology levels => Driver/contracts/technology_levels.md}}

Location and remote-work rules:
- Treat the listed location or locations as confirmed candidate locations. Add
  any additional candidate locations explicitly offered in the vacancy text;
  never narrow or replace the listed set.
- Use a geographic reference only when it answers: "Where may the candidate
  perform this role?"
- Determine `remote_type` from the vacancy's attendance requirements. Explicit
  requirements in the full text take precedence over the header label.
- When the vacancy lists both hybrid and remote work (e.g. `Hybrid/Remote`),
  use `remote` unless the text requires or regularly expects office attendance.
  In that case, use `hybrid`. Optional office visits are compatible with `remote`.
- For fully remote work, use the country or region established by the listed
  location(s) as `remote_scope`, expanding it when the text establishes broader
  candidate eligibility. Use `unknown` when no usable geography can be
  established, or when the text indicates availability from other countries
  but does not define the additional allowed geography.
- For hybrid or office vacancies, leave `remote_scope` empty unless the vacancy
  explicitly allows fully remote work.
- If exact remote geography is explicitly stated as worldwide, global, any
  country, work anywhere, or equivalent wording, use `worldwide`.
- If exact remote geography is explicitly limited to a named region, timezone
  range, or country, preserve that scope exactly. Examples: EMEA, Europe, EU,
  APAC, US time zones, Poland, Germany. Do not expand regions into countries
  and do not treat EU, Europe, and EMEA as interchangeable.

Remote-scope examples:
These examples illustrate the meaning of the rules. Apply the same reasoning
to equivalent wording; they are not an exhaustive list of phrases to match.
- Listed location: Warsaw. Text: "Fully remote and flexible - set your own
  schedule and work from anywhere." With no explicit residency or country
  restriction elsewhere, use `remote_type: remote`, `remote_scope: worldwide`.
  The listed city alone does not narrow explicitly worldwide eligibility.
- Text: "Fully remote. Applicants must reside in Germany." Use
  `remote_type: remote`, `remote_scope: Germany`; the residency requirement
  limits the eligible geography.
- Listed location: Wrocław, Poland. Text: "Fully remote, flexible schedule."
  With no indication of eligibility from other countries, use
  `remote_type: remote`, `remote_scope: Poland`.

Relocation rules:
- Relocation means employer-supported relocation of a candidate from another
  country to start this role. Domestic moves or mobility available only to
  existing employees do not establish such an offer. Use NO when this
  relocation is not offered or not mentioned.
- If relocation is offered, write the destination countries/places, for example
  Poland, Germany, Netherlands, Warsaw.
- If relocation is offered or described as possible but its destinations are not stated or
  are described only as a broad unspecified set, use unknown. Never guess that
  the set excludes suitable destinations, and never write YES.
- Treat visa sponsorship, relocation package, relocation support, and paid move
  assistance as relocation signals.
- Do not mark relocation just because the office location is listed.

Default behavior:
- Keep objective extraction and expert inference separate in notes when useful.
- Do not invent company facts, salary, or benefits that are not visible.
- Use unknown for unclear factual fields.
- Keep text concise and single-line where possible.
- Do not assign candidate fit or job interest here.
