# TikTok 商务发布 OpenAPI

当前契约：OpenAPI 2.9.0。新能力是否可用取决于目标环境版本及客户端权限。

本接口调用 TikTok API for Business (Organic)，不是 `/tiktok/` Content Posting 或 TikTok Shop。

新接入使用 `/admin-api/tk/open/v2/tiktok-business`。即映只调用 TK，不配置 TikTok 应用，不接 TikTok 回调，也不接触平台令牌。下面的工作区审批和人工绑号只适用于旧版 v1。

## 开通和鉴权

### v2 扫码授权

1. 即映后端按实际 v2 路径和查询串签名，不发送 `workspaceId`、租户、公司或操作人。客户端仍需拥有对应 `tiktok-business.*` 接口权限。
2. `POST /auth/sessions` 发送 `kind: ORGANIC` 或 `kind: BRAND_TCM`，获得 `sessionId`、`authorizeUrl`、`state`、`expiresAt`（UTC ISO 8601）。只用 `authorizeUrl` 本地生成二维码，并保留“在浏览器打开”入口。不要把链接发送给第三方制码网站，也不要写入日志。
3. 用户用手机扫码并在 TikTok 官方页面确认。TikTok 回调 TK；即映签名调用 `GET /auth/sessions/{id}`，等待 `SUCCESS`、`FAILED` 或 `EXPIRED`。建议每 3 至 5 秒查询，终态或到期停止；过期时创建新会话。用户扫码本身不是授权成功。
4. `ORGANIC` 成功返回 `connectionId`，直接用于该客户端名下的视频、图文及其他商务接口；`BRAND_TCM` 成功返回 `brandConnectionId`，通过查询参数传给 `GET /connections/{id}/tto/campaigns`（必传）或 `tto/prerequisites`（可选）。无需 TK 人工绑号。即映需自行校验当前用户能操作的会话和连接，不应把整个 API 客户端的账号列表直接暴露给所有用户。
5. 下方 v1 表中的路径、权限及请求体，v2 仍可按相同方式使用，但不传 `workspaceId`。历史 v1 任务按旧路径查询，不会自动迁移或重新发布。v2 使用外部素材的 `mediaId`；依赖 TK 内部成片分配的能力不作为即映接入前置条件。旧签名直传仍限制单文件 8 MiB，商务 v2 视频分片支持 1 GB。

### v2 TikTok One 加入状态

`POST /admin-api/tk/open/v2/tiktok-business/connections/{id}/tto/join-status` 使用 `tiktok-business.tto.read` HMAC 权限。`id` 是该客户端已授权的达人 `connectionId`。按实际 JSON 字节签名，请求体仅传 `{"officialInviteLink":"https://www.tiktok.com/t/example/"}`，不传工作区、租户、品牌连接或幂等键。

`data.state` 为 `JOINED_CONFIRMED`（ClipForge 已有该账号和邀请的确认记录，可能为人工记录）、`NEEDS_JOIN`（无记录，不代表手机端未加入）、`JOIN_FAILED`（已记录的加入失败）或 `UNKNOWN`（尚不能确认）。`data.ongoingCollabs` 表示已记录 TikTok 返回已有合作，但不能证明加入的是当前活动。

这是只读查询，虽使用 POST 也不会调用 TikTok 加入接口或自动发布。手机端已加入但 ClipForge 没有记录时，不要根据 `NEEDS_JOIN` 自动重试加入。

### v2 商务视频分片上传

单个 MP4 最大 **1,000,000,000 字节（1 GB）**。每片 **64 MiB（67,108,864 字节）**，末片按文件剩余字节数发送。满 1 GB 一共 15 片，末片 60,475,904 字节。原视频、图文和评论图片直传接口的大小限制不变。以下接口均使用 `tiktok-business.publish` HMAC，不传工作区或租户；路径基址为 `/admin-api/tk/open/v2/tiktok-business`。

