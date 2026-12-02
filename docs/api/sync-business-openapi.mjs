import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { deepStrictEqual } from 'node:assert'
import { execFileSync } from 'node:child_process'

const here = path.dirname(fileURLToPath(import.meta.url))
const site = path.resolve(here, '../../ruoyi-vue-pro-master/ruoyi-vue-pro-master/ruoyi-vue-pro-master/yudao-ui/yudao-ui-admin-vue3/public/api-reference')
const specPath = path.join(here, 'tk-platform-openapi.json')
const root = '/admin-api/tk/open/v1/tiktok-business'
const connection = `${root}/connections/{id}`
const read = 'read', publish = 'publish', manage = 'manage'
const cr = 'comments.read', cw = 'comments.write', sr = 'spark.read', sw = 'spark.write', tr = 'tto.read', tw = 'tto.write'
const page = ['page:i', 'pageSize:i'], cursor = ['cursor', 'pageSize:i']
const rows = [
  ['GET', 'profile', read, '商务账号资料'],
  ['GET', 'insights', read, '账号洞察，日期参数成对填写', ['startDate:d', 'endDate:d']],
  ['GET', 'token-info', read, '权限范围、Token 状态和到期时间，不返回凭据'],
  ['GET', 'publish/ready-videos', publish, '已绑定系统成片', page],
  ['GET', 'publish/history', publish, '当前连接的发布和挂载任务历史', page],
  ['GET', 'publish/settings', read, '只读账号发布限制：支持的可见范围、互动禁用标志和最长视频时长；不代表本次作品的选择'],
  ['GET', 'publish/hashtags', read, '话题推荐', ['keyword!', 'language']],
  ['GET', 'publish/locations', read, '地点搜索', ['query!']],
  ['GET', 'videos', read, '作品列表与互动指标', cursor],
  ['GET', 'comments/list', cr, '作品评论列表', ['videoId:id!', ...cursor]],
  ['GET', 'comments/replies', cr, '评论回复列表', ['videoId:id!', 'commentId:id!', ...cursor]],
  ['POST', 'comments/create', cw, '文字与图片至少一项。传图时须附像素宽高', ['videoId:id!', 'text', 'imageUri', 'imageWidth:px', 'imageHeight:px']],
  ['POST', 'comments/reply', cw, '回复评论。传图时须附像素宽高', ['videoId:id!', 'commentId:id!', 'text', 'imageUri', 'imageWidth:px', 'imageHeight:px']],
  ['POST', 'comments/like', cw, '点赞或取消点赞', ['commentId:id!', 'action:LIKE/UNLIKE!']],
  ['POST', 'comments/hide', cw, '隐藏或恢复评论', ['videoId:id!', 'commentId:id!', 'action:HIDE/UNHIDE!']],
  ['POST', 'comments/delete', cw, '删除自有评论', ['commentId:id!']],
  ['POST', 'comments/image', cw, '上传评论 JPEG，使用返回的 image_uri、image_width、image_height', ['binary']],
  ['GET', 'discovery/trending', read, '热搜词', ['personalized:b']],
  ['GET', 'discovery/keywords', read, '推荐搜索词', ['query!', 'personalized:b']],
  ['GET', 'spark/status', sr, '查询作品广告授权状态', ['itemId:id!']],
  ['GET', 'spark/recommend', sr, '查询推荐作品', cursor],
  ['POST', 'spark/setting', sw, '开启或关闭广告授权', ['itemId:id!', 'adPromotable:b!', 'authorizationDays:7/30/60/365']],
  ['POST', 'spark/authorize', sw, '生成或延长授权码', ['itemId:id!', 'authorizationDays:7/30/60/365']],
  ['POST', 'spark/delete', sw, '撤销作品广告授权码', ['itemId:id!']],
  ['GET', 'tto/prerequisites', tr, '查询当前连接的品牌 TCM 准备状态'],
  ['GET', 'tto/campaigns', tr, '查询项目和可用官方邀请链接；每页 1 至 5 条，默认 5 条', ['page:i', 'pageSize:tcmSize']],
  ['POST', 'tto/link-requests', tr, '根据官方邀请查询达人关联请求，不修改数据', ['officialInviteLink!']],
  ['POST', 'tto/join', tw, '达人加入活动', ['officialInviteLink!']],
  ['POST', 'tto/confirm', tw, '确认或拒绝达人关联请求', ['linkRequestId:id!', 'action:APPROVE/REJECT!']],
  ['POST', 'disconnect', manage, '解除当前连接，不撤销其他工作区的账号授权']
]

