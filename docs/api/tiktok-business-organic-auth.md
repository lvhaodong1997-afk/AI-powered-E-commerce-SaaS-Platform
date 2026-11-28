# TikTok API for Business (Organic) authorization and official invite links

This document covers step 1 and step 2 of attach-at-publish: a separate Business
Organic authorization path, and persistence of official TikTok One invite links.
It does **not** implement publish-and-attach (`/business/video/publish/`) or
creator campaign join. Those come later.

## Keep Content Posting unchanged

Ordinary publish still uses provider `TIKTOK` and:

- Authorize: `https://www.tiktok.com/v2/auth/authorize/`
- Token: `https://open.tiktokapis.com/v2/oauth/token/` (`TkTiktokApiClient.TOKEN_URL`)
- Admin routes: `/tk/tiktok-auth/*`, table `tk_tiktok_account`
- Keys: `client-key`, `client-secret`, `redirect-uri`, `default-scopes`,
  `verified-pull-domain`, `token-secret`

Do not retarget those endpoints or overwrite those keys.

## 1. Business Organic authorization

Product: **TikTok API for Business, Organic API**, host `business-api.tiktok.com`.
This is not Marketing API / ads, and not Content Posting.

Credential group in `tk_api_key_config`, provider `TIKTOK_BUSINESS`:

| Key | Purpose |
| --- | --- |
| `client-id` | Business app App ID (`client_id`). Distinct from `TIKTOK/client-key`. |
| `client-secret` | Business app secret. |
| `redirect-uri` | Must exactly match the active **TikTok account holder redirect URL** in the Business portal. Suggested callback: `https://{admin-host}/admin-api/tk/tiktok-business-auth/callback`. |
| `authorize-url` | Official **TikTok account holder authorization URL** copied from My Apps > App Detail > Basic Information. The portal generates this URL after a redirect URL is activated. Do not invent it, and do not reuse `www.tiktok.com/v2/auth/authorize/`. The backend only appends a CSRF `state`. |
| `default-scopes` | Documentation of expected Organic scopes. The live grant is whatever the official authorize page and token response return. |
| `url-property-domain` | Business URL property domain to verify: `https://tkpublish.fnn.net.cn` (bucket `tk-video-create`). |
| `url-property-oss-origin` | Also recognized origin: `tk-video-create.oss-cn-beijing.aliyuncs.com`. |
| `token-secret` | AES-GCM key for Business tokens only. Do not reuse or overwrite `TIKTOK/token-secret`. |

Token endpoints (JSON body, not form-urlencoded):

- Exchange: `POST https://business-api.tiktok.com/open_api/v1.3/tt_user/oauth2/token/` with `client_id`, `client_secret`, `grant_type=authorization_code`, `auth_code`, `redirect_uri`
- Refresh: `POST https://business-api.tiktok.com/open_api/v1.3/tt_user/oauth2/refresh_token/`
- Revoke (best effort on unbind): `POST https://business-api.tiktok.com/open_api/v1.3/tt_user/oauth2/revoke/`

The callback accepts either `code` or `auth_code`. Official docs say `auth_code` is valid for about 10 minutes and is single-use.

### Admin UI and APIs

In Video Publishing Center, **商务发布授权** sits beside **官方授权** and **二维码授权**. It opens the official Business authorization URL. Content Posting QR auth is unchanged.

| Method and path | Purpose |
| --- | --- |
| `POST /admin-api/tk/tiktok-business-auth/redirect-url` | Start 商务发布授权. Permission: `tk:tiktok-account:authorize`. |
| `GET /admin-api/tk/tiktok-business-auth/callback` | Public OAuth callback (`@PermitAll`). |
| `GET /admin-api/tk/tiktok-business-auth/url-property` | Read the URL property checklist (no secrets). |
| `GET /admin-api/tk/tiktok-business-account/page` | List Business Organic accounts. |
| `DELETE /admin-api/tk/tiktok-business-account/unbind` | Clear Business tokens only. Does not unbind Content Posting or Open API accounts. |

Stores: `tk_tiktok_business_account`, `tk_tiktok_business_auth_session`. Refresh runs in `TkTiktokTokenRefreshJob` as a separate counter, using `/tt_user/oauth2/refresh_token/`.

Whether a Business app already exists and is distinct from the Content Posting app is still unknown; this repo only adds empty config slots.

## 2. Official invite links on TikTok One projects

`tk_tiktok_one_publish` now stores `official_invite_link`, optional `campaign_id` / `partner_campaign_id`, and `invite_link_source` (`MANUAL` or `TCM_CAMPAIGN`). The 「前往 TikTok One」 dialog can save and show the official invite link.

| Method and path | Purpose |
| --- | --- |
| `POST /admin-api/tk/tiktok-one/publish/tasks/{id}/invite-link` | Save official invite link and optional campaign IDs. |
| `POST /admin-api/tk/tiktok-one/campaigns/compare` | Retrieve and/or compare official campaign invite links. |

Brands retrieve official invite links with:

`GET https://business-api.tiktok.com/open_api/v1.3/tto/tcm/campaign/?tto_tcm_account_id={id}`

Header: `Access-Token` authorized by a **TikTok One Creator Marketplace** account (`/tto/oauth2/tcm/`). This is not an Organic `tt_user` token and not a Marketing ads token.

Provider `TIKTOK_TTO_TCM` holds optional `tto-tcm-account-id` and `access-token`. The compare API can also accept a one-shot token or a pasted JSON response. It never claims the project QR short link equals `tto_invite_link` unless a live or pasted campaign response is actually compared.

Known project QR (used outside this product; decoded for comparison only):

- Short link: `https://www.tiktok.com/t/ZS9Pn7H4vtKmB-vLwqa/`
- 302 target includes `campaignID=7712041452847529997`, `partnerCampaignID=7712051078573752328`, `aioCode=6b0a03c32d4dc015`
- This opens project details. It is **not proven** to be a Business API `tto_invite_link`.

## URL property verification

Verify `https://tkpublish.fnn.net.cn` (bucket `tk-video-create`) in the **TikTok API for Business** app as a URL property. Keep it separate from Content Posting `TIKTOK/verified-pull-domain`. The recognized OSS origin `tk-video-create.oss-cn-beijing.aliyuncs.com` is documented only; do not copy it into the Content Posting pull-domain key.

## SQL (do not execute in this round)

1. `tk_tiktok_business_organic_mysql.sql` — Business tables and empty credential slots.
2. `tk_tiktok_one_publish_invite_link_upgrade_mysql.sql` — repeat-safe columns if `tk_tiktok_one_publish` already exists.
3. Fresh installs can use the updated `tk_tiktok_one_publish_mysql.sql`.

If `tk_tiktok_one_publish` itself has not been applied yet, run that create script first, then this upgrade is a no-op for the new columns.

## Later (not in this round)

`POST https://business-api.tiktok.com/open_api/v1.3/business/video/publish/` with `Access-Token`, `business_id=open_id`, a verified `video_url`, `post_info.is_branded_content=true`, and `post_info.tto_invite_link`. `upload_to_draft=true` ignores other `post_info`, so drafts cannot attach. Success for the overall workstream is still a normal viewer tapping Watch Now; API “already associated” is not enough.
