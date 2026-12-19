const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const test = require('node:test')

const readSrc = (...path) => readFileSync(join(__dirname, '..', 'src', ...path), 'utf8')

test('open API admin can grant and preserve existing Facebook and Instagram scopes', () => {
  const view = readSrc('views', 'tk', 'open-api', 'index.vue')
  const known = view.match(/const KNOWN_PERMISSIONS = \[([^\]]+)\]/)[1]
  const zh = readSrc('locales', 'tk', 'zh-CN.ts')
  const en = readSrc('locales', 'tk', 'en.ts')
  for (const platform of ['facebook', 'instagram']) {
    for (const action of ['Auth', 'Publish']) {
      const scope = `${platform}.${action.toLowerCase()}`
      const label = `openApi.permission.${platform}${action}`
      assert.ok(view.includes(`<el-checkbox label="${scope}">{{ tt('${label}') }}`))
      assert.ok(known.includes(`'${scope}'`))
      assert.ok(view.includes(`'${scope}': tt('${label}')`))
      assert.ok(zh.includes(`'${label}':`))
      assert.ok(en.includes(`'${label}':`))
    }
  }
  assert.match(view, /permissions: permissionList\(client\.permissions\)/)
  assert.match(view, /clientForm\.permissions = \[\.\.\.value, \.\.\.unknownPermissions\.value\]/)
  assert.match(view, /permissions: \['auth', 'media', 'publish'\]/)
})
