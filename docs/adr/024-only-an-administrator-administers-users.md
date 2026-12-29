# ADR 024: Only an administrator or a service administers users

## Status
Accepted (2026-12-29).

## Context
ADR-020 gave the credential and session-revoke routes an authorisation rule of their own, by the caller's role. The user routes (initiate, update, activate, suspend, deactivate) relied only on the generic check of the kit, which goes by HTTP method and cannot tell an administrative route from an ordinary one. The role of a user decides what the whole platform lets that person do, so who may set it has to be decided here, where the user lives.

## Decision
- Creating a user, updating it (name and role) and moving it through its lifecycle require the role `ADMIN` or `SERVICE`. Any other role gets a 403 `ERR-USR-00403`.
- The rule is in the use cases (`UserAdministration`), as in ADR-020, and runs first: a refused call reads and writes nothing, so the answer does not tell whether the user or the email exists.
- `SERVICE` stays allowed because two flows need it: the bootstrap client creates the first administrator of an organisation, and the identity-federation service provisions users at their first external login.
- The role comes from `X-Role`, which the kit filter overwrites with the role of the verified token. With the security off (local development) there is no role and the check is skipped, as in ADR-020.
- Reading users (single and collection) keeps the generic check and the tenant scope of ADR-023.

## Consequences
- Positive: a user's role and status change only by the decision of an administrator, and the five routes follow one rule in one place.
- Negative: people can no longer change their own name through `update`, because the same payload carries the role. If a profile page needs it, it gets its own route with only the name.
- The rule is covered by unit tests per role and by `UserAdministrationIT`, which goes over HTTP with the security on and tokens signed for each role.
