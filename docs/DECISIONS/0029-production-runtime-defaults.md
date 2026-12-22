# ADR-0029 : Production runtime defaults — structured logs, no SQL logging, OSIV off

## Status
Accepted

## Date
2026-12-22

## Context
The pre-Kubernetes audit flagged three backend defaults that were fine for
early development but wrong for a deployment that runs several replicas and
ships logs to a collector:

- `spring.jpa.show-sql=true` printed every SQL statement to stdout, unformatted
  and outside the logging framework (no level, no timestamp, no way to filter).
- `spring.jpa.open-in-view` was left at Spring Boot's default (`true`, with a
  startup warning): a database connection stays bound to the whole HTTP
  request, including serialization, instead of just the service transaction.
- Logs were plain text only. On Kubernetes, `kubectl logs` and any log
  collector (Loki, Elastic, CloudWatch...) work far better with one JSON
  object per line than with multi-line text parsed by regexes.

## Options Under Consideration
- **Structured logs via a Logback JSON encoder (logstash-logback-encoder)** —
  very flexible, but an extra dependency and a `logback-spring.xml` to maintain.
- **Spring Boot's built-in structured logging (`logging.structured.format.console`)**
  — native since Boot 3.4, one property, supports ECS / Logstash / GELF; less
  customizable, which this project doesn't need.
- **JSON everywhere vs. JSON only in prod-like environments** — JSON everywhere
  is consistent, but makes local dev and test output hard to read.

## Decision
- Use Spring Boot's built-in structured logging with the **ECS** (Elastic
  Common Schema) format, enabled per deployment through the
  `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` environment variable (set in
  `compose.prod.yml`, and in the Kubernetes ConfigMap). Dev and tests keep
  plain text.
- Remove `show-sql`. If SQL needs debugging, enable
  `logging.level.org.hibernate.SQL=DEBUG` temporarily, which goes through the
  logging framework (and is therefore structured too).
- Set `spring.jpa.open-in-view=false`. It's safe here because every service
  method maps entities to DTOs inside its own `@Transactional` boundary;
  controllers never touch lazy associations.

## Consequences
- Prod logs are machine-parseable without any extra dependency.
- Connections return to the Hikari pool as soon as the transaction ends,
  which matters more with several replicas sharing one database.
- A future endpoint that maps entities outside a transaction will fail fast
  with a `LazyInitializationException` instead of silently issuing extra
  queries — this is intended.
- No log collector is deployed yet (see README limitations); the format is
  ready for one.
