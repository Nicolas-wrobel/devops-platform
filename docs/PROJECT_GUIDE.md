# DevOps Platform -- Project Guide

## Engineering mindset first

The goal of this project is **not only to build software**, but to build
the habits of a software engineer.

Before implementing a feature, always ask yourself:

-   What problem am I solving?
-   What are the possible solutions?
-   Why did I choose this one?
-   What are its advantages?
-   What are its limitations?
-   Would I make the same decision in one year?

Try to document important technical decisions in `docs/DECISIONS/000X-short-title.md`.
Even a few paragraphs explaining your reasoning are more valuable than undocumented code.

------------------------------------------------------------------------

# Project objective

Build a portfolio-grade Full Stack + DevOps application while becoming
autonomous again.

Goals:

-   Improve software engineering skills
-   Improve DevOps knowledge
-   Learn modern tooling
-   Understand every technical decision
-   Avoid blind copy/paste
-   Build a project that reflects professional practices

For the current stack, repository layout, and container architecture, see
[ARCHITECTURE.md](ARCHITECTURE.md). For day-to-day commands and how to verify
the stack works, see [DEVELOPMENT.md](DEVELOPMENT.md).

------------------------------------------------------------------------

# Business application

This project simulates an internal platform for managing a company's
applications, their environments, and their deployment history. It is not
a deployment tool — no real deployment ever happens. Every deployment is
simulated (including simulated failures), so the project doubles as a
hands-on way to learn DevOps vocabulary, concepts, and tooling (CI, Docker,
observability, Kubernetes, etc.).

**Analogy:** think of a parcel-tracking system. It doesn't transport any
parcels — it just stores a tracking number, a status, a recipient, and a
history. This application works the same way: it doesn't run Kubernetes or
perform real deployments. It stores applications, environments,
deployments, and their history.

Concretely, for a company with several applications, the platform tracks
(non-exhaustive — this is the first-version scope; more fields/variables
are expected to be added later as the project grows more realistic):
- which applications exist, and which environments they run in
  (dev/staging/prod, ...)
- for each deployment: its status, the deployed version, who triggered it,
  and its outcome
- the full deployment history per application/environment
- whether things currently look "healthy" for a given
  application/environment

The observability work (roadmap step 6) monitors this platform itself —
the application that manages the simulated deployments — not any real
infrastructure being deployed to.

Possible modules:

-   Applications
-   Environments
-   Deployments
-   Deployment history
-   Dashboard
-   Monitoring integration
-   Alerts

The infrastructure (Docker, CI, Kubernetes, ...) supports and demonstrates
this application; it is not the application itself.

------------------------------------------------------------------------

# Long-term roadmap

This is the first detailed version of the roadmap — steps and sub-steps
below are expected to evolve as the project grows (new sub-steps, reordering,
or entirely new steps for modules/variables not yet anticipated).

1.  Technical foundation — done
2.  Environment module — done (`Environment` CRUD, see [ADRs 0005-0009](DECISIONS/))
3.  Database migrations — done (Flyway, adopted as part of step 2, see [ADR-0006](DECISIONS/0006-adopt-flyway-with-first-module.md))
4.  CI — done (GitHub Actions, see [ADR-0011](DECISIONS/0011-ci-with-github-actions.md))
5.  Container hardening — done (non-root prod backend, alpine JRE runtime, pinned base image versions, frontend healthcheck, see [ADR-0012](DECISIONS/0012-container-hardening.md))

6.  Observability foundation — done
    -   Actuator and Micrometer — done (see [ADR-0004](DECISIONS/0004-actuator-vs-custom-health.md))
    -   Prometheus — done (see [ADR-0013](DECISIONS/0013-prometheus-metrics-scraping.md))
    -   Grafana — done (see [ADR-0015](DECISIONS/0015-grafana-for-metrics-visualization.md))
    -   Basic technical dashboard — done (see [ADR-0016](DECISIONS/0016-basic-technical-dashboard.md))

