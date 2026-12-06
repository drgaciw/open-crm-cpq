# DRG-966 - Gateway route inspection endpoint - Owner decision brief

**Status:** Proposed
**Story:** DRG-966.
**Owner decision:** ____ (words) at ____ (time)

> Filed by a Claude Code session at drg's request. This is not an owner decision or approval. The status stays
> **Proposed** until drg decides. Deployment configuration is not changed by the code PR.

## What the code change does

The actuator `gateway` route inspection endpoint on the gateway's main port now requires the `Admin` app role
(roles only, no new claims). Bearer tokens and browser sessions both map app roles to authorities the same way the
other services do. Health and info stay public.

## Callers checked

No script, health check, harness, compose file, Dockerfile or other service in this repository calls the endpoint.
Health checks and the UAT scripts use `/actuator/health` only. `LOCAL_RUNTIME.md` mentions a route listing, which
the startup test reads in process. Operator tooling outside the repository is not visible and is unverified.

## Owner decisions (deployment config, not changed here)

1. Whether any operator or tool outside this repository reads the endpoint on the main port.
2. Whether deployments set a separate management port. With one, the endpoint is not served on the main port, and
   the management chain already refuses it. Setting it is a deployment change.
3. Whether to remove `gateway` from `management.endpoints.web.exposure.include` outside dev. That is a config
   change and stays with the owner.
4. Other actuator endpoints on the main port (for example the metrics scrape) are readable by any signed-in user.
   They are out of scope here.
