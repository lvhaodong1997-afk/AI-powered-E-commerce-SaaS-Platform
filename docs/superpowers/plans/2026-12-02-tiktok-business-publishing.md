# TikTok Business Publishing Implementation Plan

**Goal:** Submit and track TikTok One posts from Business Publishing Center and expose a signed partner API.

**Architecture:** Preserve legacy routes. Persist a submission before irreversible requests and provision partner access by client and workspace.

**Tech Stack:** Vue 3, Element Plus, Spring Boot, MySQL, HMAC OpenAPI.

- [x] Verify the same-page and signed-route regressions fail before implementation.
- [x] Add same-page submit, history and refresh using the existing TikTok One provider client and rules.
- [x] Add explicitly bound partner connections, media and durable submission keys.
- [ ] Update the contract and verify focused tests and builds before pushing.
- [ ] Verify the remote release revision and deploy with the additive migration.
