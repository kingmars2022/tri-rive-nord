# Public API

The calendars, sorting guides and notices the site shows, as JSON for other
programs. Free, no key, no account. Interactive documentation is at
[`/docs`](https://blainville-waste-sorting.onrender.com/docs), and the OpenAPI
file at `/api/v1/openapi`.

Not an official municipal service. Dates past a city's printed 2026 calendar
are projected, and their note says so.

## Endpoints

All paths start with `/api/v1/municipalities`. A city's `slug` is
`blainville`, `sainte-therese`, `boisbriand` or `rosemere`.

| Request | Returns |
|---|---|
| `GET /` (the bare path) | the cities, with their sectors and put-out hours |
| `GET /{slug}` | one city |
| `GET /{slug}/streets?q=` | a street's sector, where `hasStreetDirectory` is true |
| `GET /{slug}/collections?sector=&days=` | collections from today; `days` is 1 to 62, 14 if omitted |
| `GET /{slug}/sorting-items` | the whole sorting guide |
| `GET /{slug}/notices` | notices in effect today |
| `POST /{slug}/questions` | an answer from the guide, for `{"question": "...", "language": "fr"}` |

```bash
curl "https://blainville-waste-sorting.onrender.com/api/v1/municipalities/blainville/collections?sector=north&days=7"
```

Text comes in `fr`, `en` and `zh`. Any website may call it from the browser.

## Limits and errors

60 requests a minute per address. Every answer carries `X-RateLimit-Limit` and
`X-RateLimit-Remaining`; past the limit it is `429` with `Retry-After` in
seconds. Questions also count against the assistant's hourly quota where Redis
is running.

Errors are JSON with `status`, `message` and, for a value out of range,
`fieldErrors`. An unknown city or sector is `404`; a missing or malformed
parameter is `400`.

## What is stable

`/api/v1` keeps its shape: fields may be added, not renamed or removed. The
other `/api` paths belong to the website and can change at any time.

## Settings

| Variable | Default | |
|---|---|---|
| `PUBLIC_API_RATE_LIMIT` | `60` | requests per minute per address |
| `CLIENT_IP_HEADER` | empty | the header your own proxy overwrites with the caller's address |

`CLIENT_IP_HEADER` matters behind a proxy. Without it every caller has the
proxy's address and shares one limit. Name only a header the proxy overwrites:
one a caller can set is a way around every limit. The limit is counted in the
application's memory, so several instances would each allow the full number.