function parse(field) {
  const required = field.endsWith('!')
  const [name, type] = field.replace(/!$/, '').split(':')
  let schema = { type: 'string' }
  if (type === 'id') schema.pattern = '^[0-9]{1,32}$'
  if (type === 'i') schema = { type: 'integer', minimum: 1, maximum: name === 'page' ? 200 : 50, default: name === 'page' ? 1 : 20 }
  if (type === 'tcmSize') schema = { type: 'integer', minimum: 1, maximum: 5, default: 5 }
  if (type === 'px') schema = { type: 'integer', minimum: 1, maximum: 9999 }
  if (type === 'b') schema = { type: 'boolean' }
  if (type === 'd') schema.format = 'date'
  if (type?.includes('/')) schema = name === 'authorizationDays'
    ? { type: 'integer', enum: type.split('/').map(Number) }
    : { type: 'string', enum: type.split('/') }
  return { name, required, schema }
}

const source = (process.argv.includes('--restore-format')
  ? execFileSync('git', ['show', 'HEAD:docs/api/tk-platform-openapi.json'], { cwd: here, encoding: 'utf8' })
  : fs.readFileSync(specPath, 'utf8')).replaceAll('\r\n', '\n')
const original = JSON.parse(source)
const spec = JSON.parse(source)
const { parameters, schemas } = spec.components
const ref = id => ({ $ref: `#/components/${id}` })
const result = schema => ({ description: 'OK', content: { 'application/json': { schema: {
  type: 'object', required: ['code', 'msg', 'data', 'requestId'], properties: {
    code: { type: 'integer', enum: [0] }, msg: { type: 'string' }, data: schema, requestId: { type: 'string', nullable: true }
  }
} } } })
const error = ref('responses/MetaError')
const signature = ref('parameters/BusinessWorkspace')
const json = schema => ({ required: true, content: { 'application/json': { schema } } })
const object = fields => {
  const parsed = fields.map(parse)
  const required = parsed.filter(p => p.required).map(p => p.name)
  return { type: 'object', properties: Object.fromEntries(parsed.map(p => [p.name, p.schema])), ...(required.length ? { required } : {}) }
}
spec.info.version = '2.6.0'
parameters.BusinessConnection = { name: 'id', in: 'path', required: true, schema: { type: 'string', pattern: '^bizconn_[0-9a-f]{32}$' } }
schemas.BusinessOAuthSession = { type: 'object', properties: {
  sessionId: { type: 'string' }, kind: { type: 'string', enum: ['ORGANIC', 'BRAND_TCM'] },
  state: { type: 'string', enum: ['WAITING', 'PROCESSING', 'SUCCESS', 'FAILED', 'EXPIRED'] }, authorizeUrl: { type: 'string', nullable: true }
} }
schemas.BusinessActionResult = { type: 'object', required: ['state'], properties: {
  state: { type: 'string', enum: ['IN_FLIGHT', 'SUCCEEDED', 'UNKNOWN', 'DISCONNECTED'] }, result: { type: 'object', nullable: true, additionalProperties: true }
} }
const actionKey = { name: 'Idempotency-Key', in: 'header', required: true, schema: { type: 'string', pattern: '^[A-Za-z0-9._:-]{1,128}$' } }
const dynamicData = { type: 'object', nullable: true, additionalProperties: true }
const readyVideo = { type: 'object', properties: { generationTaskId: { type: 'string' }, title: { type: 'string', nullable: true }, createdAt: { type: 'string' } } }
const authResult = result(ref('schemas/BusinessOAuthSession'))
const tag = ['TikTok Business OpenAPI']
const hmac = [{ TkClientId: [], TkTimestamp: [], TkNonce: [], TkSignature: [] }]
spec.paths[`${root}/auth/sessions`] = { parameters: [signature], post: {
  operationId: 'startBusinessOAuthSession', tags: tag, security: hmac, summary: '发起账号或品牌商授权', description: `Requires tiktok-business.${manage}. The workspace must be approved.`,
  requestBody: json(object(['kind:ORGANIC/BRAND_TCM!'])), responses: { 200: authResult, default: error }
} }
spec.paths[`${root}/auth/sessions/{id}`] = { parameters: [signature, { name: 'id', in: 'path', required: true, schema: { type: 'string' } }], get: {
  operationId: 'getBusinessOAuthSession', tags: tag, security: hmac, summary: '查询授权会话结果', description: `Requires tiktok-business.${manage}.`,
  responses: { 200: authResult, default: error }
} }

