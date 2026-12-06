# DRG-959 (CAM part): e-signature webhook authentication

Status: Proposed
Owner decision: (blank, drg)

## Landed in this change (no secret needed)

- The stub provider webhook route needs a service token with `Internal.Invoke`. User roles, including `Admin`, are refused.
- The webhook controller exists only under the `dev` and `test` profiles. Other profiles have no such route.
- Replay: a repeated `deliveryId` for the same envelope is a no-op in `SignatureCoordinationService` (existing behaviour, unchanged).

## Needs an owner decision (G05)

A real provider will push webhooks from outside, with no Entra token. Its path needs request-signature verification (HMAC over the body with a per-provider secret, plus a timestamp window) or a gateway-side service identity.

| Id | Question | Default if undecided |
| -- | -- | -- |
| D1 | Which provider, and who provisions the signing secret? | None. No real provider route is added. |
| D2 | Verify the provider signature in CAM, or terminate it at a dedicated ingress? | In CAM, on a route outside `/api/v1`. |
| D3 | Replay window and delivery-id retention | Reject bodies older than 5 minutes; keep the existing delivery-id dedupe. |

## Not covered here

Envelope send, void and get roles and tenant columns (DRG-959 AC-3, DRG-958 owner) are separate.
