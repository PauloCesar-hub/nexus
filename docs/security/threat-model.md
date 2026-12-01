# Threat model: tenant isolation (STRIDE)

ROADMAP 14.3. **Last reviewed:** 2026-11-30.

**The question:** how could someone read, change, forge or disrupt the data of an organization
they do not belong to? Attacks inside one organization appear where the same control stops them.

**Not covered here:**
- The AI features have their own catalogue, [ai-security-tests.md](ai-security-tests.md).
- Supply chain and image security are in ADR-059 and ADR-061.

References are written as package.Class#method, relative to `com.nexus.api`.
`architecture.ThreatModelCatalogTest` fails if one is not an existing test. It proves that the
test exists, **not** that the test is strong. Mutation testing covers the part described in
[How it was checked](#how-it-was-checked).

## What we protect

1. **Tenant content:** projects, issues, comments, deployments, incidents, teams, automations.
2. **The existence of that content:** "it exists but is not yours" is already a leak.
3. **Identities and sessions:** passwords, refresh tokens, linked external identities.
4. **The audit trail.**
5. **Availability per tenant:** one tenant must not use up another's budget.

## Who attacks

| Attacker | What they have |
|---|---|
| **Anonymous** | Network access to the web and api origins |
| **Member of another organization** | A valid account, and real ids learned elsewhere. **This is the main attacker of this model.** |
| **Member of the same organization** | A valid role, but no access to a private project or an admin action |
| **Former member** | Tokens, open sockets and cached permissions from before the removal |
| **Pod in the same cluster** | Network access inside Kubernetes |

**Trusted, so not defended against:** whoever operates the database, the cluster, the secrets or
the configured identity provider. See [Residual risks](#residual-risks) R1 to R4.

## Trust boundaries

The processes are in the [container view](../architecture/container-view.md).

| | Boundary | What crosses it | Rule |
|---|---|---|---|
| B1 | Internet -> web / api | Every request | Deny by default (ADR-005). The client address comes only from trusted proxies (ADR-056) |
| B2 | web -> api | The user's token | The web client has no access of its own: the api decides everything (ADR-057) |
| B3 | Request -> tenant | Ids in the path, the body and filters | The tenant is never sent by the client. It is the organization that owns the resource, set only when access is granted (ADR-022) |
| B4 | Request -> background work | Outbox events | Consumers re-check the current state, inside the event's tenant (ADR-025) |
| B5 | api -> open socket | Realtime messages | Access is re-checked for every message, and messages carry ids only (ADR-031) |
| B6 | Nexus -> PostgreSQL, Redis, RabbitMQ | All tenants' data on shared connections | The application keeps tenants apart. **The stores do not** (R1, R2) |

## S - Spoofing: acting as someone else

| Threat | Control | Proof |
|---|---|---|
| Call the api without logging in | Every route outside a pinned allowlist answers 401 | `shared.security.DenyByDefaultIntegrationTest#everyRegisteredRouteOutsideTheAllowlistRejectsAnonymousCallers`, `shared.security.JwtAuthenticationFilterTest#nonCanonicalPathIsRejectedBeforeTokenOrAllowlistAreConsulted` |
| Forge or alter a token | HS256 is pinned; signature, issuer, audience and expiry are checked | `identity.infrastructure.security.JwtTokenValidatorTest#rejectsAnotherHmacAlgorithmEvenWithTheRightKey`, `identity.infrastructure.security.JwtTokenValidatorTest#rejectsUnsignedToken`, `identity.infrastructure.security.JwtTokenValidatorTest#rejectsATamperedToken` |
| Sign tokens with the public development secret | Startup is refused outside dev and test | `identity.infrastructure.security.JwtSecretGuardTest#devSecretRefusesToStartAnywhereElse` |
| Replay a stolen refresh token | Reuse revokes the whole family. Only the hash is stored. See R5 for the 10 s grace | `identity.RefreshTokenIntegrationTest#reusingARotatedTokenRevokesTheWholeFamily`, `identity.RefreshTokenIntegrationTest#theGraceIsBoundedAndThenItIsReuse`, `identity.RefreshTokenIntegrationTest#theGraceNeverRevivesALoggedOutFamily`, `identity.RefreshTokenIntegrationTest#loginReturnsAShortAccessTokenAndARefreshTokenStoredOnlyAsAHash` |
| Take over a local account through an external login with the same e-mail | Identities are keyed by (issuer, subject) and never linked by e-mail | `identity.OidcResourceServerIntegrationTest#anExistingLocalAccountIsNeverTakenOverByEmail`, `identity.OidcResourceServerIntegrationTest#untrustedTokensAreRejectedAndProvisionNothing` |
| Guess passwords | Per-account throttle, even for parallel bursts, plus per-IP limits | `identity.LoginThrottleIntegrationTest#aParallelBurstGetsAtMostFivePasswordChecks`, `identity.AuthRateLimitIntegrationTest#loginIsLimitedPerIpAcrossAccounts` |
| Wait for the **cleanup** to delete the evidence of a theft, or a password guess limit | Rows go only a day after they stop mattering: by the session's end, never the token's, and after the throttle window (ADR-071) | `identity.infrastructure.persistence.ExpiredCredentialCleanupIntegrationTest#anExpiredRotatedTokenOfALiveSessionStaysAndStillRevealsTheft`, `identity.infrastructure.persistence.ExpiredCredentialCleanupIntegrationTest#aBlockedAccountStaysBlocked`, `identity.infrastructure.persistence.ExpiredCredentialCleanupIntegrationTest#aTokenOfAnEndedSessionGetsTheSameAnswerBeforeAndAfter` |
| Read or change data **between Nexus and PostgreSQL or Redis**, or pretend to be one of them | Verified TLS and passwords. Nexus refuses to start without them, before any connection (ADR-072) | `shared.config.DataStoreTransportGuardTest#itRefusesBeforeAnyBeanIsCreated`, `shared.infrastructure.persistence.PostgresTransportSecurityIntegrationTest#anUntrustedCertificateAnotherHostNoTlsOrAWrongPasswordIsRefused`, `shared.infrastructure.ratelimit.RedisTransportSecurityIntegrationTest#anUntrustedCertificateIsRefused` |
| Escape the per-IP limits with a forged `X-Forwarded-For` | The header counts only from trusted proxies, rightmost address first | `identity.ClientAddressIntegrationTest#aForgedForwardedForIsIgnored`, `identity.ClientAddressIntegrationTest#theRightmostUntrustedAddressCountsNotWhatTheClientWroteBeforeIt` |
| Send fake platform alerts | A separate token, and nothing is written without it | `incident.AlertmanagerWebhookIntegrationTest#withoutTheRightTokenNothingIsWritten` |
| Open a socket without a valid token | CONNECT is refused | `realtime.RealtimeGatewayIntegrationTest#connectingWithoutAValidTokenIsRefused` |

## T - Tampering: changing another tenant's data

| Threat | Control | Proof |
|---|---|---|
| Write with another tenant's ids in the path, **on any route** | The access check gives the same 404 as a nonexistent id, and nothing is written | `shared.TenantRouteSweepIntegrationTest#anotherTenantsIdsInThePathLookNonexistentOnEveryRoute` |
| Use **my own** project, issue or organization in the path with another tenant's **child** id | Each child is looked up inside its parent | `shared.TenantRouteSweepIntegrationTest#anotherTenantsChildIdUnderMyOwnScopeLooksNonexistentOnEveryRoute` |
| Put another tenant's id in the **body** or a **filter** | References must belong to the resource's own project or organization | `shared.TenantRouteSweepIntegrationTest#anotherTenantsIdInABodyOrAFilterLooksNonexistentOnEveryRoute` |
| Learn about a private project or another organization from a **total** or a list across projects | Project ids come only from `VisibleProjectsQuery`. An assignment is not proof of access (ADR-069) | `shared.OverviewIntegrationTest#aMemberSeesNothingOfAPrivateProjectUntilAddedToItAndNothingAfterLeavingIt`, `shared.OverviewIntegrationTest#anIssueStillAssignedInAProjectTheCallerLostIsNotShown`, `shared.OverviewIntegrationTest#anotherOrganizationOfTheSameCallerIsNeverMixedIn`, `shared.OverviewIntegrationTest#anOutsiderGetsTheSameAnswerAsForAnOrganizationThatDoesNotExist` |
| Find a private project with the **project search**, or keep reading a lost project's incidents with an **old cursor** | The search filters only the visible projects. The incident list reads them again on every page (ADR-075) | `project.ProjectSearchIntegrationTest#neverFindsAProjectTheCallerCannotSee`, `incident.OrganizationIncidentsIntegrationTest#coversOnlyVisibleActiveProjectsAlsoInTheMiddleOfAListing` |
| Reach a tenant-dependent error before the access check, e.g. a version conflict | Access is checked first, then the version, then the workflow | `shared.TenantIsolationIntegrationTest#changingAnotherTenantsIssueWithAWrongVersionStillLooksLikeNotFound`, `shared.TenantIsolationIntegrationTest#changingAnotherTenantsIncidentIsRejectedAndLeavesItUntouched` |
| Use an **import** to learn about, or change, another project's issues through their ids | External ids are looked up only inside the project in the path (ADR-074) | `issue.IssueImportIntegrationTest#anotherTenantsIssueIdIsTreatedLikeAnUnknownOne`, `issue.IssueImportIntegrationTest#aRepeatedImportCreatesNothingEvenWhenTheIssueIsInTheTrash` |
| Put a **shell command** or an option in a repository address, for someone to paste into a terminal | An allowlist of characters, checked again by the web client (ADR-074) | `project.domain.valueobject.RepositoryUrlTest#refusesAnythingElse` |
| Add an outsider to a team | A team member must be a member of the organization | `shared.TenantIsolationIntegrationTest#aPersonFromAnotherOrganizationCannotBeAddedToMyTeam` |
| A departure in one organization changes another one's data | Clean-up is limited to the event's tenant | `issue.CrossTenantReconciliationIntegrationTest#leavingOneOrganizationTouchesOnlyThatOrganizationsAssignments` |
| Run one request in two tenants | A second tenant in one request fails | `shared.security.TenantContextTest#aSecondDifferentTenantInOneRequestFailsLoudly` |

The sweep's fixture is checked too: a made-up victim id would pass every attack
(`shared.TenantRouteSweepIntegrationTest#everyIdOfTheFixtureIsARealRow`).

## R - Repudiation: denying an action, or hiding it

| Threat | Control | Proof |
|---|---|---|
| Act without leaving a record | The record commits with the action: no record, no action. Every integration event must have a mapping | `audit.AuditTrailIntegrationTest#noAuditMeansNoAction`, `architecture.AuditCoverageArchitectureTest#everyIntegrationEventHasAnAuditMapping` |
| Edit or delete the trail | Triggers refuse UPDATE, DELETE and TRUNCATE. See R4 for the limit | `audit.AuditTrailIntegrationTest#theTableIsAppendOnlyWhoeverAsks` |
| Write a record into another tenant's trail | A record for a tenant other than the request's is refused | `audit.application.service.AuditRecorderTenantTest#aRecordForAnotherTenantThanTheRequestsIsRefused` |

## I - Information disclosure: learning another tenant's data

| Threat | Control | Proof |
|---|---|---|
| Read with another tenant's ids, or learn that they exist | The sweeps in section T compare status, headers and body with a nonexistent id. Only the timestamp may differ | `shared.TenantIsolationIntegrationTest#readingAnotherTenantsIssueLooksExactlyLikeANonexistentOne`, `organization.OrganizationMembersIntegrationTest#strangersGetTheSame404AsForANonexistentOrganization` |
| See a private project of my own organization | The same 404 as a nonexistent project | `project.ProjectVisibilityIntegrationTest#privateProjectIsInvisibleToOtherOrgMembersButVisibleToProjectMembersOwnersAndAdmins` |
| Keep reading after being removed or demoted | Cached permissions are invalidated. **Writes always ask the database** | `organization.AuthorizationCacheIntegrationTest#removingAMemberRevokesTheirReadsImmediately`, `organization.AuthorizationCacheIntegrationTest#ifAnInvalidationIsLostReadsMayLagButWritesNeverDo` |
| Follow another organization's project over realtime | The subscription is refused | `realtime.RealtimeGatewayIntegrationTest#anotherOrganizationsMemberIsRefusedAndReceivesNothing` |
| Keep an open socket after losing access, or after the token expires | Access and expiry are re-checked for every message, on every instance | `realtime.RealtimeGatewayIntegrationTest#losingAccessAfterSubscribingStopsTheMessages`, `realtime.MultiInstanceRealtimeIntegrationTest#aVisibilityChangeOnAIsEnforcedOnBRightAway`, `realtime.interfaces.websocket.StompInterceptorsTest#anExpiredSessionGetsNoMoreMessages` |
| Receive content in a realtime message | Messages carry ids only | `realtime.RealtimeGatewayIntegrationTest#aVisibleProjectsActivityArrivesWithIdsOnly` |
| Be notified about a project after losing access to it | Access is checked at delivery, and again when reading | `notification.NotificationIntegrationTest#someoneWhoLostAccessBeforeDeliveryGetsNothing`, `notification.NotificationIntegrationTest#revokingProjectAccessHidesAlreadyDeliveredNotifications` |
| Reach another project through text search or a cursor | Search is limited to the project, and a cursor works only with its own query | `issue.IssueTextSearchIntegrationTest#neverReachesAnotherProject`, `issue.IssueTextSearchIntegrationTest#aCursorBelongsToItsQuery` |
| Replay another user's stored response with their `Idempotency-Key` | Keys belong to one user | `shared.security.IdempotencyKeyIntegrationTest#keysArePerUserSoNobodyReplaysSomeoneElsesResponse` |
| Read another tenant's audit trail | Only its OWNER and ADMIN can. Strangers get the nonexistent 404 | `audit.AuditTrailIntegrationTest#onlyOwnersAndAdminsReadItAndStrangersCannotTellItExists`, `audit.AuditTrailIntegrationTest#anotherTenantsActionsNeverAppear` |
| Read another tenant's metric history | One Mimir tenant per organization, filtered by project | `incident.MetricHistoryIntegrationTest#samplesComeBackAsValuesOnlyInTheirTenantAndProject` |
| Find personal data in tokens, the audit trail or metric labels | Tokens carry no personal data, the trail no user text or e-mails, and labels no ids | `identity.infrastructure.security.JwtTokenValidatorTest#issuedTokenCarriesNoPersonalData`, `audit.AuditTrailIntegrationTest#theTrailNeverStoresUserTextOrEmails`, `shared.observability.BusinessMetricsIntegrationTest#noBusinessOrErrorTagEverCarriesAnId` |
| A thread keeps the previous request's user or tenant | Both are cleared after every request, failed ones included | `shared.security.TenantContextIntegrationTest#nothingLeaksIntoTheNextRequestOnTheSameThread`, `shared.security.TenantContextIntegrationTest#aFailingRequestIsCleanedUpToo` |
| Find out which e-mails have an account by logging in | One message, one password comparison, and the same throttling either way. Registration is the exception: R6 | `identity.application.service.LoginServiceTest#unknownEmailStillPaysForOneHashComparison`, `identity.LoginThrottleIntegrationTest#unknownAddressesAreThrottledIdenticallySo429sRevealNothing`, `identity.AccountLifecycleIntegrationTest#forgotPasswordAnswersTheSameForUnknownAddressesAndSendsNothing` |

## D - Denial of service: one tenant hurting another

| Threat | Control | Proof |
|---|---|---|
| Spend another tenant's request budget | It is charged only after access is granted, never from the path | `shared.ApiRateLimitIntegrationTest#outsidersCannotSpendAnotherTenantsBudget` |
| Use up the shared capacity | Per-user and per-tenant budgets. Other tenants keep theirs | `shared.ApiRateLimitIntegrationTest#aTenantOverItsBudgetGets429ForEveryMemberButOtherTenantsAreUnaffected`, `shared.ApiRateLimitIntegrationTest#aRefusedRequestNeverReachesTheDatabaseEvenWithAnIdempotencyKey` |
| Remove the limits by taking Redis down, or slow every request with a hung Redis | Limits fall back to each instance after 250 ms (R7) | `shared.infrastructure.ratelimit.RedisRateLimiterIntegrationTest#aHungStoreCostsAtMostTheShortTimeoutThenFallsBack`, `shared.infrastructure.ratelimit.FallbackRateLimiterTest#aFailureAnswersFromTheLocalLimiterInsteadOfThrowing` |
| Create objects without limit in a project or team | Caps that hold under concurrency. Not every resource has one | `deployment.EnvironmentIntegrationTest#theLimitHoldsUnderConcurrentCreates`, `team.TeamIntegrationTest#theMemberCapHoldsUnderConcurrentAdds` |
| **Flood people with notifications**, or a project with labels, through an import | Imported issues notify nobody, and an import can leave at most 200 labels. The number of issues has no limit | `issue.IssueImportIntegrationTest#everyIssueIsAuditedWithoutItsTextAndNobodyIsNotified`, `issue.IssueImportIntegrationTest#aProjectNeverGetsMoreThan200LabelsFromImports` |
| Start an endless automation loop | The graph of triggers and actions has no cycles | `automation.domain.model.AutomationDomainTest#theTriggerActionGraphIsAcyclic` |

## E - Elevation of privilege: doing more than the role allows

| Threat | Control | Proof |
|---|---|---|
| Act without the permission | The permissions are seeded and pinned. A member gets 403, a stranger 404 | `organization.RbacIntegrationTest#seededMatrixIsExactlyTheDocumentedOne`, `organization.RbacIntegrationTest#ownerAndAdminCanCreateProjectsMemberGets403AndNothingIsWritten`, `organization.RbacIntegrationTest#nonMemberStillGetsTheUniform404NotA403` |
| Import issues or change the repository link without managing the project | The manager check runs under the locks, before the input is judged. Previews need it too | `issue.IssueImportIntegrationTest#onlyManagersImportAndOnlyIntoAnActiveProject`, `issue.IssueImportIntegrationTest#onlyManagersLinkARepositoryAndOnlyOnAnActiveProject` |
| An ADMIN takes over the organization, or it ends up without an owner | Only an OWNER manages owners. The last one cannot leave or be demoted | `organization.OrganizationMembersIntegrationTest#adminManagesMembersAndAdminsButNeverOwners`, `organization.OrganizationMembersIntegrationTest#theOnlyOwnerCanNeitherLeaveNorBeDemoted` |
| Use a permission lost while waiting for a lock | Operational writes check access again under the locks (ADR-043) | `deployment.EnvironmentIntegrationTest#managerDemotedWhileWaitingForProjectCannotCreateEnvironment`, `incident.IncidentIntegrationTest#anAdminDemotedWhileWaitingForTheProjectCannotCreateARule`, `deployment.DeploymentIntegrationTest#promotionToProductionIsCheckedAfterProjectLock` |
| Regain old access by rejoining | Leaving removes the project and team memberships | `project.ProjectVisibilityIntegrationTest#leavingTheOrganizationRemovesProjectMembershipsSoRejoiningDoesNotRestoreAccess`, `team.TeamIntegrationTest#leavingTheOrganizationRemovesYouFromItsTeamsInTheSameTransaction` |
| Keep using a deactivated account | Existing tokens and sockets stop working | `identity.AccountLifecycleIntegrationTest#deactivationRejectsAnExistingTokenOnOrganizationRoutes`, `realtime.RealtimeGatewayIntegrationTest#deactivatedSocketStopsReceivingEvents` |
| Send messages to other clients through the socket | Clients cannot send | `realtime.RealtimeGatewayIntegrationTest#clientsCannotSendMessages` |
| Skip another context's access checks in new code | Contexts may only call each other's application layer | `architecture.LayeringArchitectureTest#contextsTalkOnlyThroughApplicationLayer` |

## Residual risks

"Accepted" means an ADR records the decision. "Open" means nobody has decided yet, or the work
is not done.

| | Risk | Status |
|---|---|---|
| **R1** | **PostgreSQL does not separate tenants.** There is no row-level security, so one query without its tenant condition leaks data. Protection depends on the access services, the sweep and code review. Row-level security would be a second layer. It needs an ADR: pooled connections, background consumers and the query plans are all affected | **Open** |
| **R2** | **RabbitMQ (off by default) has no TLS setting, and nothing checks it.** Since 2026-11-30, PostgreSQL and Redis need verified TLS and a password, or Nexus does not start (ADR-072). Nexus uses one Redis user, without ACLs, and cannot make the servers refuse other clients without TLS | **Reduced.** Decide on RabbitMQ before turning it on in production |
| **R3** | **Outgoing traffic from pods is not restricted**, so a compromised pod can connect anywhere it can reach | **Open**, recorded in the Kubernetes README |
| **R4** | **The audit trail is append-only for the application, not for the database owner.** The application uses the owner's account, which can drop the triggers. There is no separate low-privilege account and no copy elsewhere | **Open** |
| **R5** | **A stolen refresh token works for up to 10 s after its rotation** without counting as reuse, with at most 8 successors. Several web replicas need this | Accepted (ADR-020) |
| **R6** | **Registration reveals whether an e-mail has an account** (409). The per-IP limit slows this down | Accepted (ADR-019) |
| **R7** | **With Redis down, N instances allow up to N times the limit**, the per-IP login limit included. The per-account throttle uses PostgreSQL and is not affected | Accepted (ADR-036) |
| **R8** | **After a logout or password change, an access token works until it expires**, for up to 15 minutes. Deactivating the account takes effect immediately | Accepted (ADR-020) |
| **R9** | **Anyone who knows an e-mail can lock its login** by sending wrong passwords. The lock is temporary, and a password reset clears it | Accepted (ADR-023) |
| **R10** | **Used and expired account link tokens (`user_tokens`) are never purged.** The table keeps growing. Only hashes are stored. Refresh tokens and login throttle rows are purged since 2026-11-30 (ADR-071) | **Open** for `user_tokens`, with no scheduled job |
| **R11** | **If a cache invalidation is lost, reads may use old permissions** until the entry expires. Writes never do | Accepted (ADR-034) |

## What the sweep does not prove

- **Timing.** It compares responses, not how long they take. Only login has a timing test.
- **Lists without an id in the path.** `GET /organizations`, `/me` and `/me/notifications`
  depend on the caller. Other tests cover them.
- **Ids in a body or filter that the contract does not mark as UUIDs**, or that are nested
  inside a body object. **The test would not notice a new one.** Today there is one: with the source
  `NEXUS`, an import's `externalId` is an issue id. It has its own test
  (`issue.IssueImportIntegrationTest#anotherTenantsIssueIdIsTreatedLikeAnUnknownOne`).
  In a path, every id is attacked whatever its type, the issue key (`PRJ-1`) included.
- **Realtime and background consumers.** They are not HTTP routes. Their tests are listed above.
- **The assistant.** AI is off in the sweep. Its tenant tests are in the AI catalogue.

## How it was checked

**Mutation testing of the route sweep (2026-11-30).** Eleven ownership checks were removed one at
a time, in a separate worktree. Each run of the first round also included seven existing test
classes: tenant isolation, comments and labels, incidents, deployments, environments,
notifications and automations.

| Check removed | Sweep | The seven existing classes |
|---|---|---|
| A comment belongs to the issue | caught | caught |
| A label belongs to the project | caught | caught |
| An incident belongs to the project | caught | caught |
| **An alert rule belongs to the project** | caught | **missed** |
| A deployment belongs to the project | caught | caught |
| A deployment's target environment belongs to the project | caught | caught |
| `environmentId` when opening an incident | caught | caught |
| `environmentId` when creating an alert rule | caught | caught |
| **`environmentId` in a metric sample** | **missed, then caught** | caught |
| `environmentId` in an automation | caught | caught |
| A notification belongs to its recipient | caught | caught |

- **The gap it closed:** none of the seven classes noticed when the alert rule check was removed.
  The check has always been in the code. Without it, another organization's rule id gets a
  **500 instead of a 404**, which reveals that the rule exists.
- **Correction (2026-11-30).** This page used to say that, without the check, a manager in another
  organization could **disable** the rule. **That was wrong:** it assumed the result from the
  missing check, but nobody had looked at the response or the database. When the attack was
  repeated, `AuditRecorder` refused to record another tenant's event in this request. The whole
  change was rolled back, and none of the tables the sweep compares had changed. This protection
  applies only across tenants, and only to changes that are audited.
- **The gap in the sweep itself:** its first version caught 10 of 11. Without its check, the metric
  sample endpoint accepted any environment id. The victim's id and a nonexistent one got the same
  answer, and nothing was written. The body attack now also requires a 4xx. After that change, the
  clean run passed, and the four body mutants were run again: all were caught. The other seven were
  not run again, because the change only affects the body attack.

**Not mutation-tested in this review:** the other rows, the new realtime test included. Many of
those tests have mutation results in their own ADRs.

## Keeping this up to date

1. **New route:** the sweep attacks it once it is in `docs/api/openapi.json`. An unknown id or
   body fails the test. Add it to the fixture, never to `NOT_404` without a reason.
2. **New kind of boundary** (a store, an async hop, an external system): add its threats here
   with the test that proves each control. If there is no test, add a residual risk.
3. **A residual risk changes:** update it in the same PR as the ADR.
