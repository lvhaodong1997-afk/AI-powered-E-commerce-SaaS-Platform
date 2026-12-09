# TikTok API for Business (Organic) authorization, official invite links, and attach-at-publish

Business Publishing Center now supports submitting and tracking attach-at-publish without leaving the page. The existing Video Publishing Center entry remains available. Partner endpoints and their open-access boundaries are documented in [TikTok Business OpenAPI](tiktok-business-publishing.md).

This document covers Business Organic authorization, brand TCM authorization, official invite-link retrieval, creator campaign join, and the branch-only 「发布并挂载」 path.

It does **not** change Content Posting auth or inbox/direct publish. No SQL in this change set was executed against any live database. This feature branch must **not** be pushed or deployed until a normal viewer can tap Watch Now.

## Keep Content Posting unchanged

Ordinary publish still uses provider `TIKTOK` and:

- Authorize: `https://www.tiktok.com/v2/auth/authorize/`
- Token: `https://open.tiktokapis.com/v2/oauth/token/` (`TkTiktokApiClient.TOKEN_URL`)
- Admin routes: `/tk/tiktok-auth/*`, table `tk_tiktok_account`
- Keys: `client-key`, `client-secret`, `redirect-uri`, `default-scopes`, `verified-pull-domain`, `token-secret`

Do not retarget those endpoints or overwrite those keys.

## Exact registered callback URLs

These values were registered in the Business developer portal for app **ClipForgeStudio** (pending review). Callbacks must match exactly:

| Flow | Registered URL | Trailing slash |
| --- | --- | --- |
| TikTok account holder / 商务发布授权 | `https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-business-auth/callback/` | **Required** |
| Advertiser / 品牌 TCM 授权 | `https://clipforgestudio.fnn.net.cn/admin-api/tk/tiktok-tto-tcm-auth/callback` | **Forbidden** |

Fill `TIKTOK_BUSINESS/redirect-uri` and `TIKTOK_TTO_TCM/redirect-uri` with the exact strings above after the app is approved. Do not invent App ID, Secret, or token values.

## 1. Business Organic authorization (creator)

Product: **TikTok API for Business, Organic API**, host `business-api.tiktok.com`. This is not Marketing API / ads, and not Content Posting.

Credential group: provider `TIKTOK_BUSINESS`.

Token endpoints (JSON body):

- Exchange: `POST /open_api/v1.3/tt_user/oauth2/token/`
- Refresh: `POST /open_api/v1.3/tt_user/oauth2/refresh_token/`
- Revoke (best effort on unbind): `POST /open_api/v1.3/tt_user/oauth2/revoke/`
- Optional scope check: `GET /open_api/v1.3/tt_user/token_info/get/`

Admin APIs: `/tk/tiktok-business-auth/redirect-url`, `/callback` (and `/callback/`), `/url-property`; `/tk/tiktok-business-account/page`, `/unbind`.

Stores: `tk_tiktok_business_account`, `tk_tiktok_business_auth_session`.

## 2. Brand TCM authorization (separate)

Brands authorize a **TikTok One Creator Marketplace** account. This is not an Organic `tt_user` token and not Symphony v2.0.

1. Open the official **Advertiser authorization URL** from My Apps > App Detail > Basic Information (paste into `TIKTOK_TTO_TCM/authorize-url`; the backend only appends CSRF `state`).
2. Callback under `/admin-api/tk/tiktok-tto-tcm-auth/callback` (no trailing slash).
3. Exchange with **v1.3** `POST https://business-api.tiktok.com/open_api/v1.3/oauth2/access_token/` using JSON `{app_id, secret, auth_code}`. This returns a long-term token. Do **not** call `/tt_user/oauth2/token/` and do **not** use `/open_api/v2.0/oauth2/access_token/`.
4. Call `GET /open_api/v1.3/tto/oauth2/tcm/?app_id=&secret=` with `Access-Token` to obtain `tto_tcm_account_ids`.

Credential group: provider `TIKTOK_TTO_TCM` (`app-id`, `secret`, `redirect-uri`, `authorize-url`, **separate** `token-secret`). Tokens are stored in `tk_tiktok_tto_tcm_account`, not in `TIKTOK` or `TIKTOK_BUSINESS` cipher keys.

Admin UI: **品牌 TCM 授权**, beside 商务发布授权. APIs: `/tk/tiktok-tto-tcm-auth/redirect-url`, `/callback`; `/tk/tiktok-tto-tcm-account/page`, `/unbind`.

## 3. Official invite-link retrieval

First-class API: `GET /admin-api/tk/tiktok-one/campaigns` calls `GET /open_api/v1.3/tto/tcm/campaign/?tto_tcm_account_id=` and returns official `invite_link` / `campaign_id`.

`POST /tk/tiktok-one/campaigns/{id}/apply-invite-link` saves a selected official link onto a TikTok One project with `invite_link_source=TCM_CAMPAIGN`.

Manual paste in 「前往 TikTok One」 remains supported (`invite_link_source=MANUAL`).

Compare remains at `POST /tk/tiktok-one/campaigns/compare`. The project QR short link `https://www.tiktok.com/t/ZS9Pn7H4vtKmB-vLwqa/` is **not** treated as `tto_invite_link` unless a live or pasted official campaign response actually matches it. Official `invite_link` values can themselves look like `https://www.tiktok.com/t/.../`; equality is still a comparison result, not an assumption.

## 4. Creator join, then attach-at-publish

Join (required before attach-publish):

```
POST https://business-api.tiktok.com/open_api/v1.3/tto/creator/campaign/join/
Access-Token: <creator Business Organic token>
{ "creator_id": "<open_id>", "tto_invite_link": "<official invite link>" }
```