for (const [method, subpath, scope, summary, fields = []] of rows) {
  const write = method === 'POST' && scope !== tr
  const keyed = write && subpath !== 'disconnect'
  const data = write ? ref('schemas/BusinessActionResult')
    : subpath === 'publish/history' ? { type: 'array', items: ref('schemas/BusinessTask') }
    : subpath === 'publish/ready-videos' ? { type: 'array', items: readyVideo } : dynamicData
  const op = {
    operationId: 'business' + subpath.split(/[-/]/).map(p => p[0].toUpperCase() + p.slice(1)).join(''),
    tags: tag, security: hmac, summary, description: `Requires tiktok-business.${scope}.`, responses: { 200: result(data), default: error }
  }
  if (method === 'GET' && fields.length) op.parameters = fields.map(f => ({ ...parse(f), in: 'query' }))
  if (method === 'POST') {
    op.requestBody = fields[0] === 'binary'
      ? { required: true, content: { 'application/octet-stream': { schema: { type: 'string', format: 'binary' } } } }
      : json(object(fields))
  }
  if (subpath === 'comments/create' || subpath === 'comments/reply') {
    op.requestBody.content['application/json'].schema.anyOf = [
      { required: ['text'], not: { anyOf: ['imageUri', 'imageWidth', 'imageHeight'].map(name => ({ required: [name] })) } },
      { required: ['imageUri', 'imageWidth', 'imageHeight'] }
    ]
  }
  if (keyed) op.parameters = [actionKey]
  spec.paths[`${connection}/${subpath}`] = { parameters: [signature, ref('parameters/BusinessConnection')], [method.toLowerCase()]: op }
}

const req = schemas.BusinessPublishRequest.properties
req.generationTaskId = { type: 'string', pattern: '^[1-9][0-9]{0,17}$' }
req.verifiedVideoUrl = { type: 'string', format: 'uri', maxLength: 2048 }
req.options = ref('schemas/BusinessPublishOptions')
schemas.BusinessPublishOptions = object(['draft:b', 'isAiGenerated:b', 'autoAddMusic:b', 'disableComment:b', 'disableDuet:b',
  'disableStitch:b', 'title', 'locationName', 'locationId:id', 'privacyLevel:PUBLIC_TO_EVERYONE/MUTUAL_FOLLOW_FRIENDS/FOLLOWER_OF_CREATOR/SELF_ONLY'])
