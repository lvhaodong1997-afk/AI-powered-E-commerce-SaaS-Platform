# TikTok One Join Verification Implementation Plan

**Goal:** Let the existing business publish page check a saved invitation without sending another join request.

**Architecture:** Reuse tenant/company TCM authorization and the existing campaign client. Keep persisted join evidence separate from the result of the current read-only lookup.

**Tech Stack:** Spring MVC, JDBC, Jackson, Vue, Element Plus.

- [x] Probe the real authorized campaign response without joining or publishing. It listed one campaign, which did not match the invitation; no creator participation status was exposed.
- [x] Add tests and a bounded lookup in `TkTiktokOneJoinProbe` and `TkTiktokOneSavedInvites`. Scope credentials to the owner and never interpret an invitation/creator list as participation.
- [x] Extend `TkTiktokOneJoinedCampaigns` and `TkTiktokBusinessCenterController`; expose source and timestamp without changing the existing join/publish gates or database schema.
- [x] Connect the existing business publish page to the new query and document the admin API in `docs/api/tiktok-business-organic-auth.md`.
- [x] Integrate the signed v2 `join-status` endpoint and update the partner guide and OpenAPI contract.
- [ ] Run focused tests and the production build, push to main, deploy and check both artifacts.
