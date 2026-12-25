# Tri Rive-Nord: technical overview

[← Back to the project overview](README.md)

A trilingual web app for residents of Blainville, Quebec: which bin goes out,
when collection happens, how to sort a given material, and where to drop off
what the curb will not take. Behind it, an admin back office for the schedule,
the sorting guide and public notices.

**Live: <https://blainville-waste-sorting.onrender.com/>** — one Docker image serving both the API
and the pages, on a free tier that sleeps when idle, so the first request after a quiet spell takes
about a minute to wake the container and the database.

> **In 30 seconds:** residents of Blainville, Quebec ask "which bin goes out, and when?" and get a straight answer in French, English or Chinese. Administrators keep the collection schedule and the sorting guide up to date from a back office. When someone asks something the city's guide does not cover, the assistant says so instead of guessing.

<p>
<img src="docs/verification/screenshots/01-home-fr.png" width="240" alt="Home page showing the next collection" />
<img src="docs/verification/screenshots/10-assistant-fr.png" width="240" alt="Sorting assistant answering a question from the guide" />
<img src="docs/verification/screenshots/11-assistant-refusal.png" width="240" alt="Sorting assistant refusing a question the guide does not cover" />
</p>

**How it was built:** with AI assistance (Claude Code). Commits co-authored by Claude are marked as such in the history.

```mermaid
flowchart LR
    V["Vue 3 console<br/>FR / EN / ZH"] -->|"Bearer JWT"| F["JwtAuthenticationFilter"]
    F --> A["Spring Boot<br/>18 controllers"]
    A -->|"cache-aside + rate limit"| R[("Redis")]
    A -->|"retrieval only"| AI["Sorting assistant<br/>RAG, FR/EN/ZH"]
    A -->|"reads run, writes wait"| AG["Admin agent<br/>plan, then approve"]
    B["Browser"] -->|"presigned PUT"| S3[("S3<br/>original/")]
    S3 -.->|"ObjectCreated"| L["Lambda<br/>strip EXIF, resize"]
    L --> S3P[("S3<br/>processed/")]
    S3P -->|"API Gateway"| B
    S3P -->|"names the object"| VI["Vision"]
    VI -->|"search term"| AI
    A -->|"same transaction"| OB[("outbox_event")]
    OB -.->|"relay, at-least-once"| K["Kafka<br/>2 consumer groups"]
    K --> AU[("Audit trail<br/>PostgreSQL JSON or MongoDB")]
    K --> IN[("Resident inbox")]
    AI -->|"fire and forget"| K2["Kafka<br/>query stream"]
    K2 --> MG[("MongoDB<br/>gap report")]
    A -->|"MyBatis mappers"| D[("PostgreSQL<br/>12 tables")]
    RU["collection_schedule_rule"] -.->|"materialized daily"| D
    FW["Flyway V1-V13"] -.->|"migrates on startup"| D
    A -->|"ADMIN only"| ADM["Admin endpoints<br/>/api/admin/**"]
```

| Layer | Built with |
|---|---|
| Frontend | Vue 3, TypeScript, Pinia, Vite |
| API | Spring Boot, Java 21 |
| Persistence | MyBatis, PostgreSQL (moved from MySQL in November 2026), Flyway |
| Events | Transactional outbox → Kafka, two consumer groups |
| Photos | S3 presigned upload, Lambda (EXIF strip + resize), API Gateway, vision lookup |
| Audit trail | MongoDB or a PostgreSQL JSON column, same interface and same tests |
| Caching | Redis (Spring Cache, cache-aside, optional at runtime) |
| Assistant | Retrieval-augmented Q&A over the guide, TF-IDF ranked in the app; Claude optional |
| Admin agent | Claude tool-use with a human approval step; plans held in Redis |
| Schedule | Recurring rules materialized to a rolling 180-day horizon |
| Auth | Spring Security, JWT (HMAC), BCrypt, configurable CORS origins |
| Delivery | Docker Compose, GitHub Actions, a shaded Lambda artifact |

## The parts worth reading

