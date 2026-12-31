# ADR 025: A person creates access keys that only read

## Status
Accepted (2026-12-30).

## Context
The MCP server lets an assistant read the platform in the name of a person. An assistant cannot sign in as people do: the access token lasts ten
minutes, the refresh token changes at each use and lives in a cookie, and nobody should give a password to a program. The assistants that run on a
person's machine send a fixed credential in a header. The MCP specification (2026-07-28) forbids the server to accept a token that was not made
for it, and to pass on the one it received.

## Decision
- A person creates a **key of their own**: 256 random bits after the prefix `tlk_`, which tells a person and a scanner of leaked secrets what it is. The
  answer that creates it is the only place where it shows. The database has its SHA-256 hash, as with a refresh token.
- It **lasts 90 days** and is not renewed: a new one is created.
- It is worth something only where it is exchanged: `POST /token/access-key` gives a normal access token of ten minutes. The route is under `token/`, which
  the platform gateway denies, so a key sent to the gateway as a bearer token is refused like any text that is not a token.
- The token has the role **`VIEWER`, whatever the role of the owner**. The kit refuses any write of that role in every service, so a key cannot
  write even if the program that uses it is wrong or was tricked.
- The **id of the key is the session** of the tokens it yields. Cancelling a key is revoking that session: the exchange stops at once, and the
  tokens in use stop everywhere at the next poll of the revocation list (15 s). Suspending a person, or signing out everywhere, cancels the keys
  as it does with the other sessions.
- The exchange asks again, each time, whether the owner is active and is not a `REQUESTER`. A requester has no key: a `VIEWER` reads what the staff reads.
- The owner sees and cancels their keys. An administrator does it for anyone in the organisation, and creates one for nobody, because whoever creates a
  key sees it. For other people the key does not exist (404).
- Unknown, expired and cancelled keys, and those of a person who may no longer read, are the same generic 401.

## Consequences
- Positive: no other service changes. Each one receives the token it always did, with the tenant and the person in it.
- Negative: a person whose role is `VIEWER` cannot create a key, because the kit refuses every write of that role, this one included. It is the same limit
  that keeps them from changing their own password.
- Negative: whoever copies a key reads the platform until it is cancelled or ends. That is why it ends, and why it only reads.
- The clients that ask for OAuth are not served by this. It is another way in, to be decided when it is needed.
