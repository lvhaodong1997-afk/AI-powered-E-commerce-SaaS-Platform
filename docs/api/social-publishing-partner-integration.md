# ClipForge 合作方开放 API：YouTube、Facebook、Instagram

版本 1.0 · 2026-12-18 · 适用于合作方后端、前端和联调人员。

这份指南沿用 ClipForge TikTok 开放接口的接入方式：合作方（C 方）只调用 ClipForge（A 方），由 A 方处理 Google 或 Meta 的 OAuth、平台令牌和发布任务。下文描述已有接口，不代表已对当前合作方开通。开始前请 A 方确认三个渠道各自的目标环境和联调资格。

配套交付：[三渠道 OpenAPI JSON](social-publishing.openapi.json) · [Postman 集合](social-publishing.postman_collection.json) · [YouTube 字段参考](youtube-publishing.md) · [Facebook / Instagram 字段参考](meta-publishing.md)。

## 1. 开通与平台能力

生产候选基地址：`https://tkassetplant.fnn.net.cn`。双方先确认实际联调基地址。接口前缀为 `/admin-api/tk/open/v1/{platform}`，`platform` 只取 `youtube`、`facebook` 或 `instagram`。

| 平台 | 调用方权限 | 连接类型 | 已实现内容类型 | 生产联调门槛 |
| --- | --- | --- | --- | --- |
| YouTube | `youtube.auth`、`youtube.publish` | YouTube 频道 | 单条 MP4，`private`、`unlisted`、`public` | 先验证私密上传；实际可见性以作品查询或 YouTube Studio 为准。报表和评论另核权限。 |
| Facebook | `facebook.auth`、`facebook.publish` | Facebook Page | 纯文字、单张 JPEG、单条 MP4 Reel | A 方确认环境已启用，授权人有目标 Page 内容权限，且测试发布通过。 |
| Instagram | `instagram.auth`、`instagram.publish` | Instagram 专业账号 | 单张 JPEG、单条 MP4 Reel，可带文案 | `instagram_business_content_publish` 复审并完成生产联调前，不向非测试用户承诺正式发布。 |

A 方从「开放 API → 新增调用方」给每家合作方单独创建 `clientId`、`clientSecret`，按需配置权限、限额、出口 IP 白名单和授权/发布回调；接收回调才需要 `callbackSecret`。真实密钥通过安全渠道单独交付。C 方后端从已验证的业务归属取得固定的小写 UUID 格式 `workspaceId`；不能信任浏览器随意指定的工作区，也不要每次请求生成新的工作区 ID。连接、素材和任务不跨调用方、工作区或平台使用。

## 2. 签名与调用流程

所有服务端调用，包括 GET、无请求体的 POST 和二进制分片，都必须签名。必须在查询串中放一个且仅一个 `workspaceId`；YouTube 报表和评论可另带下文列出的过滤参数。浏览器授权跳转、平台回调和 OSS 直传不带 A 方签名头；不要把 `clientSecret` 交给前端。响应 `{code,msg,data,requestId}` 中只有 `code=0` 表示调用成功；查询时还要判断 `data.status` 或 `data.state`。

```js
import { createHash, createHmac, randomUUID } from 'node:crypto'

async function tkRequest({ baseUrl, clientId, clientSecret, workspaceId, platform,
  method, path, query = {}, body, bytes }) {
  const search = new URLSearchParams({ ...query, workspaceId })
  const target = `/admin-api/tk/open/v1/${platform}${path}?${search}`
  const payload = bytes ?? (body === undefined ? Buffer.alloc(0) : Buffer.from(JSON.stringify(body), 'utf8'))
  const ts = String(Math.floor(Date.now() / 1000))
  const nonce = randomUUID()
  const digest = createHash('sha256').update(payload).digest('hex')
  const signature = createHmac('sha256', clientSecret)
    .update([method, target, ts, nonce, digest].join('\n')).digest('base64')
  const headers = {
    'X-TK-Client-Id': clientId, 'X-TK-Timestamp': ts,
    'X-TK-Nonce': nonce, 'X-TK-Signature': signature
  }
  if (bytes !== undefined) headers['Content-Type'] = 'application/octet-stream'
  else if (body !== undefined) headers['Content-Type'] = 'application/json'
  const response = await fetch(new URL(target, baseUrl), {
    method, headers, body: payload.length ? payload : undefined, redirect: 'error'
  })
  const result = await response.json()
  if (!response.ok || result.code !== 0) {
    throw Object.assign(new Error(result.msg || `HTTP ${response.status}`), {
      code: result.code, requestId: result.requestId, status: response.status
    })
  }
  return result.data
}
```

签名原文是大写方法、发送的原始路径及查询串、Unix 秒时间戳、单次 nonce、请求体 SHA-256 小写十六进制，按 LF 拼接且无末尾换行。重复调用使用新时间戳/nonce，签名后不要重排查询参数或重新序列化请求体。

