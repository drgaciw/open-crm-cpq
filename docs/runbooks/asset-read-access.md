# Installed-base read access

Asset list, item, history, supersede-chain, as-of reads, upcoming-renewal reports, and asset-churn reports require a human user with the Entra app role `InstalledBase.Read`, mapped to `ROLE_INSTALLED_BASE_READ`. JWT-backed reads also require a nonblank delegated `scp` claim. An authenticated caller with only general OpenCRM roles is denied; app-only and ambiguous JWTs without a delegated scope are denied even if they carry the role. The checked-in identity manifest declares this User role; it must still be provisioned and assigned in each actual Entra tenant before those users can read assets.

The tenant is taken from the authenticated principal's `tid` claim (`SecurityUtils` user context). It is never read from a header, body, or query parameter. `accountId`, `subscriptionId`, and `contractLineId` only narrow results inside that tenant. They cannot widen it. There is no account-grant source of truth yet (Decision Q11). A caller who holds `InstalledBase.Read` still sees every account in their tenant. Account isolation is a follow-up and is not this slice.

`tid` is the interim per-deployment tenant (ADR-016 / DRG-632), stored on `subscriptions.tenant_id`. Asset reads join `assets` to `subscriptions` and keep a row only when `subscriptions.tenant_id` equals the caller `tid`.

Fail closed:

- A caller with no `tid`, or a `tid` that is not a GUID, sees no rows. Item, history, and supersede-chain reads return 404 with the same body as a missing id. Lists, as-of reads, and both reports return an empty result.
- Assets whose subscription `tenant_id` is null are invisible to every read. Null means the provenance `tid` was absent or not a GUID when the subscription was created (DRG-662). That includes quote-service renewal-from-assets (`HttpAssetReadClient` sends the caller's token and is not changed here): those assets produce an empty installed base, so no renewal lines are built. Renewals still use DRG-549 pricing. Any data fix that backfills null tenants is S7-class (G04) and is out of scope.

A missing role stays 403. Cross-tenant reads return 404 or an empty result and do not reveal whether the row exists. Hops on a supersede chain that leave the caller's tenant are omitted.

In ordinary dev mode the web filter permits anonymous requests and does not authenticate bearer tokens; anonymous asset reads still fail closed with 403. Use JWT mode with a test `tid` and role, or explicitly enable the isolated local identity below. Non-dev profiles are not weakened.

## Isolated local development identity

The optional local identity grants the current user roles for development without an Entra assignment. It is an **unverified, shared development user**, not a real signed-in person. Never use it with shared, production, or customer data. It grants the currently known user roles, including commercial approval and administrative roles; it does not grant `Internal.Invoke`, bypass lifecycle holds, or replace separation-of-duties checks. Requests with an `Authorization` header and `/internal/**` do not receive this identity. The synthetic token is never forwarded to other services.

Run a **separate stack** with every browser-facing proxy, gateway, and service bound to loopback, on ports not used by another stack. Do not expose it through another gateway, dev server, tunnel, or reverse proxy. Loopback on a service alone cannot prevent an exposed local proxy from forwarding remote requests. Use a disposable local database and configure all service-to-service URLs to point to this stack, never to the shared stack.

On each servlet service and the isolated gateway, use the same test tenant UUID and these options:

```text
--spring.profiles.active=dev
--opencrm.env=local
--server.address=127.0.0.1
--opencrm.security.local-development.enabled=true
--opencrm.security.local-development.tenant-id=<test-tenant-uuid>
```

The option is off by default. Startup refuses it outside dev security mode, without the `dev` profile, without the explicit `local` marker, without a loopback service address, or without a canonical tenant UUID. Select unique `--server.port` values for each process. The gateway's dev routes support the same `*_URI` overrides as its default routes: set `CRM_SERVICE_URI`, `PRICING_SERVICE_URI`, `PRODUCT_SERVICE_URI`, `QUOTE_SERVICE_URI`, `APPROVAL_ROUTING_URI`, `DOCUMENT_GENERATION_URI`, `CONTRACT_ASSET_MANAGEMENT_URI`, `CONFIGURATION_ENGINE_URI`, `PRICEBOOK_SERVICE_URI`, and `AI_SERVICE_URI` to the isolated endpoints, including unused routes. Configure each service's downstream URLs as well.

For a browser, provide a separate, local-only Angular proxy configuration pointing `/api` to the isolated gateway; leave the committed `frontend/proxy.conf.json` unchanged. Bind the Angular dev server to `127.0.0.1` on its own port and set the gateway's `FRONTEND_URL` to that browser origin for CSRF. Do not use the already-running shared gateway or frontend. The configured tenant must match the seeded subscriptions' `tenant_id`: null-tenant rows and other tenants remain invisible, and no data is backfilled. If contract-asset-management is down, a gateway error or empty fallback does not verify asset access.

Rate limiting for `/api/v1/assets/**` is the gateway default `RequestRateLimiter` (Redis) on every route. Calls that reach contract-asset-management directly, skipping the gateway, are not limited. That residual is for Security to accept or reject.

The currently merged asset creation and history features have independent lifecycle and replay gaps; this access guard does not make those records complete or reliable. See the post-merge reviews on #713 and #719 before enabling downstream reliance. The legacy acceptance writer and the S4 asset-lifecycle hold are unchanged.