**Authentication is enforced by a filter, not by convention.** Register and
login issue a signed token; a custom `JwtAuthenticationFilter` validates every
request through `AppUserDetailsService` before it reaches a controller.
Passwords are BCrypt-hashed. The admin account is seeded from environment
variables, so no one can promote themselves by posting the right JSON.
[`security/`](backend/src/main/java/com/tririvenord/security)

**401 and 403 mean different things here.** An unauthenticated request gets
401 from `HttpStatusEntryPoint`; an authenticated request without the ADMIN
role gets 403 from `AccessDeniedHandlerImpl`. Getting this backwards is easy
and it is exactly the kind of thing the integration suite pins down.

**Redis caches the two reads every page load makes, and the site survives
losing it.** `@Cacheable` fronts the collection schedule and the active
notices; admin writes evict immediately rather than waiting out the TTL. The
cache keys include today's date, because both queries mean "as of today" and
would otherwise serve yesterday's collection after midnight. A `CacheErrorHandler`
turns every Redis failure into a log line and a fall-through to the database, and
Lettuce is configured to reject commands while disconnected — without that,
a dead Redis still returned correct data but took 4 seconds per request.
Measured (on MySQL, before the move): 603 `SELECT`s become 1, and killing `redis-server` mid-run
costs 0.01s instead of 4.0s.
[`config/CacheConfig.java`](backend/src/main/java/com/tririvenord/config/CacheConfig.java),
[measurements](docs/verification/redis-cache-results.md)

**The sorting assistant answers only from the guide, and calls no model when
it finds nothing.** Residents ask in their own words in any of the three
languages; the answer is built from entries retrieved out of the stored guide,
and the refusal path never reaches a model at all. Getting retrieval to work
needed two full-text parsers — ngram is the only one that can tokenize
Chinese, and the only one loose enough to make a French refusal impossible —
plus an application-side stopword list, because InnoDB's is English-only and a
stray `est` once made it answer a question about the mayor's phone number with
bin advice.

What that does and does not buy is worth being exact about, because it is easy
to oversell. Non-empty retrieval is not proof of relevance: the relevance
cutoff is relative, so the best positive match always survives it, and
`grounded=true` means context was supplied rather than that the answer was
checked. The 12/12 precision and 6/6 refusal figures come from an 18-question
set that was also used while tuning the stopword list — a development result,
not a held-out estimate. Claude's live API path has never been exercised
against the real API. Claude is optional either way: the default composer
needs no key and costs nothing.
[`assistant/`](backend/src/main/java/com/tririvenord/assistant),
[measurements](docs/verification/assistant-results.md)

**The admin agent proposes; a person approves.** An administrator types
"Thursday's organics are delayed to Friday, tell residents" and gets back a
plan — which rows would change, what the notice would say in all three
languages — and nothing reaches the database until they confirm. The tool loop
is hand-written rather than using the SDK's tool runner, because a tool runner
executes every tool the model calls and cannot express "read the real
schedule, but don't touch it". The line an administrator reads is generated
from the arguments that will actually run, not asked of the model, so it
cannot misrepresent them.
[`agent/`](backend/src/main/java/com/tririvenord/agent),
[what was verified](docs/verification/agent-results.md)

**A photo of the thing, when you don't know what it's called.** The resident
photographs it; a vision model says *what it is*, and the sorting guide says
*which bin* — never the model. A vision model asked "which bin?" answers from
recycling in general, and Blainville is not general: soiled cardboard goes in
the brown bin here and the black bin in plenty of other cities. The response
schema has nowhere to put a bin colour, so that split is structural rather
than a prompt it could drift from, and the photo path inherits the text
assistant's refusal for free.

