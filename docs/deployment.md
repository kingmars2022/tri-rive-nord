# Deploying this, for nothing

A checklist for putting the application somewhere a stranger can open it,
without a credit card and without a bill.

**This has been run.** The Render + Aiven path below was followed end to end
in September 2026 and the result is live at
<https://blainville-waste-sorting.onrender.com/>: the pages load, the API
answers, and Flyway migrated the seed into a real hosted MySQL on first boot.
It was redeployed in October 2026 at `03265c4`, which is when Flyway applied
`V14`–`V18` against that hosted database — the first upgrade this deployment
had taken rather than a first boot. Both halves were checked on the live site
afterwards: the sorting guide serves 35 entries rather than 14, and the
October calendar shows the recycling collection on Wednesday 21 October that
the pre-`V15` data did not generate at all.

It was redeployed again on 18 November 2026 at `8137430`, applying `V19`–`V29`
(four cities, Sainte-Therese and Boisbriand loaded, per-city notices). Two
things went wrong first, both now written into the steps below:

- The Aiven database had been powered off for idling, so the site was down
  before anything was deployed. It was powered on from the console, and a
  backup taken on power-on was confirmed before deploying.
- The deploy itself **failed Render's health check for 18 minutes while the
  application was healthy.** The check path was `/api/sorting-items`, which
  since the four-city change requires `?municipality=`; the new version
  answered every check with 400, Render never saw a 200, and it kept the old
  version serving - the old code on the *already migrated* database, which
  showed all three cities' sorting guides to everyone. Flyway had applied all
  eleven migrations before the first check. Changing the check path to
  `/api/municipalities` and deploying again fixed it. Checked live afterwards:
  four cities, guides of 35 / 62 / 39 entries, each city's calendar, and the
  Boisbriand street lookup.

**Aiven retired its free MySQL tier** (no new services from 6 November
2026; existing ones powered off and deleted on 21 December 2026), so on
19 November 2026 the deployment moved to **Aiven's free PostgreSQL** rather
than to a paid plan, at `d8faf6f`, following "Moving to PostgreSQL" below:

- Aiven gave PostgreSQL **18.7**; CI and local tests run 16. Flyway applied
  `V1`–`V30` to the empty database on first boot without complaint, and the
  calendar top-up generated 542 occurrences straight after.
- Render's only change was `DB_URL`, `DB_USERNAME` and `DB_PASSWORD`; saving
  them redeployed the latest commit on its own ("Environment updated").
- The copy workflow ran in 20 seconds and committed with every table's count
  matching: 4 cities, 17 sectors, 252 streets, 136 guide entries, 598
  collections, 5 closed days, and one account (the administrator; no
  residents had registered and no notices had been sent). The two
  connection-string secrets were deleted afterwards.
- Checked live afterwards: four cities, guides of 35 / 62 / 39 entries,
  Sainte-Therese zone A's next organics Monday, the Boisbriand street lookup
  found "Grande-Allée" from "grande allee", the assistant sent a soiled pizza
  box to the brown bin, and the administrator signed in.
- The old MySQL service was left for Aiven to remove on 21 December. Nothing
  reads it any more.

The optional services are the part that has *not* been deployed — Redis,
Kafka, MongoDB and the S3 photo pipeline are switched off there, and they
stay verified against local real equivalents rather than hosted ones.

Where a step is a verified fact about this codebase it says so; where it is a
fact about a third party, check it, because free tiers change fast. Koyeb's
free plan disappeared while this document was being written.

## First: you need far less than the architecture diagram suggests

The application is built so that everything past the database is optional at
runtime. For a working public demo:

