# AEM External Auth Demo

This project shows how to make AEM trust an **outside server** to log users in, instead of
managing usernames and passwords itself.

Think of it like this: AEM is a secure office building. Normally the building keeps its own
list of employees. This demo makes the building call an **outside HR office** (the Express
server) to ask "is this person who they say they are?" — and if HR says yes, AEM lets them in
and sets up everything they need.

---

## What Is In This Project

| Piece | What it is |
|-------|-----------|
| `aem-mock-idp/` | A tiny Node.js server that pretends to be an HR office. It holds a fake list of users and groups. |
| `core/` | A Java OSGi bundle that runs inside AEM. It knows how to talk to the Node.js server. |
| `ui.config/` | OSGi configuration files that tell AEM how to use the bundle. |

---

## Quick Start

**Step 1 — Start the fake HR office (Express IDP)**

```bash
cd aem-mock-idp
cp .env.example .env    # the API key defaults to mock-idp-secret-key
npm install
npm start               # now listening on http://localhost:3000
```

**Step 2 — Smoke-test it**

```bash
# Ask HR: is testuser's password correct?
curl -s -X POST \
  -H "Authorization: Bearer mock-idp-secret-key" \
  -H "Content-Type: application/json" \
  -d '{"username":"testuser","password":"password123"}' \
  http://localhost:3000/authenticate

# Wrong password → 401
curl -s -X POST \
  -H "Authorization: Bearer mock-idp-secret-key" \
  -H "Content-Type: application/json" \
  -d '{"username":"testuser","password":"wrong"}' \
  http://localhost:3000/authenticate

# See what groups exist
curl -s -H "Authorization: Bearer mock-idp-secret-key" \
  http://localhost:3000/groups
```

**Step 3 — Deploy the AEM package**

```bash
cd aem-external-auth-demo
mvn clean install -PautoInstallSinglePackage
```

**Step 4 — Log in to AEM**

Go to `http://localhost:4502` and sign in with `testuser` / `password123`.
AEM will call the Express server to check the password, then sync the user and their groups
into the repository.

---

## The Fake Users

| Username | Password | Groups |
|----------|----------|--------|
| testuser | password123 | ext-content-authors |
| adminuser | admin123 | ext-content-authors, ext-site-admins |

These are defined in `aem-mock-idp/src/data/users.js`. In a real project you would replace
this file (and the network calls that read it) with calls to your real identity provider.

---

## What Happens When You Log In

Here is the full journey from "submit password" to "session open":

```
You type username + password → AEM login form → POST /j_security_check
```

### The Security Line (JAAS)

AEM uses a system called **JAAS** to run login modules one after the other, like a line of
security checkpoints. Each checkpoint has a **ranking number** — higher number means it runs
earlier.

```
Checkpoint 1: TokenLoginModule     ranking ~200   (AEM built-in)
Checkpoint 2: ExternalLoginModule  ranking  150   (our bundle)
```