**Resident photos never pass through the application, and the copy that is
served has no GPS in it.** A phone photo is a few megabytes; accepting it as a
POST means the slowest clients hold a thread the longest. So the browser gets
a presigned URL — with the size, the type and an expiry *signed into it*, not
merely checked before issuing it — and uploads straight to S3. An
`ObjectCreated` event triggers a Lambda that re-encodes the image, which drops
every EXIF segment including the GPS coordinates of whatever curb the resident
was standing on. Only that stripped copy has a route; the original is
unreachable and expires in 7 days. Proven against a real JPEG with a real EXIF
GPS block, not asserted.
[`photo/`](backend/src/main/java/com/tririvenord/photo),
[`infra/template.yaml`](infra/template.yaml),
[what ran and what didn't](docs/verification/photo-pipeline-results.md)

**The city finds out what it has not written down.** A question the guide
cannot answer used to produce a polite "check blainville.ca" and then vanish —
nobody learned that fourteen residents asked about aquariums last month. Every
question now goes to a Kafka topic and a MongoDB aggregation turns the pile
into a work list: which materials to add, in which languages, with samples of
how residents actually phrased it. **This is the workload that wants a
document store** — shape varies by source, the reads are aggregations rather
than lookups, and a TTL index expires questions at 180 days with no scheduled
job. No resident is identified; the question and what the guide did with it is
the whole record.
[`insights/`](backend/src/main/java/com/tririvenord/insights),
[what it found](docs/verification/insights-and-inbox-results.md)

**Two event streams, opposite guarantees, on purpose.** A notice event must
never be lost, so it commits inside the database transaction and a relay moves
it afterwards. A resident's question must never slow anything down, so it is
fired and forgotten — no transaction, no retry, no waiting for an ack. Picking
one mechanism for both would get one of them wrong. Building the second one
found two bugs in that promise: the producer ignored the events switch, and
Kafka's `max.block.ms` default of **60 seconds** sat on the request path.

**Events go through an outbox, because publishing from a service method is a
dual write.** Calling Kafka inside `createNotice` means the database commit and
the broker publish can each fail while the other succeeds — residents get told
about a notice that was rolled back, or never told about one that exists, and
retrying cannot fix a failure that lives in the gap between two systems. So the
event row is inserted in the *same database transaction* as the notice, and a
relay moves committed rows to Kafka afterwards. That makes delivery
at-least-once, so both consumers are idempotent on the event id — a single
upsert, not a read-then-write that two replays could race.
[`events/`](backend/src/main/java/com/tririvenord/events),
[what was verified](docs/verification/events-and-audit-results.md)

**The audit trail is implemented twice, and the SQL store wins.** `AuditStore` has a
MongoDB implementation and a SQL JSON-column one, and the same contract test runs
against both — that result is the argument. At this scale neither struggles
where the other doesn't, so the trail defaults to the database this app
already runs, and `AUDIT_STORE=mongodb` switches it. What would actually earn
the document store is querying *into* heterogeneous snapshots, or retention
measured in years; neither is true yet.

**Translation is a table, not a resource bundle.** `sorting_item_translation`
and `sorting_item_keyword` hold the three languages and their search terms, so
an admin can add a material in FR/EN/ZH without a redeploy, and search matches
whichever language the resident actually typed.

**An edit form is where data quietly dies.** The admin console could create and
delete, not correct. Adding the missing form was the easy half; the risk was
that its model of a sorting item predated `V10`/`V11` and had three fields per
language where the API has five. Loading three and sending three back would
have blanked every card's examples and seasonal wording on the first edit —
recreating, from the other direction, exactly the split those migrations
existed to end. So the form carries all five, in all three languages, and the
verification is about what *survives* an edit rather than what changes: nine
examples, two keyword lists and an untouched Chinese translation, read back
from the API after renaming a card in a real browser.
[what was verified](docs/verification/admin-edit-results.md)

**Integration tests boot the real thing.** `AuthenticationFlowIntegrationTest`
starts the full Spring context against a real PostgreSQL and drives it through
MockMvc, exercising the actual filter chain. That is deliberate: the unit tests
mock the collaborators, so they cannot catch a misconfigured filter order, a
context that fails to start, or a 401/403 mix-up. All three of those were real
bugs here, and manual end-to-end verification is what found them.

## It actually runs

Automated tests only assert what someone thought to assert. This project has
also been driven end to end as a live application — local MySQL (before the move), the real
Spring Boot backend (`mvn spring-boot:run`), the real Vite frontend
(`npm run dev`) — exercised through `curl` and through a browser.

That session is what caught the six bugs mocked tests structurally could not:
an app that crashed on startup, admin endpoints throwing `ClassCastException`
on every write, and a 401/403 mix-up that would have silently broken
session-expiry handling in the browser. Full transcripts:
[`docs/verification/verification-log.md`](docs/verification/verification-log.md).

The admin agent went the same way, and writing its loop test found a bug that
would have broken every write it proposed: `JsonValue.toString()` is a debug
representation, not JSON, so parsing it worked for an empty tool input and
failed the moment a call carried arguments. What ran for real and what was
seeded:
[`docs/verification/agent-results.md`](docs/verification/agent-results.md).

The assistant went the same way. It scored 12/12 on retrieval and 5/6 on
refusals before a question about the mayor's phone number came back answered
— with household-waste advice, on the strength of the single French word
`est`. Numbers, transcripts and the fixes:
[`docs/verification/assistant-results.md`](docs/verification/assistant-results.md).

The same approach is how the Redis cache was validated: not "it compiles",
but 603 database queries dropping to 1 (measured on MySQL), and `redis-cli SHUTDOWN` under a live
server to see what actually happens — which is what turned up a 4-second
degraded response time that no test was asserting on.
[`docs/verification/redis-cache-results.md`](docs/verification/redis-cache-results.md).

It also holds up under concurrent load: 50, 100, and 200 simulated residents
registering and loading the home page at once, against the real backend and a
real MySQL instance — 100% success at every level tested, zero failed
requests. Method, numbers, and honest caveats:
[`docs/verification/load-test-results.md`](docs/verification/load-test-results.md).

<table>
<tr>
<td><img src="docs/verification/screenshots/01-home-fr.png" width="380" alt="Home page showing the real next collection, pulled live from GET /api/collections/upcoming" /><br />Home — live collection data</td>
<td><img src="docs/verification/screenshots/02-sorting-search.png" width="380" alt="Sorting guide page mid-search, with seasonal reminder cards" /><br />Sorting guide — live search</td>
</tr>
<tr>
<td><img src="docs/verification/screenshots/10-assistant-fr.png" width="380" alt="Sorting assistant answering a French question, showing the guide entry the answer came from" /><br />Assistant — grounded, with sources</td>
<td><img src="docs/verification/screenshots/16-photo-ask.png" width="380" alt="The sorting page offering a typed question or a photo" /><br />Ask in words, or take a photo</td>
</tr>
<tr>
<td><img src="docs/verification/screenshots/17-photo-answer.png" width="380" alt="Sorting page showing a photo recognised as a pizza box and answered from the municipal guide entry" /><br />Photo — recognised, then looked up</td>
<td><img src="docs/verification/screenshots/11-assistant-refusal.png" width="380" alt="Sorting assistant refusing a question the guide does not cover" /><br />Assistant — refusing, and looking like it</td>
</tr>
<tr>
<td><img src="docs/verification/screenshots/13-agent-plan.png" width="380" alt="Admin agent proposing two changes in an amber panel, with confirm and discard buttons" /><br />Admin agent — a proposal, not an action</td>
<td><img src="docs/verification/screenshots/14-agent-applied.png" width="380" alt="Admin console after approving the plan, showing what ran and the notice count now reading 2" /><br />After approval — and the counts move</td>
</tr>
<tr>
<td><img src="docs/verification/screenshots/05-home-logged-in-resident.png" width="380" alt="Home page after logging in through the real login form" /><br />Logged in as a resident</td>
<td><img src="docs/verification/screenshots/09-admin-dashboard.png" width="380" alt="Admin dashboard showing real collection schedule, sorting item, and notice data from the backend" /><br />Admin dashboard — real CRUD data</td>
</tr>
</table>

Every feature — settings, login/registration, and the French/English/Chinese
switch — has its own screenshot alongside the feature it demonstrates in
[`docs/design-notes.md`](docs/design-notes.md#features).

## Deploying it

A checklist for putting this on free-tier infrastructure - what is genuinely
required (less than the architecture suggests), which services still have a
real free tier in 2026, and the three settings that bite: the port, Redis over
TLS, and where the frontend finds the API.
[`docs/deployment.md`](docs/deployment.md)

## Public API

`/api/v1` serves the calendars, guides and notices to other programs: no key, a
per-address limit, any origin, and its own response shapes so the site can
change without breaking callers. [`docs/api.md`](docs/api.md)

## Tests

429 tests: 153 backend unit, 193 backend integration, 83 frontend.

Counted from a full run on 2026-12-24, all passing.

Backend unit tests, no Docker needed:

| Suite | Tests | What it covers |
|---|---|---|
| `PublicApiRateLimiterTest` | 3 | the public API's per-minute limit, per address |
| `ClientAddressTest` | 2 | which address a quota counts, and that untrusted headers are ignored |
| `AuthServiceTest` | 3 | registration, login, password hashing |
| `JwtServiceTest` | 3 | token issue, parse, rejection |
| `SortingItemServiceTest` | 5 | multilingual search and keyword matching |
| `SortingItemListingTest` | 3 | the guide listing costs four queries, not four per entry |
| `SortingSearchIndexTest` | 13 | the TF-IDF ranking that replaced MySQL full-text search: accents, plurals, phrases, Chinese character pairs |
| `SortingGuideRetrieverTest` | 4 | relevance cutoff, parser selection, empty-query short circuit |
| `QueryNormalizerTest` | 7 | stopword stripping, accent folding, per-language rules |
| `CollectionServiceTest` | 3 | sector schedule and bin colour resolution |
| `CollectionScheduleRuleTest` | 4 | which dates a pattern produces: start, end, and rules already over |
| `CollectionCalendarTopUpTest` | 8 | rolling generation, the high-water mark, gaps, biweekly phase |
| `HolidayShiftTest` | 15 | holiday shifts: chained holidays, year boundary, sector holidays, loops that must terminate |
| `CollectionHolidayRebuildTest`, `CollectionHolidayRebuildStartTest` | 5 | what a saved, moved or deleted holiday regenerates, and from which day |
| `LocalClockTest` | 1 | "today" is Quebec's day even on a server running on UTC |
| `CrossMunicipalityIsolationTest` | 3 | one city's answer and cache never reach another city's resident |
| `SpecialNoticeServiceTest` | 3 | notice visibility |
| `AssistantServiceTest` | 4 | the refusal rule: no context means no model call |
| `TemplateAnswerComposerTest` | 4 | trilingual answer wording |
| `ClaudeAnswerComposerTest` | 2 | template provider attribution after API failure |
| `AssistantRateLimiterTest` | 5 | quota boundary, missing counter, and the failure policy in each mode |
| `AdminAgentServiceTest` | 4 | writes recorded not executed, reads executed, turn ceiling |
| `StepSummariserTest` | 4 | the confirmation line, including missing arguments |
| `QueryEventPublisherTest` | 4 | the events gate, and both failure modes kept apart |
| `PhotoProcessorTest` | 6 | EXIF GPS stripped, including when no resize is needed; WebP decodes |
| `PhotoSortingServiceTest` | 8 | the model names, the guide decides; refusal when the guide has no entry |
| `PushSenderTest` | 7 | "device gone" versus "try later" for each answer a push service gives |
| `PushNotifierTest` | 8 | fan-out per device language; the title names the city; no push failure reaches the notice consumer |
| `VapidAuthenticationTest` | 6 | ES256 VAPID tokens, checked against one the `web-push` library signed |
| `WebPushCryptoTest` | 5 | payload encryption, byte for byte against the `http_ece` reference |
| `LocalS3Test` | 1 | the test S3 server starts without dragging in the app's database |

Backend integration tests, against a real PostgreSQL and Redis, with Kafka, MongoDB and S3
running in-process:

| Suite | Tests | What it covers |
|---|---|---|
| `AuthenticationFlowIntegrationTest` | 12 | full context, real PostgreSQL, real filter chain |
| `CorsIntegrationTest` | 4 | the origin list is enforced, trimmed, and exposes the one header the browser reads |
| `RedisCacheIntegrationTest` | 5 | real Redis: cache hits, key scoping, JSON round-trip, eviction |
| `AssistantIntegrationTest` | 14 | real database and ranking: grounded answers in FR/EN/ZH, refusals, real-Redis quota |
| `ResidentQuestionsIntegrationTest` | 2 | questions typed the way residents type them, asked of every town's guide |
| `AdminAgentIntegrationTest` | 14 | real writes, single-use plans, plan ownership, validation, RBAC |
| `AdminSortingConsoleIntegrationTest` | 2 | guide cards saved with the admin console's exact payload |
| `SortingGuideIntegrationTest` | 6 | one source of truth: examples, ordering, seasonal wording, the merged duplicate |
| `SortingItemTransactionIntegrationTest` | 2 | a half-written sorting entry rolls back; a whole one commits |
| `CollectionCalendarIntegrationTest` | 8 | the calendar a year out, repeat runs, and a cancellation that stays cancelled |
| `CollectionPagingIntegrationTest` | 5 | pages partition the schedule, the total is the total, the size is capped |
| `CollectionHolidayAdminIntegrationTest` | 10 | a saved holiday moves collections already generated; validation and admin-only access |
| `SainteThereseCalendarIntegrationTest` | 8 | Sainte-Thérèse's dates against its printed calendar, zone by zone |
| `SainteThereseGuideIntegrationTest` | 12 | Sainte-Thérèse's answers against its bylaw (Règlement 1373 N.S.) |
| `BoisbriandCalendarIntegrationTest` | 6 | Boisbriand's dates against its 2026 calendar, and notes that say where each came from |
| `BoisbriandGuideIntegrationTest` | 6 | Boisbriand's answers against its printed guide, in every language |
| `BoisbriandStreetDirectoryIntegrationTest` | 6 | "which sector is my street in?", against the city's street table |
| `RosemereCalendarIntegrationTest` | 5 | Rosemère's dates against its 2026 municipal calendar |
| `RosemereGuideIntegrationTest` | 7 | Rosemère's answers against page 30 of its calendar; unplaced items refused |
| `TownRulesIntegrationTest` | 2 | each town's own curbside hours and spelling, and none where a town prints none |
| `NoticeScopingIntegrationTest` | 5 | a notice reaches its own city's list, cache, inbox and devices, and no other |
| `NoticeEventPipelineIntegrationTest` | 5 | outbox commits with the write, relay, two consumer groups, replay safety |
| `NoticeInboxWithoutBrokerIntegrationTest` | 1 | inbox delivery in the production configuration, with no Kafka |
| `PushSubscriptionIntegrationTest` | 7 | device registration: sign-in required, HTTPS and valid keys only, own devices only |
| `PhotoPipelineIntegrationTest` | 10 | real S3: presign, upload, Lambda, prefix isolation, path validation, and the async gap between upload and answer |
| `PhotoSwitchIntegrationTest` | 2 | photo identification off by default, refused plainly rather than failing in AWS |
| `ResidentQueryInsightsIntegrationTest` | 6 | question → Kafka → MongoDB → gap report, and no resident identified |
| `AuditStoreIntegrationTest` | 6 | one audit contract, run against MongoDB and PostgreSQL JSON |
| `SmallFixesIntegrationTest` | 3 | French accents in the guides, an unpadded pizza-box answer, the admin list starting today |
| `PublicApiIntegrationTest` | 7 | `/api/v1` as an outside caller meets it: no key, limits, errors, any origin, its documentation |
| `ReviewFixesIntegrationTest` | 5 | the inbox shows current notices only, a hand-moved collection survives a holiday, clashes are explained, 2027 dates say they are projected |

Frontend, with Vitest in happy-dom — no browser, no backend, runs in about three seconds:

| Suite | Tests | What it covers |
|---|---|---|
| `client.spec.ts` | 6 | bearer token, 401 logs out, Retry-After parsing, 204 |
| `photo.spec.ts` | 5 | retries while preparing, never retries a missing API key, gives up |
| `push.spec.ts` | 6 | key decoding, no PushManager, subscribe and unsubscribe, a refusal registers nothing |
| `preferences.spec.ts` | 8 | defaults, persistence, and unreadable storage not taking the app down |
| `municipality.spec.ts` | 5 | a sector the chosen city really has, the wildcard only as a last resort, a vanished city |
| `account.spec.ts` | 12 | the town and sector saved to the account: guesses stay guesses, slow or failed saves lose nothing |
| `HomeBinHours.spec.ts` | 4 | each town's own curbside hours, and none for a town that prints none |
| `HomeNotices.spec.ts` | 4 | notices with and without an account, read and dismissed ones, and a page left open overnight |
| `TownSwitch.spec.ts` | 6 | a late answer for the town just left is dropped, on every page |
| `text.spec.ts` | 1 | search text compared without case or accents |
| `SettingsStreetLookup.spec.ts` | 4 | street lookup only where sectors go by street; newest answer wins; empty results explained |
| `SortingPhotoAndAnswer.spec.ts` | 3 | the photo button only where photos can be identified; each source its own link |
| `SortingBinColour.spec.ts` | 2 | a grey garbage bin is called grey, a black one black |
| `AdminView.spec.ts` | 9 | POST vs PUT, every field an edit did not touch surviving it, and the schedule pager |
| `AdminSectors.spec.ts` | 3 | the selected city's sectors, named rather than coded, reloaded on a city switch |
| `AdminHolidays.spec.ts` | 5 | closed days listed, sent in every language, the schedule reloaded after a save or delete |

Unit tests need nothing but the JVM:

```bash
cd backend && mvn test
```

Use Java 21, as in CI and Docker. On macOS, select it with
`export JAVA_HOME=$(/usr/libexec/java_home -v 21)` before running Maven.
The current Mockito dependency does not support the locally installed Java 25.

Integration tests are opt-in locally because they need a database and a Redis
(CI always runs them). With the default `.env.example` values copied into
`.env`, they run against the PostgreSQL and Redis services exposed by Docker
Compose:

```bash
docker compose up -d postgres redis
cd backend && mvn test -Pintegration-test
```

## Running locally

```bash
cp .env.example .env          # set DB_URL, DB_USERNAME, DB_PASSWORD,
                              # APP_JWT_SECRET, APP_ADMIN_EMAIL, APP_ADMIN_PASSWORD
docker compose up -d --build  # PostgreSQL + Redis + Kafka + MongoDB + backend; Flyway migrates all
cd frontend && npm ci && npm run dev
```

Frontend on `http://localhost:5173`, API on `http://localhost:8080`.

`CACHE_TYPE=none` turns off read caching only; Compose still starts Redis,
because the assistant counts its per-IP quota there. When Redis is
*unreachable*, what happens depends on what is at stake: with Claude
configured, an uncountable quota means uncapped spending, so the assistant
returns 503; with the default template composer nothing is bought per request,
so it serves anyway. The quota itself is enforced in both modes whenever Redis
answers.

Two things that a per-IP quota is not: a global spending limit (many addresses,
many hours) and proxy-aware by default (it keys on `getRemoteAddr()` until
`CLIENT_IP_HEADER` names the header your proxy overwrites). Set spending
controls at the provider before exposing a paid composer publicly.

The sorting guide has one source. It used to have two — the resident cards
rendered a TypeScript file bundled with the frontend while the assistant, the
photo lookup and the admin console read the database, so an administrator could
correct an entry and the page everybody actually reads would not change.
Migrations V10 and V11 moved the two fields the database was missing
(`examples` and seasonal `availability`), merged a duplicate entry that had
been splitting its own relevance score, and the static file is gone.

[The September 19 review](docs/review-2026-09-19.md) has the rest: fixes,
remaining limitations, and an assessment of the infrastructure still proposed.

## More detail

The full design write-up — user scenarios, architecture decisions, the data
model, environment variables, and the deployment notes — is in
[`docs/design-notes.md`](docs/design-notes.md).