| Service | Needed? | What happens without it |
|---|---|---|
| **PostgreSQL** | **Required** | Nothing starts. Flyway runs on boot. |
| **Redis** | Strongly recommended | Caching falls through to the database; the admin agent's plan hand-off stops working. |
| Kafka | No | `EVENTS_ENABLED=false`. The outbox still records into PostgreSQL, so no event is lost — the relay just does not run. |
| MongoDB | No | `AUDIT_STORE=sql` (the default; `mysql` is read the same way) keeps the audit trail in PostgreSQL. The gap report is the only thing that goes dark. |
| S3 + Lambda | No | The photo feature returns errors. Everything else is unaffected. |
| Anthropic key | No | `ASSISTANT_PROVIDER=template` (the default) answers from the guide with no model and no cost. |

So the minimum is **a PostgreSQL and somewhere to run one container.** Two
accounts, not four.

Redis is in the "strongly recommended" row rather than the required one, and
in this configuration it earns even less than that: the cache falls through to
a database that is already fast enough at this size, the assistant's quota
limiter serves anyway because the template provider costs nothing per request,
and the admin agent — the one thing that genuinely needs Redis — is already
unavailable without an Anthropic key. Verified by killing Redis outright and
exercising the app: fourteen guide entries, six upcoming collections, grounded
answers in French and Chinese, and the refusal still refusing.

And there is nowhere separate to serve static files, because the backend
serves them: `Dockerfile` at the repository root builds the frontend and puts
it inside the jar. One deployment, one domain, and CORS stops mattering
because the browser is same-origin.

The photo feature is the one thing that genuinely cannot be free — it needs a
real AWS account with a card on file — so leave it off and say so on the page.

## The services, and what they cost

Checked September 2026; the database row November 2026. Verify before relying on any of it.

