const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const { test } = require('node:test')
const ts = require('typescript')

const page = readFileSync(join(__dirname, '../src/views/tk/business-publish-center/index.vue'), 'utf8')
const helpers = page.slice(page.indexOf('const ENVELOPE_KEYS'), page.indexOf('function accountLabel'))
const { outputText } = ts.transpileModule(helpers, { compilerOptions: { target: ts.ScriptTarget.ES2022 } })
const { presentOfficial, formatOfficialStatus, centerPostOptions, centerPostPayload } = new Function(
  `${outputText}\nreturn { presentOfficial, formatOfficialStatus, centerPostOptions, centerPostPayload }`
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

test('only offers known account privacy levels and blocks unverified interactions', () => {
  const options = centerPostOptions({ data: {
    privacy_level_options: 'PUBLIC_TO_EVERYONE; SELF_ONLY; UNKNOWN', comment_disabled: false, duet_disabled: true
  } })
  assert.deepEqual(options.privacyLevels, ['PUBLIC_TO_EVERYONE', 'SELF_ONLY'])
  assert.equal(options.comment, true)
  assert.equal(options.duet, false)
  assert.equal(options.stitch, false)
})

test('only sends post-level controls appropriate for the publish mode', () => {
  const choices = { privacyLevel: 'SELF_ONLY', comment: true, duet: true, stitch: false }
  const policies = { comment: true, duet: false, stitch: true, privacyLevels: ['SELF_ONLY'] }
  assert.deepEqual(centerPostPayload('PHOTO', false, choices, policies), {
    validatePostSettings: true, privacyLevel: 'SELF_ONLY', disableComment: false
  })
  assert.deepEqual(centerPostPayload('VIDEO', false, choices, policies), {
    validatePostSettings: true, disableComment: false, disableDuet: true, disableStitch: true
  })
  assert.deepEqual(centerPostPayload('PHOTO', true, choices, policies), {})
})