| 方法和路径 | 请求及用途 |
| --- | --- |
| `POST /video-uploads/{connection}/{key}` | `{"fileSize":1000000000}`。`connection` 为授权的 `connectionId`；`key` 为客户端生成并保留的 64 位小写十六进制上传键，同一连接下一个键绑定一个文件大小。返回 `uploadId`、`state`、`fileSize`、`chunkSize`、`totalChunks`、`uploadedChunks`、`mediaId`、`expiresAt`。后续路径使用原 `key`，不是 `uploadId`。 |
| `GET /video-uploads/{connection}/{key}` | 空请求体。查询 `uploadedChunks`（从 0 开始）或已完成的 `mediaId`。 |
| `PUT /video-uploads/{connection}/{key}/chunks/{index}` | `application/octet-stream` 原始字节，同时发送 `X-TK-Content-SHA256`（该片实际字节的 64 位小写 SHA-256）。签名原文最后一行仍为请求体 SHA-256。TK 流式核对正文与该摘要，同一片可用相同内容重试，内容冲突返回 409。 |
| `POST /video-uploads/{connection}/{key}/complete` | 空请求体。TK 校验分片、总长度和 MP4 容器，归档后返回 `READY` 和连接专属 `mediaId`。重复完成返回原媒体 ID。超时先查询状态；未完成可用同一键重试。 |
| `DELETE /video-uploads/{connection}/{key}` | 空请求体。取消未完成上传；不会删除已完成媒体。 |

会话自创建起 24 小时内有效。续传必须使用同一文件、连接与键，每次 HTTP 重试须使用新的 HMAC nonce。到期后重新选键；已返回的 `mediaId` 不随会话过期。把 `mediaId` 放进原 `POST /publish/tasks` 的 `mediaIds`，可用于纯视频发布或发布并挂载。`READY` 只代表视频上传完成。

### v2 已有 OSS 视频

两种方式均要求 `tiktok-business.publish`，且需由 TK 为调用方单独开通 OSS 直连白名单。仍不传 TK 工作区或租户。调用方应在自己的后端校验用户对连接及源素材的访问权，不接收任意公网 URL。

| 场景 | 方法与请求 | 结果 |
| --- | --- | --- |
| 只登记素材 | `POST /media/{connectionId}/video-url`，JSON `{"url":"https://tkpublish.fnn.net.cn/TK/example.mp4","fileSize":12345678}` | 仅接受该已验证发布域的 `/TK/` MP4，不带查询或片段。TK 检查可读性、`video/mp4` 和实际字节数（1 至 1,000,000,000，须与请求一致）。`code=0` 返回 `data.mediaId`、`data.mediaType=VIDEO`，同一连接与 URL 重试返回同一 `mediaId`；不发帖。 |
| 用户确认后提交任务 | `POST /publish/tasks`，例如 `{"connectionId":"bizconn_0123456789abcdef0123456789abcdef","operation":"PUBLISH","mediaType":"VIDEO","ossVideoUrl":"https://<配置的OSS源站>/TK/example.mp4","idempotencyKey":"order-video-1"}` | v2 专用。传已配置的 OSS 源站 HTTPS 地址，TK 去掉查询参数并映射到已验证发布域，检查 MP4 可读且不超过 1 GB。无需 `mediaId` 或 `fileSize`；`ossVideoUrl` 与 `mediaIds`、`generationTaskId`、`verifiedVideoUrl` 互斥。不适用于图文或 `LINK_EXISTING`；发布并挂载仍需 `officialInviteLink`。 |

未开通返回 `403 BUSINESS_DIRECT_VIDEO_NOT_ENABLED`；URL 不合规返回 `400 BUSINESS_REQUEST_INVALID`；不可读取或大小、类型不匹配返回 `503 BUSINESS_DIRECT_VIDEO_UNAVAILABLE`。无可登记的 OSS 素材时，可在提交任务前用 64 MiB 分片上传，再按 `mediaIds` 发布。提交任务后超时或返回 `UNKNOWN`，先查询原任务或以同一请求和同一业务幂等键重试，不要换来源或换键再发。每次 HTTP 请求使用新签名 nonce。

