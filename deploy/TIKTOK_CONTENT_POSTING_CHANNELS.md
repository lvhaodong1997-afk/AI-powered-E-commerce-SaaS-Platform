# TikTok Content Posting channels

This is a backend-only release. It does not change frontend assets, public API payloads, customer IDs, or OpenAPI callback types. It does not apply to Business, TikTok One, or Shop.

## Deploy without changing OAuth traffic

1. Inspect the current service version, database backup, and rollout window. Check that the prior TikTok publish-center, OpenAPI, and webhook schema migrations are applied, including the active-account uniqueness index.
2. Apply `yudao-module-tk/src/main/resources/sql/tk_tiktok_content_posting_channels_upgrade_mysql.sql` from the nested product source root. Verify the seven tables have `channel_id` defaulting to `A`; do not rewrite existing credentials or records. For a fresh database, apply this after the ordinary TikTok publishing and webhook migrations.
3. Deploy only the backend JAR from the verified remote `main` revision. Preserve effective external configuration and the existing frontend/worker artifacts. Keep the preceding release available. Check backend readiness and exercise an existing A account, including refresh, scheduled publishing, and callback processing.

## Configure and enable B

- Leave the existing `TIKTOK` credentials unchanged. Add exactly one enabled row per key in `tk_api_key_config` with provider `TIKTOK_B`: `client-key`, `client-secret`, `redirect-uri`, `default-scopes`, and `verified-pull-domain`. Provision credentials through the production secret-handling process. Do not include secrets in Git, shell history, or deployment logs.
- Register both existing platform callback URLs for B: the regular web callback (the configured `redirect-uri`) and the existing OpenAPI redirect callback (`tk.open-api.tiktok-redirect-uri`). The same TikTok webhook endpoint accepts callbacks signed by either application. Validate the actual TikTok permissions, public-post approval and media pull domain of B before enabling it.
- Complete B redirect and QR authorization, refresh, actual posting, and status/webhook acceptance in a test environment. Validate that new and existing upstream `externalAccountId`s retain the same public contract, and that A can still publish after the switch.
- Switch to B by setting the singleton enabled `TIKTOK/new-authorization-channel` row to `B`. Omitted, disabled, or `A` selects A. The setting applies to new authorization sessions, not to a callback, connected account, or publish detail.
- To roll back new traffic set `TIKTOK/new-authorization-channel` to `A`. Keep B credentials and the channel-aware backend after any B connections have been created; a pre-channel JAR cannot process those connections safely.

## Renew an existing in-app account without changing the UI

The current in-app authorize action does not specify an account. For a targeted renewal, set `TIKTOK/reauthorize-<internal-user-id>` in the requesting user's existing tenant config to `<internal-account-id>:<unix-expiry-seconds>` (at most 15 minutes in the future). The requesting user must already be allowed to access that account. Ask them to use the existing authorization action, then disable or remove the temporary config. The session can only renew the exact matching account, never create or change its channel. OpenAPI callers simply reuse the existing `externalAccountId`.

Cross-application duplicate checks use only `union_id` returned for a matching TikTok identity. Legacy accounts may not have this value until they are reauthorized; uncertain identities are not merged or migrated.
