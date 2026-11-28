# TikTok One assisted publishing

In Video Publishing Center, start a TikTok One task from a completed video or
from the TikTok One tab. Enter the creator username and project name or number.
If a webpage anchor is required, enter its name and confirm in TikTok One that
the anchor was approved and matches the project market before creating the task.

Download the video from the task. In the official TikTok flow, accept the project
before posting, apply the required commercial content disclosure, and link the
new video to the project. Save the official invite link (and optional campaign
IDs) on the task from the 「前往 TikTok One」 dialog so later attach-at-publish
can use it. The project QR short link used outside this product is not assumed
to be the Business API `tto_invite_link` until `/tto/tcm/campaign/` is compared.
The project anchor is managed in TikTok One, not in this application.

After posting, enter the full `https://www.tiktok.com/@username/video/ID` URL.
Confirm project association and target-market anchor visibility separately.
All three result fields are user-reported, not verified by TikTok. If association
is pending, keep the task and update its result; do not repost the video.

## Admin API

These endpoints use the existing admin authentication and tenant scope. They
are not part of the public publishing OpenAPI.

| Method and path | Purpose |
| --- | --- |
| `POST /admin-api/tk/tiktok-one/publish/tasks` | Create a task using `generationTaskId`, `tiktokUsername`, `projectName`, `anchorRequired`, and, when required, `anchorName` and `anchorApproved`. |
| `GET /admin-api/tk/tiktok-one/publish/tasks` | Page tasks using `pageNo` and `pageSize`. |
| `POST /admin-api/tk/tiktok-one/publish/tasks/{id}/confirm` | Record `videoUrl`, `projectConfirmed`, and `anchorConfirmed`. The same video can be reconfirmed, but it cannot be replaced with a different video. |
| `POST /admin-api/tk/tiktok-one/publish/tasks/{id}/invite-link` | Save `officialInviteLink` and optional `campaignId` / `partnerCampaignId`. |
| `POST /admin-api/tk/tiktok-one/campaigns/compare` | Fetch `/tto/tcm/campaign/` and/or compare a pasted response with the project QR short link. |

See `tiktok-business-organic-auth.md` for Business Organic authorization, URL
property verification of `https://tkpublish.fnn.net.cn`, and the comparison rules.

Deploy `tk_tiktok_one_publish_mysql.sql` before starting the assisted-publishing
backend. If that table already exists, also deploy
`tk_tiktok_one_publish_invite_link_upgrade_mysql.sql` so invite-link columns exist.
Business Organic auth requires `tk_tiktok_business_organic_mysql.sql`. None of
these scripts were executed against a live database in the step 1–2 change set.
Ordinary TikTok Content Posting and Shop publishing stay untouched. This release
does not call `/business/video/publish/` or support automatic publishing,
automatic anchor verification, or attaching anchors to old posts.
