import assert from 'node:assert/strict'
import { createHash, createHmac, webcrypto } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'

const read = (path) => readFileSync(new URL(path, import.meta.url), 'utf8')
const platformSpec = JSON.parse(read('../tk-platform-openapi.json'))
const partnerSpec = JSON.parse(read('../social-publishing.openapi.json'))
const collection = JSON.parse(read('../social-publishing.postman_collection.json'))
const prefix = '/admin-api/tk/open/v1/'
const hmac = { TkClientId: [], TkTimestamp: [], TkNonce: [], TkSignature: [] }

test('partner OpenAPI keeps only the approved platform routes and resolvable refs', () => {
  for (const [path, item] of Object.entries(platformSpec.paths)) {
    if (/^\/admin-api\/tk\/open\/v1\/(youtube|facebook|instagram|\{platform\})\//.test(path)) {
      assert.deepEqual(partnerSpec.paths[path], item)
    } else assert.equal(partnerSpec.paths[path], undefined)
  }
  const visit = (value) => {
    if (!value || typeof value !== 'object') return
    if (value.$ref?.startsWith('#/')) {
      assert.ok(value.$ref.substring(2).split('/').reduce((node, name) => node?.[name], partnerSpec), value.$ref)
    }
    Object.values(value).forEach(visit)
  }
  visit(partnerSpec)
  assert.deepEqual(Object.keys(partnerSpec.components.securitySchemes).sort(), Object.keys(hmac).sort())
})

test('YouTube insights declare the controller filters, signed scope, and actual response states', () => {
  const paths = partnerSpec.paths
  const root = prefix + 'youtube/publish/tasks/{taskId}'
  for (const suffix of ['video', 'report', 'comments']) {
    const { get, parameters, post } = paths[`${root}/${suffix}`]
    assert.equal(post, undefined)
    assert.deepEqual(get.security, [hmac])
    assert.equal(get['x-required-permission'], 'youtube.publish')
    assert.ok(parameters.some(({ $ref }) => $ref.endsWith('/YouTubeInsightWorkspace')))
  }
  const [kind, days] = paths[`${root}/report`].get.parameters
  assert.equal(kind.required, true)
  assert.deepEqual(days.schema, {type:'integer', enum:[7, 28, 90], default:28})
  assert.match(JSON.stringify(paths[`${root}/comments`].get), /COMMENTS_DISABLED/)
})

const defaults = {
  baseUrl: 'https://example.test', workspaceId: '12345678-1234-1234-1234-1234567890ab',
  clientId: 'fixture', clientSecret: 'fixture-secret', platform: 'youtube',
  connectionId: 'ytconn_example', mediaId: 'media_example', taskId: 'yttask_example', idempotencyKey: 'logical-task'
}

test('subscriber operations match signed Postman paths and keep writes opt-in', async () => {
  for (const name of ['11a', '11b', '11c', '11d']) {
    const sent = await simulate(name)
    const path = sent.url.pathname.replace('ytconn_example', '{connectionId}').replace('yttask_example', '{taskId}')
    const op = partnerSpec.paths[path][sent.method.toLowerCase()]
    assert.equal(op['x-required-permission'], name === '11d' ? 'youtube.publish' : 'youtube.auth')
    assert.deepEqual(op.security, [hmac])
    if (sent.method === 'POST') assert.equal(sent.skipped, true)
    else verifySignature(sent)
  }
})
const nativeRequire = createRequire(import.meta.url)
const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor
const script = new AsyncFunction('pm', 'crypto', 'require', 'console',
  collection.event.find(({ listen }) => listen === 'prerequest').script.exec.join('\n'))

async function simulate(name, variables = {}, overrideUrl) {
  const item = collection.item.find(({ name: itemName }) => itemName.startsWith(name))
  const environment = { ...defaults, ...variables }
  const { method, body, url } = item.request
  const headers = {}
  let skipped = false
  const resolve = (value) => value.replace(/{{(\w+)}}/g, (original, key) => environment[key] ?? original)
  await script({
    request: { method, body, url: overrideUrl || url, headers: { upsert: ({ key, value }) => { headers[key] = value } } },
    info: { requestName: item.name },
    variables: { get: (key) => environment[key], replaceIn: resolve },
    environment: { get: (key) => environment[key], unset: (key) => { delete environment[key] } },
    execution: { skipRequest: () => { skipped = true } }
  }, webcrypto, (library) => library === 'uuid' ? { v4: () => 'fixture-nonce' } : nativeRequire(library), { warn() {} })
  return { skipped, environment, headers, method, raw: body ? resolve(body.raw) : '', url: new URL(resolve(overrideUrl || url)) }
}

function verifySignature({ headers, method, raw, url }) {
  const digest = createHash('sha256').update(raw).digest('hex')
  const canonical = [method, url.pathname + url.search, headers['X-TK-Timestamp'], 'fixture-nonce', digest].join('\n')
  assert.equal(headers['X-TK-Client-Id'], defaults.clientId)
  assert.equal(headers['X-TK-Signature'], createHmac('sha256', defaults.clientSecret).update(canonical).digest('base64'))
}

test('Postman signs the sent query and exact JSON bytes, with single-request write opt-in', async () => {
  const report = await simulate('10b')
  assert.equal(report.skipped, false)
  verifySignature(report)
  const blocked = await simulate('08a')
  assert.equal(blocked.skipped, true)
  assert.deepEqual(blocked.headers, {})
  const allowed = await simulate('08a', { allowRequest: '08a YouTube 发布私密视频' })
  assert.equal(allowed.skipped, false)
  assert.equal(allowed.environment.allowRequest, undefined)
  assert.equal(JSON.parse(allowed.raw).privacyStatus, 'private')
  verifySignature(allowed)
})

test('Postman does not sign other origins, duplicate workspaces, or the wrong platform', async () => {
  const wrongOrigin = await simulate('04', {}, 'https://wrong.example/admin-api/tk/open/v1/youtube/connections?workspaceId={{workspaceId}}')
  const duplicateWorkspace = await simulate('04', {}, 'https://example.test/admin-api/tk/open/v1/youtube/connections?workspaceId={{workspaceId}}&workspaceId={{workspaceId}}')
  for (const result of [wrongOrigin, duplicateWorkspace, await simulate('10b', { platform: 'facebook' }),
    await simulate('06b', { uploadId: 'example', allowRequest: '06b Meta 完成上传' })]) {
    assert.equal(result.skipped, true)
    assert.deepEqual(result.headers, {})
  }
})