**Why does order matter?** See the section [JAAS Ranking — Why 150 Matters](#jaas-ranking--why-150-matters).

### Checkpoint 1 — TokenLoginModule (ranking ~200, runs first)

This module handles cookie-based "stay logged in" tokens. On a fresh password login it sees
`SimpleCredentials` (username + password), shrugs, and lets the next checkpoint handle it.
The important thing is that it **sets itself up** during this step so it is ready in the
commit phase later.

### Checkpoint 2 — ExternalLoginModule (ranking 150, runs second)

This module hands the username and password to our Java bundle (`MockExternalIdentityProvider`),
which calls the Express server:

```
POST http://localhost:3000/authenticate
Authorization: Bearer mock-idp-secret-key
{ "username": "testuser", "password": "password123" }
```

If the Express server returns 200, the module marks the login as successful and triggers
**three things** to happen during the commit phase.

---

## The Three Things That Happen After a Successful Login

### Thing 1 — IDP Sync (Layer 1)

AEM creates or updates a **user node** in the JCR:

```
/home/users/aem-external-auth-demo/testuser
  rep:externalId   = "testuser;mock-idp"
  rep:lastSynced   = <now>
  profile/email    = testuser@example.com
  profile/givenName = Test
```

AEM also creates a **group node** for every group the user belongs to:

```
/home/groups/aem-external-auth-demo/ext-content-authors
  rep:externalId  = "ext-content-authors;mock-idp"
  rep:lastSynced  = <now>
```

**AEM does not store the password.** `rep:password` is absent on external users — the
Express server is the only place the password lives.

**Sync only happens when the data is stale.** Each node has a `rep:lastSynced` timestamp.
AEM compares it to the configured expiry:

| Timer | Config property | Default in this demo |
|-------|----------------|----------------------|
| User data re-fetch | `user.expirationTime` | 1 hour |
| Group data re-fetch | `group.expirationTime` | 1 day |

On the **second login within 1 hour**, AEM skips the Express calls entirely and uses the
data already in the JCR.

**Why separate timers?** User properties like email can change. Group metadata (display name)
almost never changes. Checking the Express server every hour for user data but only once a
day for group data is a sensible trade-off.

---

### Thing 2 — Dynamic Membership (Layer 3)

> *This one has a confusing name — "Layer 3" appears after "Layer 2" in the config reference
> but it runs before it in time. Think of the numbers as configuration areas, not steps.*

When AEM knows which groups a user belongs to, it has two ways to record that:

**Option A (classic):** Add the user's ID into the group node's `rep:members` array.

**Option B (dynamic, what we use):** Write the group names onto the **user node** itself.

```
/home/users/.../testuser
  rep:externalPrincipalNames = ["ext-content-authors"]
```

We use Option B (`user.dynamicMembership=true`). Why? Imagine 10,000 users all logging in at
the same time. With Option A, every login tries to add itself to the same group node — they
all queue up fighting to write the same piece of data. With Option B, each login only writes
to its **own** user node. No fighting.

We also have `group.dynamicGroups=true`. This means AEM creates the group node in
`/home/groups/...` but never puts `rep:members` on it. The group node exists so you can
see it in CRXDE and set display names, but membership is tracked on the user node.

**Two separate properties are written on the user node — one for external groups, one for local groups:**

```
/home/users/.../testuser
  rep:externalPrincipalNames      = ["ext-content-authors"]
  rep:externalLocalPrincipalNames = ["contributor"]
```

| Property | What it holds | Where it comes from |
|----------|--------------|---------------------|
| `rep:externalPrincipalNames` | Groups that live in the external IDP (e.g. `ext-content-authors`, `ext-site-admins`) | Written during user sync when `user.dynamicMembership=true` |
| `rep:externalLocalPrincipalNames` | Built-in AEM local groups (e.g. `contributor`) | Written during group sync from `group.autoMembership` |

**Why two separate properties?** The principal resolution engine needs to know which groups
to look up in the external provider and which to look up in the local JCR. Mixing them in
one list would force Oak to try every name against both providers on every request.

---

### Thing 3 — Principal Cache / rep:cache (Layer 2)

Before opening your JCR session, AEM needs a complete list of every group you belong to so
it can check permissions. Computing this list means reading `rep:externalPrincipalNames` and
possibly following group memberships up the tree. Doing this on **every single request**
would be slow.

The solution is **rep:cache**: after computing the list once, AEM writes it to:

```
/home/users/.../testuser/rep:cache
  rep:principalNames = ["ext-content-authors", "contributor", "users", "everyone"]
  rep:expiration     = <timestamp when this expires>
```

`rep:principalNames` is a **merged view** of all three sources:
- `rep:externalPrincipalNames` on the user node (`ext-content-authors`) — external IDP groups
- `rep:externalLocalPrincipalNames` on the user node (`contributor`) — local groups from `group.autoMembership`
- Built-in implicit groups every JCR user belongs to (`users`, `everyone`)

On every request within the TTL, AEM reads straight from `rep:cache` — no traversal needed.

**rep:cache stampede warning.** If `cacheExpiration` is set to a short value (like 30 seconds)
on a busy server, all users' caches expire around the same time. Hundreds of threads race to
recompute and rewrite the cache simultaneously — this is called a **cache stampede** and it
can freeze AEM. Setting `cacheMaxStale` to a non-zero value lets threads serve slightly stale
cache data while one thread updates it, preventing the stampede.

---

### The Commit Phase — Token Writing

After all three things above, JAAS enters its **commit phase**. The checkpoints run again in
the same order:

1. `TokenLoginModule.commit()` runs. Because it was initialized in Step 1, `tokenProvider` is
   not null. It creates an AEM session token and writes it to the response cookie.
2. `ExternalLoginModule.commit()` runs and returns.

The browser receives a valid cookie and is redirected to the home page.

---

## JAAS Ranking — Why 150 Matters

This is the most confusing part of the setup and the source of a silent, hard-to-diagnose bug.

### The bug at ranking 500

If you set `jaas.ranking=500`, `ExternalLoginModule` runs **before** `TokenLoginModule`:

```
LOGIN PHASE:
  [1] ExternalLoginModule (500) → succeeds
      The SUFFICIENT flag fires: "I'm done, stop here."
      TokenLoginModule.login() is NEVER called.

COMMIT PHASE:
  [1] ExternalLoginModule.commit() → returns
      The SUFFICIENT flag fires again: stop.
      TokenLoginModule.commit() is NEVER called.
```

`TokenLoginModule.commit()` was never called, so no session token was created. AEM writes an
**empty token** into the cookie. The browser gets redirected to the home page — it looks like
login worked.

On the very next page load, AEM reads the empty token from the cookie:

```
new TokenCredentials("")  →  IllegalArgumentException: Invalid token ''
```

AEM kicks the user back to the login screen. Login appears to work but immediately fails.
This happens **silently** — no obvious error in the UI.

### Why 150 fixes it

With `jaas.ranking=150`, `TokenLoginModule` (ranking ~200) runs first:

```
LOGIN PHASE:
  [1] TokenLoginModule (200) → sees a password login, does nothing,
                               but initializes tokenProvider for later ✓
  [2] ExternalLoginModule (150) → succeeds, SUFFICIENT fires, stop.

COMMIT PHASE:
  [1] TokenLoginModule.commit() → tokenProvider is initialized ✓
                                  creates token, writes cookie ✓
  [2] ExternalLoginModule.commit() → SUFFICIENT fires, stop.
                                     (token already written, we're good)
```

**The rule:** `ExternalLoginModule`'s ranking must be **lower than `TokenLoginModule`'s
ranking (~200)**. The value 150 is a safe default. Do not set it higher than 199. There is
no warning when you get this wrong — you just see a login loop.

---

## Groups and Permissions — Why repoinit Needs a Special Flag

Repoinit is a script that runs **once at AEM startup** to create paths, set properties, and
write ACLs. We use it to give our external groups permission to read and write content.

The problem: **external groups do not exist in the JCR at startup.** They only get created
in `/home/groups/...` when the first user who belongs to them logs in. Repoinit runs before
any user has logged in.

A normal repoinit ACL line like this would fail:

```
set ACL for ext-content-authors
  allow jcr:read on /content
end
```

Error: `Authorizable not found: ext-content-authors`

### The fix: `ACLOptions=ignoreMissingPrincipal`

```
set ACL for ext-content-authors (ACLOptions=ignoreMissingPrincipal)
  allow jcr:read on /content
end
```

This tells repoinit: "I know this group does not exist yet. Write the ACL entry using just
the name. The group will be created later."

The ACL entry is stored in the JCR with the principal name `ext-content-authors`. When a
user logs in and `ExternalGroupPrincipalProvider` reads their `rep:externalPrincipalNames`,
it creates a principal object whose name is `ext-content-authors`. AEM compares that name
against the ACL entry — it matches — permission granted. **No group node is required for
permission checking. Only the name has to match.**

### Why you also need `importBehavior=besteffort`

Oak has its own separate check that validates principals when ACLs are written. Even with
`ignoreMissingPrincipal`, the standard Oak behaviour (`ABORT`) will still throw
`Unknown principal ext-content-authors` when repoinit tries to write the ACL at runtime.

The fix is `AuthorizationConfigurationImpl.cfg.json` with `importBehavior=besteffort`. This
tells Oak: "if you don't recognize a principal name, write the ACL entry anyway." AEM Cloud
Service uses this mode by default; local development requires you to configure it explicitly.

### Why you also need to disable the AEM analyser's Oak execution check

The `aemanalyser-maven-plugin` validates your package before it deploys. By default (in
version 1.6.20) it **executes** the repoinit script against a plain in-memory Oak repository
that has no external principal providers and uses the `ABORT` behaviour. The external groups
will always fail that check.

In `all/pom.xml` we set `<repoInitValidation>false</repoInitValidation>` to disable the Oak
execution check. The syntax-only check (`CheckRepoinit`) still runs and will catch typos.
The execution check is not useful here because the in-memory Oak will never know about your
external groups regardless of how the ACLs are written.

### Why `create group` is wrong here

An earlier approach was to add `create group ext-content-authors` before the ACL lines.
This passes the analyser but creates a **local** JCR group. When the external sync runs, it
finds a group with that name already in the JCR (with no `rep:externalId`) and either
updates it (turning it into an adopted external group) or conflicts with it. This is fragile
and semantically incorrect. `ignoreMissingPrincipal` is the right tool.

---

## AEM Home Page Access — Why Group Membership Matters

Getting path permissions right is only half the story. The AEM author interface (the page at
`/aem/start.html`) only renders its navigation shell when the user belongs to the built-in
`contributor` group. Without it, the user is logged in but sees nothing useful.

When an external group is synced (e.g. `ext-content-authors`), the sync handler reads
`group.autoMembership: ["contributor"]` and writes `contributor` into
`rep:externalLocalPrincipalNames` on each user node that belongs to that group. This is
the mechanism by which a local built-in group gets associated with an external user.

This happens at **sync time** (when the user logs in), not at startup, which is why it
cannot be done in repoinit — the external group does not exist in the JCR yet when repoinit runs.

| Group | What it gives you |
|-------|------------------|
| `contributor` | Access to the AEM author UI shell and navigation tiles |

---

## What to Look for in CRXDE

After logging in with `testuser`, open CRXDE Lite at `http://localhost:4502/crx/de`.

### User node

Path: `/home/users/aem-external-auth-demo/testuser`

| Property | What it means |
|----------|--------------|
| `rep:externalId` | This user came from an external IDP. Value: `testuser;mock-idp` |
| `rep:lastSynced` | When AEM last called the Express server for this user |
| `profile/email` | Copied from the IDP response via `user.propertyMapping` |
| `rep:externalPrincipalNames` | External IDP groups this user belongs to (e.g. `ext-content-authors`). Written because `user.dynamicMembership=true` |
| `rep:externalLocalPrincipalNames` | Local AEM groups this user inherits via `group.autoMembership` (e.g. `contributor`). Written at group sync time |
| `rep:password` | Should be **absent**. If it is here, this user was created locally, not externally |

### Cache node

Path: `/home/users/aem-external-auth-demo/testuser/rep:cache`

| Property | What it means |
|----------|--------------|
| `rep:principalNames` | The full list of group names used for permission checks |
| `rep:expiration` | Unix timestamp (ms) when AEM will recompute this list |

### Group node

Path: `/home/groups/aem-external-auth-demo/ext-content-authors`

| Property | What it means |
|----------|--------------|
| `rep:externalId` | This group came from an external IDP |
| `rep:lastSynced` | When AEM last refreshed this group from the IDP |
| `rep:members` | Should be **absent** because `group.dynamicGroups=true` |

---

## Configuration Files

### `ExternalLoginModuleFactory-mock.cfg.json`

Registers `ExternalLoginModule` in AEM's JAAS stack and wires it to our IDP and sync handler.

| Property | Value | Why |
|----------|-------|-----|
| `idp.name` | `mock-idp` | Must match `ExternalIdentityProvider.getName()` in the Java code |
| `sync.handlerName` | `mock-sync` | Must match `handler.name` in `DefaultSyncHandler-mock.cfg.json` |
| `jaas.ranking` | `150` | Must be less than `TokenLoginModule`'s ranking (~200). See the JAAS section above |

**Do not change this file.** The ranking value of 150 is load-bearing. Setting it higher than
199 causes the silent login-loop bug described above.

---

### `DefaultSyncHandler-mock.cfg.json`

Controls how AEM syncs data from the IDP and records group membership.

```
handler.name           must match sync.handlerName in ExternalLoginModuleFactory
```

**IDP sync timers (Layer 1)**

```
user.expirationTime    how long before user properties are re-fetched from the IDP (e.g. 1h)
group.expirationTime   how long before group properties are re-fetched (e.g. 1d)

user.propertyMapping   maps IDP JSON fields to JCR properties
                       format:  "jcr/path=idpFieldName"
                       example: "profile/email=email"

user.disableMissing    if true, disable the JCR user when the IDP no longer knows them
```

**Group membership (Layer 3)**

```
user.dynamicMembership  true  → write rep:externalPrincipalNames on the user node
                                (fast, no write contention on group nodes)
                        false → add the user to the group's rep:members array
                                (slow at scale, avoid for external auth)

group.dynamicGroups     true  → create group nodes but never write rep:members
                        false → write rep:members on group nodes

group.autoMembership    list of local AEM groups that ALL synced external groups join
                        at sync time. ["contributor"] is written into
                        rep:externalLocalPrincipalNames on each user node, giving
                        external users access to the AEM author UI shell.
                        This is DIFFERENT from user.autoMembership — see below.

user.autoMembership     list of local AEM groups that individual USERS (not groups)
                        join at sync time. Empty [] in this demo because we handle
                        local group membership at the group level via
                        group.autoMembership instead.
```

---

### `UserConfigurationImpl.cfg.json`

Controls the rep:cache (Layer 2).

```
cacheExpiration   milliseconds before the principal name list is recomputed
                  0 = cache disabled (slow; every request traverses group memberships)
                  recommended: 3_600_000 (1 hour)

cacheMaxStale     milliseconds beyond expiry that stale cache data may be served
                  0 = all threads wait for one writer to update the cache
                      (causes a stampede on busy servers when caches expire together)
                  recommended: half of cacheExpiration (e.g. 1_800_000)
```

---

### `RepositoryInitializer~aem-external-auth-demo.cfg.json`

Runs once at AEM startup to create content paths and write ACLs for external groups.

```
scripts   array of repoinit statements. Each array element becomes one line in the
          joined script. Multi-line blocks (set ACL for ... end) must be split across
          multiple elements — one element per line.
```

The ACLs use `ACLOptions=ignoreMissingPrincipal` because the external groups do not exist
at startup. See [Groups and Permissions](#groups-and-permissions--why-repoinit-needs-a-special-flag).

---

### `AuthorizationConfigurationImpl.cfg.json`

Tells Oak to accept ACL entries for principals it does not recognise yet.

```
importBehavior   besteffort  → write the ACE even if the principal is unknown
                 abort       → throw an error if the principal is unknown (Oak default)
                 ignore      → silently skip ACEs for unknown principals
```

Must be `besteffort` for `ignoreMissingPrincipal` to work at AEM runtime on a local SDK.
AEM Cloud Service uses `besteffort` by default.

---

## Express IDP Endpoints

All endpoints require `Authorization: Bearer <API_KEY>`.

| Method | Path | Description |
|--------|------|-------------|
| `POST` | `/authenticate` | Validate credentials. Body: `{ username, password }` |
| `GET`  | `/users` | List all users |
| `GET`  | `/users/:id` | Get one user by ID |
| `GET`  | `/groups` | List all groups |
| `GET`  | `/groups/:id` | Get one group by ID |
| `GET`  | `/permissions/:userId` | Show all JCR permissions for a user across their groups |

**Why does AEM call `/users/:id` AND `/groups/:id` for a group?**

When the sync handler resolves an external identity during group sync, it does not know
whether the identity is a user or a group. It tries `/users/:id` first (404), then falls
back to `/groups/:id` (200). This two-step probe is expected and not an error.

---

## Key Files

| File | What it does |
|------|-------------|
| `aem-mock-idp/src/data/users.js` | Fake user records |
| `aem-mock-idp/src/data/groups.js` | Fake group records |
| `MockExternalIdentityProvider.java` | Calls the Express server; implements `ExternalIdentityProvider` |
| `MockExternalUser.java` | Represents one external user from the IDP |
| `MockExternalGroup.java` | Represents one external group from the IDP |
| `ExternalLoginModuleFactory-mock.cfg.json` | Wires IDP + sync handler into JAAS; sets `jaas.ranking=150` |
| `DefaultSyncHandler-mock.cfg.json` | Sync timers, property mapping, dynamic membership |
| `UserConfigurationImpl.cfg.json` | rep:cache TTL and stale tolerance |
| `AuthorizationConfigurationImpl.cfg.json` | Oak `importBehavior=besteffort` |
| `RepositoryInitializer~aem-external-auth-demo.cfg.json` | Repoinit: content paths and ACLs |

---

## Build Commands

```bash
# Build everything and deploy to a local AEM author instance on port 4502
mvn clean install -PautoInstallSinglePackage

# Deploy to a publish instance on port 4503
mvn clean install -PautoInstallSinglePackage -Daem.port=4503

# Build without deploying (also runs the AEM analyser)
mvn clean install
```

---

## Replacing the Mock With a Real Identity Provider

1. Keep `MockExternalUser`, `MockExternalGroup`, `IdpUserData`, `IdpGroupData` — these are
   just data models and work fine with any backend.
2. Replace the HTTP calls inside `MockExternalIdentityProvider` with calls to your real
   identity provider — LDAP, a SAML assertion endpoint, OAuth token introspection, etc.
3. Update `MockExternalIdentityProvider.cfg.json`: point `idp.base.url` at your real
   service and set a real `idp.api.key`.
4. The sync handler, rep:cache config, repoinit ACLs, and Oak authorization config need
   no changes — they are independent of which identity provider you use.
