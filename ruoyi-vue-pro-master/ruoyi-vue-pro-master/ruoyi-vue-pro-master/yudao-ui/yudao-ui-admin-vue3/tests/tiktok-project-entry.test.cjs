const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const { test } = require('node:test')

const source = join(__dirname, '../src/views/tk/business-publish-center')
const detail = 'https://inapp.tiktokv.com/creative/creatormarketplace/workflow/campaign-detail?aioScene=ShortDrama&campaignID=7712041452847529997&partnerCampaignID=7712051078573752328'
const deep = 'snssdk1180://webview/?url=' + encodeURIComponent(detail) + '&use_spark=1'

test('project entry sits directly after TikTok One and never submits a campaign mutation', () => {
  const page = readFileSync(join(source, 'index.vue'), 'utf8')
  assert.match(page, /<\/el-tab-pane>\s*<el-tab-pane[^>]*name="project-entry"/)
  const panel = readFileSync(join(source, 'components/TiktokProjectEntry.vue'), 'utf8')
  assert.match(panel, /noopener noreferrer/)
  assert.match(panel, /<Qrcode/)
  assert.doesNotMatch(panel, /joinCampaign|linkCampaignVideo|officialInviteLink|<iframe/i)
})

test('accepts a TikTok share link and preserves the app project route and metadata', async () => {
  const { parseProjectEntry } = await import('../src/views/tk/business-publish-center/components/projectEntry.ts')
  const short = 'https://www.tiktok.com/t/test-project/'
  assert.deepEqual(parseProjectEntry(short), { openUrl: short, qrUrl: short, appOnly: false })
  assert.equal(parseProjectEntry(deep).campaignId, '7712041452847529997')
  assert.equal(parseProjectEntry(deep).partnerCampaignId, '7712051078573752328')
  assert.equal(parseProjectEntry(deep).openUrl, deep)
  assert.equal(parseProjectEntry(deep).appOnly, true)
  assert.equal(parseProjectEntry(detail).qrUrl, 'snssdk1180://webview/?url=' + encodeURIComponent(detail))
})

test('rejects unsupported URLs, origins and redirect parameters', async () => {
  const { parseProjectEntry } = await import('../src/views/tk/business-publish-center/components/projectEntry.ts')
  for (const input of [
    'https://www.tiktok.com.evil.test/t/code/', 'https://user@www.tiktok.com/t/code/',
    'http://www.tiktok.com/t/code/', 'https://www.tiktok.com:444/t/code/',
    'javascript:alert(1)', 'https://www.tiktok.com/@name/video/1',
    'https://www.tiktok.com/t/code/?redirect=https://evil.test/',
    'snssdk1180://webview/?url=' + encodeURIComponent('https://evil.test/campaign-detail'),
    deep + '&url=' + encodeURIComponent('https://evil.test/'),
    deep + '&redirect_url=' + encodeURIComponent('https://evil.test/'),
    deep.replace('7712041452847529997', 'not-an-id'),
    deep.replace('use_spark=1', 'use_spark=other')
  ]) assert.equal(parseProjectEntry(input), null, input)
})
