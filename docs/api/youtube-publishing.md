# YouTube OpenAPI 接入指南

外部合作方先看 [三渠道发布联调指南](social-publishing-partner-integration.md)；本页用于核对 YouTube 专属参数。

## 开通与签名

生产基地址：`https://tkassetplant.fnn.net.cn`。以下接口统一加前缀 `/admin-api/tk/open/v1/youtube`。

- 由运营为调用方 HMAC 客户端开通 `youtube.auth` 与 `youtube.publish`。两套凭据不可混用：ClipForge 签名密钥仅存在 SaaS 后端，Google OAuth 凭据和刷新令牌仅存在 ClipForge 后端。
- 每个签名请求都必须有 `?workspaceId=<小写 UUID>`。SaaS 后端应从当前登录用户的工作区权限中取得该值，不相信浏览器传入的归属。连接、上传和任务不跨客户端或工作区共享。
- 请求头：`X-TK-Client-Id`、`X-TK-Timestamp`（Unix 秒）、`X-TK-Nonce`（每次唯一）、`X-TK-Signature`。签名原文依次为 HTTP 方法、原始路径及查询串、时间戳、Nonce、原始请求体 SHA-256 小写十六进制。用 LF 连接，无末尾换行；签名为 HMAC-SHA256 的 Base64。GET 计算空字节的哈希，分片计算实际二进制字节的哈希。
- 业务响应为 `{code,msg,data,requestId}`，只有 `code=0` 表示调用成功。浏览器跳转与回调不走 HMAC。

## 频道授权与连接

| 方法与路径 | 请求与结果 |
| --- | --- |
| `POST /auth/sessions` | 可选 `endUserId`（仅业务备注）。返回 `authSessionId`、`launchUrl`、`expireTime` 和 `PENDING`。 |
| `GET /auth/sessions/{sessionId}/launch` | 浏览器直接打开返回的完整 `launchUrl`，其一次性票据有效期 10 分钟。不要记录或拼接该 URL。 |
| `GET /auth/callback` | Google 浏览器回调；部署也可复用已登记的工作台回调。C 端不直接请求此接口。 |
| `GET /auth/sessions/{sessionId}` | 轮询 `PENDING`、`EXCHANGING`、`SUCCESS`、`FAILED` 或 `EXPIRED`。成功后保存 `connectionId`，失败读取 `errorCode`。 |
| `GET /connections` | 返回当前工作区连接数组，含 `connectionId`、`channelId`、`channelTitle`、`workspaceId`、`status`。 |
| `POST /connections/{connectionId}/profile/refresh` | 无请求体，刷新并返回频道资料。 |
| `DELETE /connections/{connectionId}` | 解除本工作区绑定并清除已存令牌。不会解除 Google 端其他应用或工作区的授权。 |

用户在 Google 选择一个 YouTube 频道，授权完成后返回 SaaS 页面；SaaS 后端每 3 至 5 秒查询会话。连接状态为 `AUTHORIZED` 才可发布；`EXPIRED`、`REVOKED` 需要重新授权。授权测试模式、频道资格和公开发布可用性由 Google 控制台及 YouTube 决定。

## 视频上传

| 方法与路径 | 请求与结果 |
| --- | --- |
| `POST /media/uploads` | `fileName`（MP4）、`fileSize`（字节）、可选 `contentType`（`video/mp4`）、`sha256`（64 位十六进制，推荐）。返回 `uploadId`、`uploadMode`、`expireTime` 和上传参数。 |
| `GET /media/uploads/{uploadId}` | 返回 `status`、`fileSize`、`uploadedSize`、`uploadMode`、`mediaId`。 |
| `POST /media/uploads/{uploadId}/chunks/{chunkIndex}` | LOCAL 模式，`application/octet-stream`，索引从 0 开始，按 `chunkSize` 和 `totalChunks` 切片，最后一片可较短。 |
| `POST /media/uploads/{uploadId}/complete` | 提交 `fileSize` 和初始化时的 `sha256`（如有），校验通过返回 `status=READY` 和 `mediaId`。 |

OSS 模式：向 `uploadUrl` 发送 multipart 表单，依次放入 `key=objectKey`、`policy`、`OSSAccessKeyId=fields.accessKeyId`、`Signature=fields.signature`、`success_action_status=200`、`x-oss-meta-sha256=fields.sha256`（存在时），最后放 `file`。成功后调用 `complete`。不要把 ClipForge 的签名头发给 OSS，也不要接受任意外链代替视频上传。

