# TikTok 商务发布 OpenAPI

本接口调用 TikTok API for Business (Organic)，不是 `/tiktok/` Content Posting 或 TikTok Shop。

## 开通和鉴权

1. 账号持有人先在「商务发布中心」完成商务授权。第三方只查询授权状态，不接收 TikTok Token，不代做 OAuth 回调。
2. 平台运营审批后，在 `tk_business_open_connection` 为客户端和工作区绑定该商务账号。绑定包含 `connection_id`（`bizconn_` 加 32 位小写十六进制随机串）、`client_id`、`workspace_id` 以及从同一商务账号行取得的 `tenant_id`、`company_id`、`account_id`。禁用绑定将关闭该工作区对账号及对应任务的访问；不影响后台账号。
3. 为客户端显式授予 `tiktok-business.auth` 和/或 `tiktok-business.publish`。沿用 [HMAC 签名规则](tiktok-integration.md#2-hmac-调用规则)，四个签名头同时必填。每个签名请求只有一个小写 UUID `?workspaceId=...`，它是签名请求目标的一部分。调用方后端必须先验证成员权限再签名。

## 调用顺序

下表使用前缀 `/admin-api/tk/open/v1/tiktok-business`，各路径均需追加已签名的 `workspaceId`。

| 接口 | 权限 | 用途 |
| --- | --- | --- |
| `GET /connections` | `tiktok-business.auth` | 查询工作区已绑定账号和 `connectionId`。 |
| `GET /auth/connections/{id}` | `tiktok-business.auth` | 查询账号授权及发布权限；不触发 OAuth。 |
| `POST /media/{connectionId}/{type}` | `tiktok-business.publish` | 签名并发送 `application/octet-stream` 原始字节，`VIDEO` 为 MP4，`PHOTO` 为 JPEG，单文件上限 8 MiB。返回 `mediaId`，只能由所属连接使用。较大视频可在后台商务发布中心上传。 |
| `POST /publish/tasks` | `tiktok-business.publish` | 创建下列三类任务。 |
| `GET /publish/tasks/{id}` | `tiktok-business.publish` | 查询任务；后台对同一处理中任务最多每 10 秒向 TikTok 刷新一次。 |

`PUBLISH`：传同一连接下的 1 个视频 `mediaId`，或按顺序传 1 至 35 个图片 `mediaId`；不传邀请。`PUBLISH_AND_ATTACH`：传一个视频 `mediaId` 与官方 `officialInviteLink`，由达人账号先加入再公开发布，不支持草稿。`LINK_EXISTING`：传 TikTok 已发布的 `postId` 和官方邀请，不传媒体；受理不代表关联完成。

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
