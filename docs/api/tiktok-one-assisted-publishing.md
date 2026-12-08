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

## 发布并挂载（本功能分支，不得直接上生产）

工作台「发布并挂载」走独立的 Business Organic 路径：`/tto/creator/campaign/join/` 之后 `POST /business/video/publish/`，并轮询 `/business/publish/status/`。它与普通 Content Posting / inbox 发布分开。官方邀请链接应先通过 `GET /tk/tiktok-one/campaigns` 从 `/tto/tcm/campaign/` 拉取。工作台已提供「发布并挂载」。商务应用仍在审核中、凭证尚未填写时，点击可能失败。成功标准仍是普通观众能点击 Watch Now，API “already associated” 不足以为成功。

## 商务发布中心自动核验

发布记录拿到作品 ID 后，后台在同租户、同公司的品牌 TCM 授权下只读查询 `/tto/tcm/campaign/`，通过官方邀请链接摘要或已知项目 ID 定位目标，只有官方 `video_ids` 包含该作品 ID 才显示「已关联」。未找到、授权不可用和查询受限均不是「未关联」的证明。历史记录没有可确认的目标时显示「历史项目未知」。

项目明确返回空 `anchor_id` 时显示「未配置」；省略该字段时显示「配置未知」。有锚点 ID 时通过 `/tto/tcm/anchor/get/` 查询审批状态，不据此宣称观众能看见或点击锚点。任务限量重试，不重新发布或修改 TikTok 项目。

升级现有数据库时，在启动新版本前执行 `tk_business_tto_verification_upgrade_mysql.sql`。此核验仅作用于管理端商务发布中心，不改变第三方发布 OpenAPI 契约。
