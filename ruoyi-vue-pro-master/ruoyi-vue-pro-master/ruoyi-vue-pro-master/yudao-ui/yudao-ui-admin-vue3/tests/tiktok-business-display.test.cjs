const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const { test } = require('node:test')
const ts = require('typescript')

const page = readFileSync(join(__dirname, '../src/views/tk/business-publish-center/index.vue'), 'utf8')
const helpers = page.slice(page.indexOf('const ENVELOPE_KEYS'), page.indexOf('function accountLabel'))
const { outputText } = ts.transpileModule(helpers, { compilerOptions: { target: ts.ScriptTarget.ES2022 } })
const { presentOfficial, formatOfficialStatus } = new Function(
  `${outputText}\nreturn { presentOfficial, formatOfficialStatus }`
)()

test('shows available privacy options in Chinese for array and delimited responses', () => {
  for (const options of [
    ['PUBLIC_TO_EVERYONE', 'MUTUAL_FOLLOW_FRIENDS', 'SELF_ONLY'],
    'PUBLIC_TO_EVERYONE; MUTUAL_FOLLOW_FRIENDS; SELF_ONLY'
  ]) {
    const view = presentOfficial({ data: { privacy_level_options: options } }, { settings: true })
    assert.deepEqual(view.rows, [{ label: '可选可见范围', text: '所有人、互关好友、仅自己' }])
  }
})

test('shows TikTok publish completion in Chinese', () => {
  assert.equal(formatOfficialStatus('PUBLISH_COMPLETE'), '发布完成')
  assert.equal(formatOfficialStatus('FUTURE_STATUS'), 'FUTURE_STATUS')
})

test('shows granted scopes as permissions instead of raw identifiers', () => {
  const view = presentOfficial({ data: { scopes: ['video.publish', 'video.upload'] } })
  assert.deepEqual(view.rows, [{ label: '权限范围', text: '直接发布、上传到草稿' }])
})
