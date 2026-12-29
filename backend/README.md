# PyPocket Spring Boot API

Java 21 / Spring Boot 4.2. Android sends Gemini-compatible requests to `POST /api/ai/models/{model}:streamGenerateContent?alt=sse`. Responses stream SSE bytes without changing the assistant protocol. Caller tokens are never forwarded to Gemini; the Gemini key is supplied only by the server.

## Configure

Set environment variables from `.env.example`. Spring does not automatically read `.env` files.

| Variable | Meaning |
| --- | --- |
| `GEMINI_API_KEY` | Key stored in a server secret manager |
| `FIREBASE_PROJECT_ID` | Same Firebase project as Android |
| `FIREBASE_APP_ID` | Exact Android Firebase App ID, such as `1:123:android:abc` |
| `GOOGLE_APPLICATION_CREDENTIALS` | Protected service account JSON path when workload identity is unavailable |
| `PORT` | HTTP port, default 8080 |
| `REQUESTS_PER_MINUTE` | Per anonymous UID, default 6 |
| `REQUESTS_PER_HOUR` | Global ceiling per process/hour, default 100 |
| `MAX_CONCURRENT_STREAMS` | Concurrent provider calls, default 8 |
| `ALLOWED_MODELS` | Comma-separated allowlist matching Android's primary/fallback models |

Prefer Application Default Credentials through workload identity. Use a service account in your Firebase project with permissions needed for authentication and App Check verification. Enable anonymous authentication and register Play Integrity. Never place service account JSON in the app, source tree, or container image.

Requests require `Authorization: Bearer <Firebase ID token>` and `X-Firebase-AppCheck: <App Check token>`. Both verify in the configured project; App Check must identify the configured Android app. No shared-secret/public bypass exists. `/actuator/health` is public and hides configuration.

## Run and deploy

From `backend/`:

```sh
mvn -B verify
java -jar target/pypocket-api-1.0.0.jar
```

`docker build -t pypocket-api .` builds a non-root container and runs tests. Inject secrets and workload credentials at runtime.

Terminate HTTPS at managed ingress and keep the container private behind it. Disable response buffering and allow at least 60 seconds for streaming. Set the ingress body limit to 256 KiB and configure an inbound body timeout against slow uploads. Configure edge rate limiting before token verification, plus provider quotas and billing alerts. Never enable request-body or credential-header logging.

The limiter is local to one process. Deploy **one replica**, cap maximum instances at one, and configure provider-side quotas as the final spend ceiling. Restarts reset local quotas. Before horizontal scaling, replace `RequestQuota` with shared Redis/database limits and a shared spend ceiling. Anonymous users can recreate accounts; the global ceiling and provider quota bound this case. Tune limits for launch volume.

Requests are bounded to 256 KiB, 100 messages, text-only parts, allowed models, 8,192 output tokens, 2 MiB streamed output, and a 55-second upstream body lifetime. Existing Android timeout/fallback rules apply. A response interrupted after headers may leave partial text. The server does not retry automatically, avoiding duplicate provider charges.

In backend mode, Android sends the most recent 40 history messages as context while retaining the visible conversation. Direct testing mode retains the original full-history behavior. Incomplete or blocked provider responses are reported as errors and are never auto-applied over a workspace file.

## Verification

`mvn verify` tests credential rejection, successful authentication flow, per-user/global quotas, model restrictions, malformed/oversized input, text-only sanitization, SSE streaming, and error redaction without live credentials. Fake verifier/gateway implementations are used. Real Google token verification, Play Integrity, model access, HTTPS ingress, and billing require a deployed integration test before publication.