7.  Security foundation — done
    -   Spring Security integration (authentication) — done (JWT via
        OAuth2 Resource Server, see [ADR-0017](DECISIONS/0017-jwt-based-authentication-strategy.md)
        and [ADR-0018](DECISIONS/0018-jwt-implementation-resource-server-hs256-dual-chains.md))
    -   Roles / authorization model — done (`Environment` reads require
        authentication, writes require `ADMIN`; a dedicated `METRICS`
        role scopes Prometheus scraping)
    -   Protect sensitive endpoints — done (Actuator split across a
        Basic/JWT dual filter chain, see ADR-0018)
    -   Decide and document the auth strategy (session vs. token) —
        done, see [ADR-0017](DECISIONS/0017-jwt-based-authentication-strategy.md)
    -   CORS policy, security headers, CI security scanning (dependency/
        secret/container) — done, see [ADR-0019](DECISIONS/0019-ci-security-scanning.md)

8.  Product foundation — done
    -   `Application` module — done (mirrors `Environment`, see [ADR-0005](DECISIONS/0005-package-by-feature-for-business-modules.md))
    -   `Application` ↔ `Environment` relationship — done (dedicated
        `ApplicationEnvironment` entity, not a plain many-to-many, so it
        can grow attributes once step 9 needs them)
    -   First usable React interface — done (react-router, axios,
        Tailwind CSS; login + `Environment`/`Application` CRUD)

9.  Deployment domain — done
    -   Deployment model — done (`Deployment` entity, package-by-feature
        under `deployment/`, see [ADR-0020](DECISIONS/0020-deployment-status-model-and-scheduler.md))
    -   Status and history — done (`PENDING → RUNNING → SUCCESS|FAILED`
        state machine; history is the `Deployment` rows themselves,
        filterable by application/environment; see [ADR-0020](DECISIONS/0020-deployment-status-model-and-scheduler.md))
    -   Business validations — done (only one `RUNNING` deployment per
        application/environment link at a time, enforced by a partial
        unique index in PostgreSQL with a fast-path check in
        `DeploymentService`, see [ADR-0020](DECISIONS/0020-deployment-status-model-and-scheduler.md)
        and [ADR-0026](DECISIONS/0026-database-enforced-single-running-deployment.md))
    -   Business metrics — done (Micrometer `Gauge`/`Counter`/`Timer` on
        deployment status/completions/duration, three new Grafana panels,
        see [ADR-0021](DECISIONS/0021-deployment-business-metrics.md))

10. Kubernetes — done (local kind cluster, see [ADR-0030](DECISIONS/0030-local-kubernetes-with-kind-and-kustomize.md))
    -   Local deployment — done (kind, `make k8s-up`, plain manifests + Kustomize)
    -   ConfigMaps and Secrets — done (Kustomize generators, secrets from a
        gitignored file)
    -   Health probes — done (startup/liveness/readiness on Actuator
        health groups)
    -   Persistent storage — done (Postgres `StatefulSet` + PVC)

The project was wrapped up after step 10 (December 2026). The steps below
were deliberately left out; they are listed with the other limitations in
the [README](../README.md#limitations).

11. Helm — not done (one environment, Kustomize is enough; see ADR-0030)
    -   Parameterized deployment
    -   Environment-specific values

12. Production-readiness — partially done
    -   Logs and traces — structured JSON logs done ([ADR-0029](DECISIONS/0029-production-runtime-defaults.md));
        no log aggregation, no tracing
    -   Alerting — not done
    -   Backup and recovery — not done
    -   Performance and resilience — multi-replica safety done
        (ADRs 0026/0027/0030); no load testing

------------------------------------------------------------------------

# Success criteria before business development

The following questions should all have the answer "Yes":

-   Can someone clone and start the project easily?
-   Does Docker start correctly?
-   Does the frontend communicate with the backend?
-   Does the backend communicate with PostgreSQL?
-   Are environment variables managed properly?
-   Is the project documented?

If yes, the project is ready for business development.

------------------------------------------------------------------------

# Personal reminder

Always prioritize:

-   Understanding over speed
-   Simplicity over unnecessary complexity
-   Reproducibility over "works on my machine"
-   Documentation over memory
-   Small iterative improvements instead of large rewrites