### 已有 OSS 成片（按工作区开通）

`POST /media/sources?workspaceId=<UUID>` 需要 `youtube.publish`。调用后端需先核验成片归属，提交 `registrationKey`（同一请求保留原小写 UUID）、`objectKey`（OSS 的原始对象键，不是 URL）、`fileSize`（字节）和 `etag`（去引号）。接口检查限定源桶的 12 字节读取、大小、ETag 和 MP4 文件头。成功返回 `READY`、`mediaId` 和 `fileSize`，无需分片或 `complete`；这不代表 YouTube 已收到视频。继续用原发布接口和原发布幂等键。

默认不开放。服务端配置 `tk.youtube-open-api.direct-source.{client-id,workspace-id,origin,prefixes}`，绑定一个签名客户端、一个上游工作区和 OSS 原始 HTTPS 域名；`prefixes` 只包含该合作方的成片路径，需要以 `/` 结尾。优先使用仅对这些路径具备 `oss:GetObject` 的独立 RAM 凭据（通过生产密钥配置，不写仓库）；如不设置 `access-key-id` 和 `access-key-secret`，只在已配置的 OSS 桶与 `origin` 完全匹配时复用。媒体数据库不存签名链接；重试重新生成，只按原 ETag 读分段，不追随跳转。

只有收到明确的 `YOUTUBE_DIRECT_SOURCE_UNAVAILABLE` 才能在提交发布前回退到上传会话。请求超时应重试同一个 `registrationKey`，不能把不确定结果当作未登记；`MEDIA_SOURCE_CHANGED` 表示对象有变更，停止并核对。首次开通用测试成片做登记与重复登记，不调用发布接口。停用时先关闭调用方的新登记路径，再等待存量任务结束。

## 提交发布任务

`POST /publish/tasks` 必填 JSON 字段 `idempotencyKey`（1 至 128 个可见 ASCII 字符，随请求体签名）。可同时传 `Idempotency-Key` 请求头，但值必须一致。请求示例：

```json
{
  "idempotencyKey": "saas-video-request-001",
  "connectionId": "ytconn_example",
  "mediaId": "media_example",
  "title": "示例标题",
  "description": "示例说明",
  "privacyStatus": "private",
  "madeForKids": false,
  "containsSyntheticMedia": false
}
```

标题限 100 字符；描述可省略，限 5000 UTF-8 字节；两者不含尖括号。`privacyStatus` 为 `private`、`unlisted` 或 `public`，响应里的该字段为请求值。`madeForKids` 必填；`containsSyntheticMedia` 默认 `false`。首期为立即提交单条视频，分类固定为 `22`；不支持定时发布、标签、缩略图或播放列表。

`GET /publish/tasks/{taskId}` 返回 `taskId`、`workspaceId`、`connectionId`、`mediaId`、`status`、`platformStatus`、`privacyStatus`、`youtubeVideoId`、`publishUrl`、`retryable`、`retryCount`、`errorCode`、`uploadedBytes`。拿到 `taskId` 仅表示受理；推荐每 5 至 15 秒查询，`SUCCESS` 表示 YouTube 处理完成，不表示已对公众可见。

| 状态或错误 | C 端处理 |
| --- | --- |
| `PENDING` | 继续查询；`YT_UPLOAD` 表示平台上传中，`YT_PROCESSING` 表示平台处理中。 |
| `SUCCESS` | 显示 `youtubeVideoId` 和 `publishUrl`。 |
| `FAILED` | 展示 `errorCode`。仅当 `retryable=true` 时允许 `POST /publish/tasks/{taskId}/retry`，最多 3 次，沿用原任务、断点或视频 ID。 |
| `UNKNOWN` | 上传结果不确定或断点过期，先查 YouTube Studio，禁止自动创建新任务或重试。 |
| `IDEMPOTENCY_KEY_CONFLICT` | 原键已用于不同参数或工作区。超时应保留原参数和原键，用新的时间戳和 Nonce 重新签名。 |
| `YOUTUBE_CONNECTION_DISABLED` | 重新授权同一工作区和频道，再按 `retryable` 决定是否重试原任务。 |
| `YOUTUBE_WORKSPACE_INVALID` | 补充正确的已签名 `workspaceId`。 |
| `YOUTUBE_OPEN_API_DISABLED` / `OPEN_API_PERMISSION_DENIED` | 联系管理员核对开关或当前客户端权限。 |