使用 Postman 时，导入集合，在仅本地使用的环境填写 `baseUrl`、`clientId`、`clientSecret`、`workspaceId`、`platform`。关闭自动跟随重定向，逐条发送并将返回的 ID 填入环境。POST 默认跳过；核对测试账号后，在环境中把 `allowRequest` 设为将要发送的完整请求名，每次仅放行一个请求，发送前自动清除该设置。不使用一键运行，凭证不要随集合一起导出。

```text
C 方后端创建授权会话 → 用户浏览器登录并授权 → C 方后端查询会话
  → Facebook 选 Page → 保存 connectionId → 上传素材取得 mediaId
  → 提交发布任务并保存 taskId → 查询任务状态和平台作品 ID / 链接
```

## 3. 授权与账号连接

| 方法与路径 | 请求 | 成功后的下一步 |
| --- | --- | --- |
| `POST /auth/sessions` | 可发空请求体；YouTube 可传 `endUserId` 作为业务备注 | 保存 `authSessionId`、`expireTime`；YouTube 打开 `launchUrl`，Facebook/Instagram 打开 `authorizeUrl`。原样交给用户浏览器，不记录带票据的 URL。 |
| `GET /auth/sessions/{authSessionId}` | 无请求体 | 每 3–5 秒查询。`PENDING`/`EXCHANGING` 继续；`SUCCESS` 保存 `connectionId`；`FAILED`/`EXPIRED` 停止并重新发起。 |
| `POST /auth/sessions/{authSessionId}/select-page` | 仅 Facebook，在 `PAGES_READY` 时由用户从 `data.pages` 里选择，提交 `{"pageId":"123456"}` | 再查询至 `SUCCESS` 并保存 `connectionId`。 |
| `GET /connections` | 无请求体 | 查询当前工作区的连接；仅用 `AUTHORIZED` 连接发起发布。 |
| `DELETE /connections/{connectionId}` | 无请求体 | 解除当前绑定，不删除已经发布的作品。 |
| `POST /connections/{connectionId}/profile/refresh` | 仅 YouTube，无请求体 | 更新频道资料。 |
| `GET /connections/{connectionId}/subscribers` | YouTube，`youtube.auth` | 读取 `totals`、`syncedAt` 和 `report`。隐藏、未授权或延迟数据不可填零。 |
| `POST /connections/{connectionId}/subscribers/refresh` | YouTube，`youtube.auth`，无请求体 | 手动刷新；默认约 6 小时同步，`throttled` 表示限频。 |
| `POST /connections/{connectionId}/analytics/authorize` | YouTube，`youtube.auth`，无请求体 | `report.state=AUTH_REQUIRED` 时由原绑定人主动开启分析，按原授权会话轮询，必须选择同一频道。 |
| `GET /publish/tasks/{taskId}/subscribers` | YouTube，`youtube.publish` | 成功作品近 30 天每日新增、流失，详见 [订阅指标口径](youtube-publishing.md)。 |

A 方负责平台 OAuth 回调。C 方不需要提供 Google 或 Meta redirect URI，也不要在 C 方调用平台回调接口。

## 4. 上传素材

| 方法与路径 | 请求与结果 |
| --- | --- |
| `POST /media/uploads` | YouTube：`{"fileName":"sample.mp4","contentType":"video/mp4","fileSize":123456,"sha256":"<整文件SHA-256>"}`，其中 `sha256` 推荐填写。Meta：`{"contentType":"image/jpeg","fileSize":123456,"sha256":"<整文件SHA-256>"}`，`sha256` 必填；Reel 改用 `video/mp4`。返回 `uploadId` 和上传参数。 |
| `POST /media/uploads/{uploadId}/chunks/{chunkIndex}` | `LOCAL` 分片，从 0 开始，按响应里的 `chunkSize` 切分，最后一片可较短；签原始字节，禁止 Base64、multipart 或 JSON 封装。 |
| `GET /media/uploads/{uploadId}` | 查询上传进度、状态和最终 `mediaId`。 |
| `POST /media/uploads/{uploadId}/complete` | Meta 发空请求体；YouTube 发 `{"fileSize":123456,"sha256":"<初始化时的SHA-256>"}`，未提供摘要时省略该字段。等到 `READY` 才使用 `mediaId`。 |

YouTube 若返回 `OSS`，按 [YouTube 上传指南](youtube-publishing.md) 的表单字段直传，再签名调用 `complete`。Postman 集合覆盖授权、上传会话、完成、发布和查询；二进制分片用上面的 `tkRequest` 传 `bytes`，上传前用整文件计算摘要。Meta 当前限制：JPEG 8,000,000 字节，MP4 100,000,000 字节，分片 4 MiB。Facebook 纯文字跳过这一节。三平台都不要用任意外链代替 `mediaId`。

本地分片示例：`fileName` 为本地文件路径，`fileSize` 为初始化时提交的字节数，`cfg` 包含第 2 节的连接参数，`plan` 为初始化上传返回的 `data`。只有 `plan.uploadMode === 'LOCAL'` 才执行。

