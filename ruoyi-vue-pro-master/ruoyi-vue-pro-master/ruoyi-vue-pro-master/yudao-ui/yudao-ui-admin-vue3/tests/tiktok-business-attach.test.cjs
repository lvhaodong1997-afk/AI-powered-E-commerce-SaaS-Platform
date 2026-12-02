const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const { test } = require('node:test')

test('Business Center submits and reloads TikTok One tasks without leaving the page', () => {
  const page = readFileSync(join(__dirname, '../src/views/tk/business-publish-center/index.vue'), 'utf8')
  const api = readFileSync(join(__dirname, '../src/api/tk/businessPublishCenter/index.ts'), 'utf8')
  assert.equal(/goAttachPublish|TkVideoPublishCenter/.test(page), false)
  assert.match(page, /submitTtoPublish/)
  assert.match(page, /loadTtoHistory/)
  assert.match(api, /tto\/publish\/\$\{id\}\/status/)
})