| Piece | Service | Free terms | Card? |
|---|---|---|---|
| PostgreSQL | [Aiven for PostgreSQL](https://aiven.io/free-postgresql-database) | 1 CPU, 1 GB RAM, 1 GB storage, single node, no backups, no time limit | **No** |
| Redis | [Upstash](https://upstash.com/pricing/redis) | 256 MB, 500k commands/month, 10 GB bandwidth | **No** |
| Redis (optional) | [Upstash](https://upstash.com/pricing/redis) | 256 MB, 500k commands/month | **No** |
| The whole app | [Render](https://render.com/) | Free web service, 512 MB, Docker; **sleeps after 15 minutes idle**, 30–60 s to wake | **No** |
| The whole app (alternative) | [Hugging Face Spaces](https://huggingface.co/docs/hub/en/spaces-overview) | Docker, 2 vCPU / 16 GB, sleeps after **48 hours** idle; port fixed at 7860 | **No** |

**Two platforms that tutorials still recommend are no longer options.**
Fly.io withdrew its free Hobby allowance; new accounts get a trial of 2
VM-hours or 7 days and require a card. And Koyeb — which an earlier version of
this document recommended first — was acquired by Mistral in February 2026 and
**removed its free Starter plan**, so a new account's console has nothing to
create. Neither is a criticism of either platform; free tiers move, and a
checklist written once is wrong within a year.

Two consequences worth deciding up front, and they are **not** the same
consequence. One is slow; the other is down.

- **Render sleeps a free service after 15 minutes.** Waking it takes 30–60
  seconds before the JVM has even started. The link still works — it is just
  slow the first time.
- **Aiven powers off a free service that sits idle**, with a warning email
  first, and a powered-off service is not merely asleep. Its DNS record stops
  resolving. This has happened to this deployment, and it is worth recording
  what it looks like (on the MySQL it ran on then), because nothing in the
  symptom points at the database:

  ```
  java.net.UnknownHostException:
      mysql-3f7959fc-blainville-waste-sorting.e.aivencloud.com
  ```

  Flyway runs at startup, so the failure is a boot failure: Spring never
  finishes starting, Render restarts the container, it fails again, and the
  site returns a Render error page rather than anything the app produced. The
  host is unreachable, not the app — but the app is what looks broken.

The fix is to power the service back on from the Aiven console and wait for
the node to report Running. **Host, port, user and database name survive a
power-off**, so no Render environment variable needs editing; only the data
inside is at risk, and only after 180 days powered off, when Aiven deletes
the service. Even that is recoverable here, because the entire schema and
every row of reference data — the calendar, the sorting guide, the holidays —
live in the Flyway migrations under `db/migration`, not in a backup nobody
took. A new empty service with the same credentials comes back fully
populated on first boot. That is the practical payoff of keeping seed data in
migrations instead of loading it by hand once.

For a portfolio, then, one habit: **open the site yourself a couple of
minutes before an interview** — early enough that a powered-off database is
something you discover rather than something the interviewer does. Hugging
Face Spaces is the alternative for the app tier precisely because 48 hours of
grace makes the habit less critical; the cost is a `*.hf.space` URL, which
reads as a machine-learning demo rather than a municipal service. It does
nothing about the database, which is the half that fails hard.

Keeping a free service permanently awake with a scheduled pinger is possible
and is what a lot of people do. It is also exactly what the idle policy exists
to prevent, so it is not recommended here.

## PostgreSQL, since November 2026

This section used to say "MySQL, not Postgres", because the schema leaned on
MySQL: full-text indexes with an ngram parser for Chinese, `on duplicate key
update`, migrations in MySQL's dialect. When Aiven retired the free MySQL
plan, those were rewritten rather than paid for: the migrations are in
PostgreSQL's dialect, the upserts are `on conflict`, and the sorting guide's
ranking runs in the application (`SortingSearchIndex`) with the same formula
MySQL used. `docs/design-notes.md`, "Why PostgreSQL", has the detail.

## Moving to PostgreSQL

Done on 19 November 2026 (see the top of this document); kept as the record
of how, and for anyone running their own copy of the old MySQL setup. Once,
in this order. The MySQL database is only read, so until the last step
the old site keeps working and every step can be retried.

1. **Create the database.** Aiven console → the same project → **Create
   service → PostgreSQL**, plan **Free**. Wait until it shows *Running*. On
   its overview page, keep the **Service URI** (it starts with
   `postgres://`) and, separately, the host, port, user (`avnadmin`),
   password and database name (`defaultdb`).
2. **Store both connection strings as repository secrets.** GitHub →
   Settings → Secrets and variables → Actions → **New repository secret**:
   `POSTGRES_URI` = the new service's Service URI, and `MYSQL_URI` = the old
   MySQL service's Service URI (the `mysql://` one on its overview page).
   Paste them there and nowhere else. Add a third, `MYSQL_CA` = the **CA
   certificate** shown on the same MySQL overview page, whole, with its
   `BEGIN`/`END` lines: the copy is refused unless the connection is
   encrypted and the server's certificate checks out against it. (The run
   of 19 November predates that check.)
3. **Point Render at PostgreSQL and deploy.** Change `DB_URL`, `DB_USERNAME`
   and `DB_PASSWORD` (step "3. The application" below), then **Manual Deploy
   → Deploy latest commit**. Flyway builds the schema and loads every city's
   calendar and guide on first boot. The site works from here on, but
   residents' accounts and notices are not there yet.
4. **Copy the data.** GitHub → Actions → **Move data from MySQL to
   PostgreSQL** → Run workflow, type `copy`. It empties the PostgreSQL tables
   and copies every row of MySQL across, ids included, in one transaction,
   and commits only if every table's row count matches. Its log shows table
   names and counts, never rows. Accounts, preferences, notices, push
   subscriptions and anything administrators edited come across. Run it
   soon after step 3: anything written to PostgreSQL in between (a new
   account, say) is replaced. If it fails to connect to MySQL, check that
   the MySQL service is not powered off.
5. **Check, then clean up.** Sign in with an existing account; check the
   checks in "5. Check it". Then delete the three secrets. Leave the MySQL
   service until Aiven removes it on 21 December, as a fallback.

## Steps

### 1. PostgreSQL

Create the free PostgreSQL service. Take its host, port, database name, user
and password.

The app reads its JDBC URL from `DB_URL`, so use the whole string:

```
DB_URL=jdbc:postgresql://HOST:PORT/defaultdb?sslmode=require
```

Aiven requires TLS; `sslmode=require` is the PostgreSQL JDBC driver's
parameter for that. The user and password go in `DB_USERNAME` and
`DB_PASSWORD`, not in the URL.

Nothing else to do: **Flyway creates every table and seeds the data on first
boot** (30 migrations, verified to apply cleanly to an empty database).

### 2. Redis — skip it

Set `CACHE_TYPE=none` and move on. The reasoning is under "you need far less
than the architecture diagram suggests" above; it was verified by stopping
Redis rather than by reading the code.

If you do want it later, Upstash requires TLS and a password, and **no code
change is needed** — Spring Boot reads any `spring.*` property from the
environment:

```
REDIS_HOST=<host>
REDIS_PORT=<port>
SPRING_DATA_REDIS_PASSWORD=<password>
SPRING_DATA_REDIS_SSL_ENABLED=true
CACHE_TYPE=redis
```

The Redis timeouts are 500 ms on purpose, so a dead Redis costs milliseconds
rather than seconds. Across the public internet to another provider that is
tight; raise them with `SPRING_DATA_REDIS_TIMEOUT` and
`SPRING_DATA_REDIS_CONNECT_TIMEOUT` if you see warnings.

### 3. The application

On Render: **New → Web Service → connect this repository →** Language
**Docker**, Dockerfile path **`./Dockerfile`**, instance type **Free**.

Point the platform at this repository with the **`Dockerfile` at the root**
(not `backend/Dockerfile` — the root one builds the frontend too and puts it
inside the jar). Build context is the repository root. No build command to
configure.

**Port.** The application reads `PORT` and defaults to 8080. Render injects
`PORT` and it is picked up with nothing configured. Hugging Face Spaces fixes
the port at 7860 instead, so set `PORT=7860` as a Space variable.

**Memory.** The image already sets `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75`,
because a 512 MB box is small and the JVM's default sizing assumes it is not.

**Health check.** There is no actuator here. Use `GET /api/municipalities` — it
is public, needs no parameters, returns 200, and touches the database, so it is a real
readiness check rather than a liveness fiction. **Not** `/api/sorting-items`,
which this section used to recommend: since the four-city change it requires
`?municipality=`, so a check without it gets a 400 from a perfectly healthy
application and Render refuses the deploy. That cost one failed deploy in
November 2026. A health-check path has to be re-checked whenever the endpoint
behind it changes its parameters.

**Auto-deploy.** Turn it on — **Settings → Auto-Deploy → On Commit**. Render
does not enable it for every service, and a service with it off is the
quietest possible failure: pushes succeed, CI goes green, the repository looks
current, and the running site stays on whatever commit was deployed first.
This deployment sat eight commits behind for two weeks without a single
error anywhere, which is how long it took to notice. If you leave it off,
treat **Manual Deploy → Deploy latest commit** as part of pushing, not as a
thing you do when something looks wrong.

Environment variables:

```
DB_URL=jdbc:postgresql://HOST:PORT/defaultdb?sslmode=require
DB_USERNAME=...
DB_PASSWORD=...
APP_JWT_SECRET=<a long random string, not the default>
APP_ADMIN_EMAIL=<your admin email>
APP_ADMIN_PASSWORD=<a real password, not the default>
CACHE_TYPE=none                    # no Redis
EVENTS_ENABLED=false               # no Kafka
AUDIT_STORE=sql                    # no MongoDB (an existing `mysql` works too)
ASSISTANT_PROVIDER=template        # no API key, no cost
CLIENT_IP_HEADER=CF-Connecting-IP  # Render sits behind Cloudflare
```

Without `CLIENT_IP_HEADER`, every caller of the public API (`docs/api.md`)
appears to come from Render's proxy and they all share one per-minute limit.

Photo identification is off unless `PHOTO_ENABLED=true` (it needs S3 and the
identifying Lambda), so this deployment shows no photo button rather than one
whose every upload fails.

`APP_JWT_SECRET` and `APP_ADMIN_PASSWORD` have development defaults in
`application.yml`. Deploying without overriding both means shipping a public
admin account with a published password.

`CORS_ALLOWED_ORIGINS` is not in that list on purpose. One deployment means
the browser is same-origin, so nothing is a cross-origin request. It is still
there for a split deployment; it just has nothing to do in this one.

### 4. There is no step 4

The frontend is inside the image. If you would rather host it separately —
a CDN in front of static files is genuinely faster — build it with
`npm run build`, publish `frontend/dist`, and then you do need
`CORS_ALLOWED_ORIGINS` set to that domain, and the API client needs a base URL
instead of the relative paths it uses today. That last part is a code change
this repository has not made.

### 5. Check it

```bash
curl -s https://your-app/api/municipalities | head -c 80  # a JSON array of cities
curl -s "https://your-app/api/sorting-items?municipality=blainville" | head -c 80
curl -s -o /dev/null -w "%{http_code}\n" https://your-app/        # 200, the page itself
curl -s -o /dev/null -w "%{http_code}\n" https://your-app/tri     # 200, history-mode deep link
```

Then open the site, switch the language, and sign in with the admin account.

Check the commit, too, not just the status code. Render's dashboard shows the
deployed commit next to each deploy; compare it with `git rev-parse --short
HEAD`. A green deploy of the wrong commit serves a working site that is simply
out of date — here that meant a calendar printing the wrong bin for November,
which no health check can detect.

## What to say about it

Be straight about what is running. Something like:

> Live demo on free-tier infrastructure. The photo feature is disabled
> because it needs a paid AWS account; events and the document store are
> switched off, and the application degrades to PostgreSQL for both by design.

That reads better than a demo where a third of the buttons return errors with
no explanation.

## Costs, plainly

Everything above is $0 with no card, with these exceptions:

- **Photo uploads** need AWS (S3, Lambda, API Gateway). The free tier covers
  this workload comfortably, but AWS requires a card on file and will bill you
  if you exceed it. Left off by default.
- **Claude-worded answers** need an Anthropic API key, which is paid per
  request. The default `template` provider costs nothing and works on a fresh
  clone.
- Free tiers are the thing in this document most likely to be wrong by the
  time you read it. Koyeb's disappeared between the first draft and the second.
  Check the current terms before relying on any row of that table.

## What the single image looks like

Verified locally before writing any of the above: the frontend built into the
jar, served by Spring Boot, driven with a real browser against one origin —
no Vite proxy, nothing forwarding `/api`.

```text
/                    200  text/html   the page itself
/tri /admin
/connexion
/parametres          200  text/html   history-mode deep links
/assets/*.js .css    200              static assets
/api/sorting-items   200  application/json
/api/admin/notices   401              still protected
/api/nope            401              never HTML
```

<img src="verification/screenshots/21-single-origin.png" width="700" alt="The sorting page rendered from a single origin: seasonal reminders and fourteen guide entries with their examples, loaded from the API on the same port that served the page" />

*Nineteen cards rendered, no failed requests, no page errors — from
`http://localhost:8080` alone.*

Two things had to change for that to work, and both are the kind that are
obvious afterwards:

- **Spring Security answered 401 to the whole site.** `anyRequest().authenticated()`
  does not distinguish `index.html` from an admin endpoint. The filter chain is
  now scoped with `securityMatcher("/api/**")` — safe because every controller
  in the application is under `/api`, which the commit checked rather than
  assumed.
- **The S3 mock in the tests started binding the application's port.** Adding
  `server.port` to `application.yml` outranked the ports `LocalS3` was passing,
  because `S3MockApplication.start` puts them in Spring's *default* properties.
  They go in as command-line arguments now, which outrank `application.yml`.