已配置发布回调的客户端可接收现有签名回调 `publish.completed` / `publish.failed`，新负载包含 `platform=youtube`，按 `eventId` 去重并按 `status` 判断。回调只作通知，查询接口为最终准据。

## 上线条件

更改 Google OAuth redirect URI 时须在 Google 控制台登记完全一致的 HTTPS 地址。首次联调先授权测试频道，并经用户确认后使用 `private` 做真实上传验证。测试模式或未完成适用的审核时，不承诺公开视频发布。

## 作品数据（只读）

以下接口沿用 `youtube.publish` 和已签名 `workspaceId`。只接受当前调用方和工作区的成功任务 ID，不接受任意视频 ID。基础快照使用已有的 `youtube.readonly`。

| 方法与后缀 | 结果 |
| --- | --- |
| `GET /publish/tasks/{taskId}/video` | 实际可见性、上传状态、公开或计划时间、封面、时长以及播放、点赞、评论计数。未知字段为 `null`，不等于零。 |
| `GET /publish/tasks/{taskId}/report` | `kind` 必填，为 `daily`、`retention`、`traffic`、`country`、`device`、`audience` 或 `shares`；`days` 为 7、28 或 90，默认 28。返回 YouTube 的日期、列与行，非实时。 |
| `GET /publish/tasks/{taskId}/comments` | `pageToken` 翻页；传当前作品的顶层评论 `parentId` 查询回复。关闭评论时返回 `data.state=COMMENTS_DISABLED`。 |

业务成功时按 `data.state` 处理：`AVAILABLE` 表示有数据，`EMPTY` 表示报表或评论无数据，`NOT_PERMITTED` 表示平台未授权，`UNAVAILABLE` 表示作品或数据不可用。`YOUTUBE_VIDEO_NOT_READY` 表示任务还没有可查询的作品；`YOUTUBE_INSIGHT_FILTER_INVALID` 表示过滤参数不合法。过滤参数与 `workspaceId` 一起签名。

分析和评论各自依赖 OAuth 审核与频道授权。普通授权是否附加分析、评论权限分别由 `TK_YOUTUBE_ANALYTICS_CONSENT_ENABLED` 和 `TK_YOUTUBE_COMMENTS_CONSENT_ENABLED` 控制，默认不请求。缺少数据或权限不更改已有任务状态，也不会提交或重试作品。

## 频道订阅与作品带来的订阅

以下路径均须 HMAC 签名，查询串必须包含 `?workspaceId=<小写 UUID>`，两个 POST 均使用空请求体。

| 接口 | 权限 | 用法 |
| --- | --- | --- |
| `GET /connections/{connectionId}/subscribers` | `youtube.auth` | 当前已授权频道的订阅、总观看、公开视频数及每日变化，正常约 6 小时自动同步。 |
| `POST /connections/{connectionId}/subscribers/refresh` | `youtube.auth` | 手动同步；短时间重复刷新可返回旧值和 `throttled=true`，不要循环调用。 |
| `POST /connections/{connectionId}/analytics/authorize` | `youtube.auth` | 仅用户主动选择补授权时调用。打开返回的 `launchUrl`，按原会话接口轮询 `authSessionId`。必须选择原频道并授予 `yt-analytics.readonly` 且保留发布和已授予的评论权限；不新增连接。 |
| `GET /publish/tasks/{taskId}/subscribers` | `youtube.publish` | 只接受同工作区成功任务，按视频筛选近 30 天报表，不含频道总量。 |

`data.state=OK` 后分别判断各字段。`totals.subscriberCount`、`viewCount`、`videoCount` 为十进制字符串，按平台返回精度展示；`hidden=true` 不提供订阅数。`syncedAt` 为 UTC 同步时间，不是统计截止日。`SYNCING` 稍后再查，`REAUTH_REQUIRED` 需重新授权，`NOT_PERMITTED` 或 `UNAVAILABLE` 不是零。

`report.state=AUTH_REQUIRED` 表示需单独授权分析，仍可展示已有总量；`EMPTY` 表示无可用行。`report.state=OK` 时 `days` 按太平洋日期升序至 `end`（昨天），格式为 `{"day":"2026-12-01","gained":3,"lost":1}`。净增为新增减流失，昨天、近 7 天、近 30 天分别取末尾 1、7、30 行。只有 `day` 的行表示延迟或缺失，区间未齐不能作为完整合计，缺失值均不可填零。