Object.assign(schemas.BusinessPublishOptions.properties, {
  photoCoverIndex: { type: 'integer', minimum: 0, maximum: 34 }, thumbnailOffset: { type: 'integer', minimum: 0 },
  customThumbnailMediaId: { type: 'string', pattern: '^bizmedia_[0-9a-f]{32}$' },
  hashtags: { type: 'array', maxItems: 10, items: { type: 'string', maxLength: 100 } },
  title: { type: 'string', maxLength: 200 }, locationName: { type: 'string', maxLength: 200 }
})
Object.assign(schemas.BusinessPublishOptions.properties.privacyLevel, {
  description: '仅适用于图文。直接发布前请让用户明确选择 GET /connections/{id}/publish/settings 返回的可用范围。旧调用省略时仍使用 PUBLIC_TO_EVERYONE。视频不读取此字段。后台发布页要求图文明确选择，草稿页不展示作品级选择。'
})
for (const [field, media] of [['disableComment', '图文和视频'], ['disableDuet', '仅视频'], ['disableStitch', '仅视频']]) {
  schemas.BusinessPublishOptions.properties[field].description = `${media}。true 为关闭，false 为允许（仅账号支持时使用），省略表示未指定。请先查询账号限制。`
}
if (schemas.BusinessTask?.properties.state?.enum && !schemas.BusinessTask.properties.state.enum.includes('DRAFT_DELIVERED')) {
  schemas.BusinessTask.properties.state.enum.push('DRAFT_DELIVERED')
}
for (const [name, schema] of Object.entries(schemas)) {
  if (name.startsWith('Business') && schema.properties?.canPublish) schema.properties.canDraft = { type: 'boolean' }
}
const relayRoot = root.replace('/open/v1/', '/open/v2/')
schemas.BusinessRelayOAuthSession = { type: 'object', required: ['sessionId', 'kind', 'state', 'expiresAt'], properties: {
  ...schemas.BusinessOAuthSession.properties,
  authorizeUrl: { type: 'string', format: 'uri', nullable: true, description: 'Create response only. Render this URL locally as a QR code or open it in a browser.' },
  expiresAt: { type: 'string', format: 'date-time' },
  connectionId: { type: 'string', pattern: '^bizconn_[0-9a-f]{32}$', description: 'ORGANIC success only.' },
  brandConnectionId: { type: 'string', pattern: '^bizbrand_[0-9a-f]{32}$', description: 'BRAND_TCM success only.' }
} }
for (const [route, pathItem] of Object.entries(spec.paths)) {
  if (!route.startsWith(`${root}/`)) continue
  const item = JSON.parse(JSON.stringify(pathItem))
  item.parameters = (item.parameters || []).filter(p => p.$ref !== signature.$ref && p.name !== 'workspaceId')
  for (const method of ['get', 'post']) {
    const op = item[method]
    if (!op) continue
    op.operationId += 'RelayV2'
    if (op.parameters) op.parameters = op.parameters.filter(p => p.$ref !== signature.$ref && p.name !== 'workspaceId')
    op.description = (op.description || '').replace(/\s*The workspace must be approved\./, '')
    op.description = `Client-isolated relay. No TK workspace, company or operator. ${op.description}`
    if (route.includes('/auth/sessions')) {
      op.responses[200] = result(ref('schemas/BusinessRelayOAuthSession'))
    }
    if (/\/tto\/(campaigns|prerequisites)$/.test(route)) {
      op.parameters = [...(op.parameters || []), { in: 'query', name: 'brandConnectionId',
        required: route.endsWith('/campaigns'), schema: { type: 'string', pattern: '^bizbrand_[0-9a-f]{32}$' } }]
    }
  }
  spec.paths[route.replace(root, relayRoot)] = item
}
const guidePath = path.join(here, 'tiktok-business-publishing.md')
const guide = fs.readFileSync(guidePath, 'utf8').split('<!-- business-operations -->')[0].trimEnd() + '\n\n<!-- business-operations -->\n\n'
  + '| 方法 | 连接内路径 | 权限后缀 | 入参（* 必填） | 用途 |\n| --- | --- | --- | --- | --- | --- |\n'
  + rows.map(([method, p, scope, summary, fields = []]) => {
    const params = fields.map(f => f === 'binary' ? '原始 JPEG 字节*' : `\`${parse(f).name}\`${parse(f).required ? '*' : ''}`).join('、')
    return `| ${method} | \`/${p}\` | \`${scope}\` | ${params || '无'} | ${summary} |`
  }).join('\n') + '\n'

// Preserve the mixed formatting of unrelated platform paths and schemas.
function updateSection(text, label, indent, values, before) {
  const labelPrefix = `${' '.repeat(indent - 2)}${JSON.stringify(label)}: {\n`
  const start = text.indexOf(`\n${labelPrefix}`) + 1 + labelPrefix.length
  const end = text.indexOf(`\n${' '.repeat(indent - 2)}}`, start)
  if (start <= labelPrefix.length || end < 0) throw new Error(`Missing OpenAPI section: ${label}`)
  const padding = ' '.repeat(indent)
  const prior = text.slice(start, end).split('\n')
  const anchors = prior.map((line, i) => ({ line, i })).filter(({ line }) => line.startsWith(`${padding}"`))
  const untouched = new Map(anchors.map(({ line, i }, j) => {
    const key = JSON.parse(line.slice(indent, line.indexOf(':', line.indexOf('"', indent + 1))))
    const chunk = prior.slice(i, anchors[j + 1]?.i ?? prior.length).join('\n').replace(/,\s*$/, '')
    return [key, chunk]
  }))
  const output = Object.entries(values).map(([key, value]) => {
    if (untouched.has(key) && JSON.stringify(before[key]) === JSON.stringify(value)) return untouched.get(key)
    return `${padding}${JSON.stringify(key)}: ${JSON.stringify(value)}`
  }).join(',\n')
  return text.slice(0, start) + output + text.slice(end)
}
let rendered = source.replace(`"version": "${original.info.version}"`, `"version": "${spec.info.version}"`)
rendered = updateSection(rendered, 'paths', 4, spec.paths, original.paths)
rendered = updateSection(rendered, 'parameters', 6, parameters, original.components.parameters)
rendered = updateSection(rendered, 'schemas', 6, schemas, original.components.schemas)
deepStrictEqual(JSON.parse(rendered), spec)
fs.writeFileSync(specPath, rendered)
fs.writeFileSync(guidePath, guide)
execFileSync(process.execPath, [path.resolve(site, '../../scripts/build-api-docs.mjs')], { stdio: 'inherit' })