Attach-at-publish (default path in this branch's workbench button 「发布并挂载」):

```
POST https://business-api.tiktok.com/open_api/v1.3/business/video/publish/
Access-Token: <creator Business Organic token>
{
  "business_id": "<open_id>",
  "video_url": "https://tkpublish.fnn.net.cn/...",
  "post_info": {
    "is_brand_organic": false,
    "is_branded_content": true,
    "tto_invite_link": "<official invite link>",
    "privacy_level": "PUBLIC_TO_EVERYONE"
  }
}
```

Never set `upload_to_draft=true` or `is_draft=true`. Drafts ignore other `post_info`, so they cannot attach.

Poll with `GET /open_api/v1.3/business/publish/status/?business_id=&publish_id=` where `publish_id` is the `share_id` from the publish response. Rate limit: 6/min and 15/day per Business account.

`video_url` must be on the verified Business URL property domain `https://tkpublish.fnn.net.cn` (bucket `tk-video-create`). Same-bucket OSS origin `tk-video-create.oss-cn-beijing.aliyuncs.com` may be rewritten to the public domain; do not write it into Content Posting `verified-pull-domain`. URL property verification itself remains a portal checklist (`GET /tk/tiktok-business-auth/url-property`).

Admin APIs: `POST /tk/tiktok-one/attach/publish`, `GET /tk/tiktok-one/attach/{id}`, `GET /tk/tiktok-one/attach/page`.

### Read-only join verification

`GET /admin-api/tk/tiktok-business-center/tto/invites/{id}/join-verification?businessAccountId={accountId}`
requires an authenticated management-console session, `tk:business-publish-center:query`, and the existing campaign-read permission `tk:video-publish-center:query`. It is distinct from the [signed third-party join-status endpoint](tiktok-business-publishing.md#v2-tiktok-one-加入状态). The saved invitation is scoped to the current user, company and tenant. The creator account must be authorized in that company and tenant. The endpoint permits three requests per logged-in user per minute.

The `CommonResult` envelope returns `data.detail` (the `join-detail` schema) and `data.outcome` (the lookup result). Both endpoints add optional `source` and `confirmedAt` fields to confirmed joins. `source` is `OFFICIAL` (stored official join receipt), `MANUAL` (user-reported participation recorded by an operator), or `LEGACY` (historical confirmation without provenance). `confirmedAt` is local server time in `yyyy-MM-dd'T'HH:mm:ss` format.

| `outcome` | Meaning |
| --- | --- |
| `RECORDED_OFFICIAL` | A stored official receipt confirms this account and invitation. |
| `AUTH_REQUIRED` | No usable brand TCM authorization in the current company. |
| `QUERY_UNAVAILABLE` | The upstream query failed or the response was unusable. |
| `CAMPAIGN_NOT_FOUND` | No exact invitation match in the selected brand account's available page. |
| `SCAN_LIMIT` | No match on page one; more pages exist or pagination is unknown. |
| `NO_PARTICIPATION_EVIDENCE` | The campaign matches, but its data does not prove this creator joined. |

Without a stored official receipt, the endpoint queries only the first page (up to five campaigns) for the selected authorized brand account. It does not follow invitation links. A campaign or creator-list match is not join evidence; failing to match is not proof of non-membership. The endpoint does not resubmit a join or change publishing eligibility.

Success for production is still a **normal viewer tapping Watch Now**. This round does not and must not call live TikTok or claim Watch Now works. The workbench 「发布并挂载」 button is included in this release. The Business app may still be pending review and credentials may be unfilled, so clicks can fail. Watch Now remains the success criterion; this deploy does not call live TikTok or claim Watch Now works.

## 5. Fallback post-hoc link (implemented, not the default path)

- Brand: `POST /tto/tcm/campaign/link/`, `GET /tto/tcm/campaign/link/status/`
- Creator: `POST /tto/creator/campaign/video/link/`, `GET /tto/creator/link/request/get/`, `POST /tto/creator/link/request/confirm/`

Admin APIs under `/tk/tiktok-one/attach/link/*`. The workbench exposes them as a secondary “事后挂载（备选）” action, not as the primary button.

## SQL (do not execute in this round)

1. `tk_tiktok_business_organic_mysql.sql` — Business Organic tables and empty `TIKTOK_BUSINESS` slots (from the previous commit).
2. `tk_tiktok_one_publish_invite_link_upgrade_mysql.sql` and updated `tk_tiktok_one_publish_mysql.sql`.
3. `tk_tiktok_tto_tcm_and_attach_mysql.sql` — `tk_tiktok_tto_tcm_account`, `tk_tiktok_tto_tcm_auth_session`, `tk_tiktok_one_campaign_join`, `tk_tiktok_one_attach_publish`, plus empty `TIKTOK_TTO_TCM` slots (`ON DUPLICATE KEY UPDATE` only touches `remark`).

## What to fill after the app is approved

1. `TIKTOK_BUSINESS`: `client-id`, `client-secret`, `redirect-uri` (with trailing slash as registered), official account-holder `authorize-url`, separate `token-secret`.
2. Complete Business URL property verification for `https://tkpublish.fnn.net.cn`.
3. `TIKTOK_TTO_TCM`: `app-id`, `secret`, `redirect-uri` (no trailing slash as registered), official Advertiser `authorize-url`, separate `token-secret`.
4. Run the SQL scripts on the intended database (not done in this change set).
5. Run 品牌 TCM 授权, pull official invite links, then use 商务发布授权 on the creator account before testing 「发布并挂载」.
6. Keep this button off production until a normal viewer can tap Watch Now.
