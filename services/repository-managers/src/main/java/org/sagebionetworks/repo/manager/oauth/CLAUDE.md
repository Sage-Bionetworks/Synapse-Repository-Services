# manager/oauth

OAuth 2.0 / OpenID Connect provider logic — token issuance, consent, and OIDC claim population. Uses `io.jsonwebtoken` (JJWT) for JWT signing/verification, distinct from the rest of the manager layer.

## Claim-provider plugin registry

Each OIDC claim is produced by its own `OIDCClaimProvider` `@Service` bean (`claimprovider/` — e.g. `EmailClaimProvider`, `CompanyClaimProvider`, `GA4GHPassportClaimProvider`). They are assembled into a `Map<OIDCClaimName, OIDCClaimProvider>` in `ManagerConfiguration.claimProviders(List<OIDCClaimProvider>)` — the map is keyed by the provider's declared `OIDCClaimName`.

**To support a new claim, add a new `OIDCClaimProvider` `@Service`** keyed to its `OIDCClaimName`; it is picked up automatically. Do not add claim logic to a central method — the registry is the extension point. A claim with no registered provider is simply never populated.

## Run access tokens

The RFC 8693 token exchange issues an executor's OAuth client an access token that acts for a run's run-as user.
Its signed `act`, `synapse_task_id` and `synapse_run_id` claims (`ClaimsJsonUtil`) reach managers as `CallersContext.actorClientId`, `taskId` and `taskRunId` on `UserInfo.getContext()`, and async jobs keep that context.
Such a token may never record consent, start work, or change the executor registry.
`@RequiredScope` does not see `act`, so every such call checks `TaskRunManager.isActingForClient` itself.

## Notes

- Consent/claim decisions gate what user data is released into tokens — treat the claim providers as the authorization surface for released PII, not just formatting.