### v1 兼容流程

1. 账号持有人在「商务发布中心」授权，或由已开通的第三方工作区发起授权会话，用户在 TikTok 官方页面完成扫码或浏览器授权。第三方不接收 TikTok Token，不处理 OAuth 回调。
2. 平台运营先在 `tk_business_open_workspace` 审批客户端工作区，再在 `tk_business_open_connection` 绑定同租户、同公司的商务账号。绑定需提供 `connection_id`（`bizconn_` 加 32 位小写十六进制字符）和 `account_id`。审批停用、缺失或归属不符时禁止访问。迁移只保留归属唯一的旧工作区；授权会话还需审批时配置有效操作人。
3. 为客户端显式授予所需的 `tiktok-business.*` 权限。沿用 [HMAC 签名规则](tiktok-integration.md#2-hmac-调用规则)，四个签名头同时必填。每个签名请求须有且仅有一个小写 UUID `workspaceId`；读接口支持附加文档列出的查询参数。按实际发送顺序对原始路径和完整查询串签名。调用方后端必须先验证工作区成员权限再签名。

## 调用顺序

下表使用前缀 `/admin-api/tk/open/v1/tiktok-business`，各路径均需追加已签名的 `workspaceId`。

| 接口 | 权限 | 用途 |
| --- | --- | --- |
| `GET /connections` | `tiktok-business.auth` | 查询工作区已绑定账号和 `connectionId`。 |
| `GET /auth/connections/{id}` | `tiktok-business.auth` | 查询账号授权及发布权限；不触发 OAuth。 |
| `POST /auth/sessions` | `tiktok-business.manage` | 请求体 `{"kind":"ORGANIC"}` 或 `{"kind":"BRAND_TCM"}`。返回 `sessionId` 和 `authorizeUrl`；仅对运营预先配置的工作区开放。 |
| `GET /auth/sessions/{id}` | `tiktok-business.manage` | 查询 `WAITING`、`PROCESSING`、`SUCCESS`、`FAILED` 或 `EXPIRED`。`SUCCESS` 表示完成 TikTok 授权，首次使用仍需运营绑定账号或品牌；不代表连接已开通。 |
| `POST /media/{connectionId}/{type}` | `tiktok-business.publish` | 签名并发送 `application/octet-stream` 原始字节，`VIDEO` 为 MP4，`PHOTO` 为 JPEG，单文件上限 8 MiB。返回 `mediaId`，只能由所属连接使用。较大视频可在后台商务发布中心上传。 |
| `POST /publish/tasks` | `tiktok-business.publish` | 创建下列三类任务。 |
| `GET /publish/tasks/{id}` | `tiktok-business.publish` | 查询任务；后台对同一处理中任务最多每 10 秒向 TikTok 刷新一次。 |

`PUBLISH`：视频从 1 个 `mediaId`、`generationTaskId`、`verifiedVideoUrl` 三选一；图文按顺序传 1 至 35 个图片 `mediaId`。`PUBLISH_AND_ATTACH`：选一种视频来源并传官方 `officialInviteLink`，由达人账号先加入再公开发布，不支持草稿。`LINK_EXISTING`：传 TikTok 已发布的 `postId` 和官方邀请，不传媒体；受理不代表关联完成。系统成片必须先分配给连接；已验证 URL 必须已经录入该连接的 VIDEO 媒体映射，不接收任意第三方 URL。

`PUBLISH` 可传 `options`：共同参数 `draft`、`hashtags`、`locationId`、`locationName`、`disableComment`；仅视频 `isAiGenerated`、`disableDuet`、`disableStitch`、`thumbnailOffset` 或 `customThumbnailMediaId`；仅图文 `title`、`photoCoverIndex`（从 0 开始）、`privacyLevel`、`autoAddMusic`。自定义视频封面使用同一连接的 PHOTO `mediaId`。草稿需要 `video.upload`，`DRAFT_DELIVERED` 表示已送至草稿箱，不是公开发布成功。

### 可见范围与作品互动

先调用 `GET /connections/{id}/publish/settings`。`privacy_level_options` 是账号允许的范围，不是本次作品的默认值；`comment_disabled`、`duet_disabled`、`stitch_disabled` 表示账号限制，`max_video_post_duration_sec` 是只读上限。发布请求的 `disableComment`、`disableDuet`、`disableStitch` 为 `true` 时关闭，`false` 时允许，省略时不指定。账号限制禁止或未确认支持时，不应发送 `false`。

管理后台直接发布图文必须明确选择 `privacyLevel`，并在提交时按当前账号重新校验；商务视频不读取 `privacyLevel`，仅开放评论、合拍和拼接选项。管理后台的草稿模式隐藏并不提交这些作品级选项。第三方 OpenAPI 保持兼容：图文省略 `privacyLevel` 时请求构建器仍使用 `PUBLIC_TO_EVERYONE`，新接入应在直接发布图文前让用户选择并显式传值；送草稿不等于发布。

```json
{
  "connectionId": "bizconn_0123456789abcdef0123456789abcdef",
  "operation": "PUBLISH_AND_ATTACH",
  "mediaType": "VIDEO",
  "mediaIds": ["bizmedia_0123456789abcdef0123456789abcdef"],
  "officialInviteLink": "https://www.tiktok.com/t/REPLACE_WITH_OFFICIAL_INVITE/",
  "caption": "Project caption",
  "idempotencyKey": "order-20261202-video-1"
}
```

JSON 内必须有 `idempotencyKey`，可选同名请求头必须一致。一个客户端和工作区内，同键同参返回已有任务，同键改参返回 `409 BUSINESS_IDEMPOTENCY_CONFLICT`。网络重试使用新签名 nonce、同一个业务键。

`code=0` 表示拿到了任务结果，不等于发帖成功。`IN_FLIGHT` / `PROCESSING` 定时查询；`PUBLISH_COMPLETE` 仅确认发帖；`LINK_SUBMITTED` 仅确认关联提交；`FAILED` 查看错误；`UNKNOWN` 先在 TikTok 核查，**不要换键重新发布**。`associationStatus`、`watchNowStatus` 不从发帖状态推断。真实验收需要在 TikTok One 核查项目关联，再用目标地区普通观众账号验证锚点。

常见错误：签名错误返回 `401`；缺作用域或账号不可用返回 `403`；无权访问的连接、素材或任务返回 `404`；请求参数错误返回 `400`；超出签名上传上限返回 `413`。上线前先应用 `tk_business_openapi_mysql.sql`，不会自动授予第三方任何账号访问权。

## 账号操作与业务子接口

下表路径追加在 `/admin-api/tk/open/v1/tiktok-business/connections/{id}` 后，`id` 为已绑定连接。所有请求带签名的 `workspaceId`；表中的权限后缀统一加 `tiktok-business.`。GET 参数在查询串中，POST 参数在 JSON 中；评论图片使用原始 JPEG 字节。分页 `page` 为 1 至 200，通常 `pageSize` 为 1 至 50（默认 20）；TikTok One 项目每页最多 5 条。作品和评论的 `cursor` 取上一页平台返回值。

评论、Spark 和 TikTok One 写入必须发送 `Idempotency-Key`。首次成功返回 `data.state=SUCCEEDED` 和 `data.result`；同键同参只回查状态，不重复执行。同键不同参数返回 `409`。`IN_FLIGHT` 或 `UNKNOWN` 禁止换键重试。只读的 `tto/link-requests` 不写数据，不需要幂等键；`disconnect` 发送 `{}`，仅禁用当前绑定，不撤销其他连接或平台令牌。OAuth 和解绑不返回 Token；Spark 授权码和项目邀请需按凭据处理，不写日志。

启用前由运营配置 `tk_business_open_workspace`、账号连接；若启用系统成片或品牌项目，再分别配置 `tk_business_open_ready_video` 和 `tk_business_open_brand`。品牌项目查询不会回退至全局 TCM 凭据。部署代码和文档不等于客户已开通，也不等于 TikTok 已接受该账号的每个操作。

<!-- business-operations -->

| 方法 | 连接内路径 | 权限后缀 | 入参（* 必填） | 用途 |
| --- | --- | --- | --- | --- | --- |
| GET | `/profile` | `read` | 无 | 商务账号资料 |
| GET | `/insights` | `read` | `startDate`、`endDate` | 账号洞察，日期参数成对填写 |
| GET | `/token-info` | `read` | 无 | 权限范围、Token 状态和到期时间，不返回凭据 |
| GET | `/publish/ready-videos` | `publish` | `page`、`pageSize` | 已绑定系统成片 |
| GET | `/publish/history` | `publish` | `page`、`pageSize` | 当前连接的发布和挂载任务历史 |
| GET | `/publish/settings` | `read` | 无 | 只读账号发布限制：支持的可见范围、互动禁用标志和最长视频时长；不代表本次作品的选择 |
| GET | `/publish/hashtags` | `read` | `keyword`*、`language` | 话题推荐 |
| GET | `/publish/locations` | `read` | `query`* | 地点搜索 |
| GET | `/videos` | `read` | `cursor`、`pageSize` | 作品列表与互动指标 |
| GET | `/comments/list` | `comments.read` | `videoId`*、`cursor`、`pageSize` | 作品评论列表 |
| GET | `/comments/replies` | `comments.read` | `videoId`*、`commentId`*、`cursor`、`pageSize` | 评论回复列表 |
| POST | `/comments/create` | `comments.write` | `videoId`*、`text`、`imageUri`、`imageWidth`、`imageHeight` | 文字与图片至少一项。传图时须附像素宽高 |
| POST | `/comments/reply` | `comments.write` | `videoId`*、`commentId`*、`text`、`imageUri`、`imageWidth`、`imageHeight` | 回复评论。传图时须附像素宽高 |
| POST | `/comments/like` | `comments.write` | `commentId`*、`action`* | 点赞或取消点赞 |
| POST | `/comments/hide` | `comments.write` | `videoId`*、`commentId`*、`action`* | 隐藏或恢复评论 |
| POST | `/comments/delete` | `comments.write` | `commentId`* | 删除自有评论 |
| POST | `/comments/image` | `comments.write` | 原始 JPEG 字节* | 上传评论 JPEG，使用返回的 image_uri、image_width、image_height |
| GET | `/discovery/trending` | `read` | `personalized` | 热搜词 |
| GET | `/discovery/keywords` | `read` | `query`*、`personalized` | 推荐搜索词 |
| GET | `/spark/status` | `spark.read` | `itemId`* | 查询作品广告授权状态 |
| GET | `/spark/recommend` | `spark.read` | `cursor`、`pageSize` | 查询推荐作品 |
| POST | `/spark/setting` | `spark.write` | `itemId`*、`adPromotable`*、`authorizationDays` | 开启或关闭广告授权 |
| POST | `/spark/authorize` | `spark.write` | `itemId`*、`authorizationDays` | 生成或延长授权码 |
| POST | `/spark/delete` | `spark.write` | `itemId`* | 撤销作品广告授权码 |
| GET | `/tto/prerequisites` | `tto.read` | 无 | 查询当前连接的品牌 TCM 准备状态 |
| GET | `/tto/campaigns` | `tto.read` | `page`、`pageSize` | 查询项目和可用官方邀请链接；每页 1 至 5 条，默认 5 条 |
| POST | `/tto/link-requests` | `tto.read` | `officialInviteLink`* | 根据官方邀请查询达人关联请求，不修改数据 |
| POST | `/tto/join` | `tto.write` | `officialInviteLink`* | 达人加入活动 |
| POST | `/tto/confirm` | `tto.write` | `linkRequestId`*、`action`* | 确认或拒绝达人关联请求 |
| POST | `/disconnect` | `manage` | 无 | 解除当前连接，不撤销其他工作区的账号授权 |