```js
import { open } from 'node:fs/promises'

const file = await open(fileName, 'r')
try {
  for (let i = 0; i < plan.totalChunks; i++) {
    const offset = i * plan.chunkSize
    const bytes = Buffer.alloc(Math.min(plan.chunkSize, fileSize - offset))
    let read = 0
    while (read < bytes.length) {
      const { bytesRead } = await file.read(bytes, read, bytes.length - read, offset + read)
      if (bytesRead === 0) throw new Error('Source file changed during upload')
      read += bytesRead
    }
    await tkRequest({ ...cfg, method: 'POST', path: `/media/uploads/${plan.uploadId}/chunks/${i}`, bytes })
  }
} finally {
  await file.close()
}
```

## 5. 发布与查询

`POST /publish/tasks` 下方三种请求选一种。首次验证仅使用获准的测试频道/Page/账号；YouTube 示例的可见性是私密。Meta 发布会创建实际帖子或 Reel。

```json
{"idempotencyKey":"partner-yt-001","connectionId":"<youtubeConnectionId>","mediaId":"<youtubeMediaId>","title":"Integration test","description":"Sample upload","privacyStatus":"private","madeForKids":false,"containsSyntheticMedia":false}
```

```json
{"idempotencyKey":"partner-fb-001","connectionId":"<facebookConnectionId>","mediaType":"TEXT","text":"Integration test"}
```

```json
{"idempotencyKey":"partner-ig-001","connectionId":"<instagramConnectionId>","mediaId":"<instagramMediaId>","mediaType":"IMAGE","text":"Integration test"}
```

Facebook/Instagram Reel 使用 `mediaType=VIDEO` 以及已上传的 MP4 `mediaId`。`idempotencyKey` 随请求体签名，可选 `Idempotency-Key` 请求头如有须一致。超时重发保持原 JSON 参数和业务键，只更新签名时间戳和 nonce。

拿到 `taskId` 表示任务已受理。每 5–15 秒调用 `GET /publish/tasks/{taskId}`，适当退避。`PENDING` / `PROCESSING` 继续查询；`SUCCESS` 记录作品 ID 和 `publishUrl`（可能为空），并按平台核对可见性。`FAILED` / `REAUTH_REQUIRED` / `UNKNOWN` 停止自动轮询；`UNKNOWN` 先核对平台是否已发出，禁止自动换键重发。YouTube 仅在 `FAILED` 且 `retryable=true` 时调用 `POST /publish/tasks/{taskId}/retry` 继续原任务；Meta 没有对应公开重试端点。

| 响应或错误 | C 方处理 |
| --- | --- |
| 签名失败 / 未授权 | 核对原始查询串、字节摘要、机器时钟、客户端权限和出口 IP；不要输出密钥。 |
| `YOUTUBE_WORKSPACE_INVALID` | 用业务实际归属的合法小写 UUID 重新签名。 |
| `IDEMPOTENCY_KEY_CONFLICT` / `META_IDEMPOTENCY_CONFLICT` | 核对同一业务键的原请求，禁止不明原因下换键重复发。 |
| `YOUTUBE_OPEN_API_DISABLED` / `META_OPEN_API_DISABLED` | 联系 A 方核对目标环境，停止重试。 |
| `REAUTH_REQUIRED` / 连接失效 | 让同一工作区的用户重新授权；保留原任务 ID，按任务状态决定后续动作。 |

## 6. YouTube 作品数据与回调

以下仅支持本调用方、当前工作区的成功任务，权限为 `youtube.publish`。路径前缀均为 `/publish/tasks/{taskId}`。

| 后缀 | 参数与结果 |
| --- | --- |
| `GET /video` | 实际可见性、作品标题、封面、时长、时间和播放/点赞/评论计数；`null` 是未知，不是零。 |
| `GET /report` | `kind` 必填：`daily`、`retention`、`traffic`、`country`、`device`、`audience` 或 `shares`；`days` 为 `7`、`28`、`90`，默认 `28`。结果含 `columns`、`rows`、日期范围，非实时。 |
| `GET /comments` | `pageToken` 翻页；传当前视频顶层评论 `parentId` 查回复；关闭评论时 `data.state=COMMENTS_DISABLED`。 |

报表和评论分别受目标环境开关、平台审核和频道授权约束。`EMPTY` 可正常显示无数据，`NOT_PERMITTED` 联系 A 方核对授权，`UNAVAILABLE` 不代表发布失败。

回调可选。YouTube 授权靠查询，发布发送 `publish.completed` / `publish.failed`；Facebook、Instagram 支持 `authorization.completed` / `publish.completed`，失败仍以查询为准。验证 `X-TK-Event-Id`、`X-TK-Timestamp`、`X-TK-Signature`：用 `callbackSecret` 对 `eventId`、时间戳、原始 JSON 字节 SHA-256 小写十六进制摘要三行（LF 分隔，无末尾换行）做 HMAC-SHA256，再以 Base64 比较；验证后按 `eventId` 去重、快速返回 2xx。

**联调验收：** 记录授权成功的 `connectionId`、上传 `READY` 的 `mediaId`（纯文字除外）、最终 `taskId` 及平台作品 ID 或链接。在平台端核对账号、素材、文案和可见性；区分「接口受理」「平台完成」「用户可见」。
