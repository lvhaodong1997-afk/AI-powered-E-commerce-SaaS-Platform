export interface ProjectEntry {
  openUrl: string
  qrUrl: string
  appOnly: boolean
  campaignId?: string
  partnerCampaignId?: string
}

const shortHosts = new Set(['vm.tiktok.com', 'vt.tiktok.com'])
const detailHost = 'inapp.tiktokv.com'
const detailPath = '/creative/creatormarketplace/workflow/campaign-detail'
const appPrefix = 'snssdk1180://webview/?url='
const detailKeys = new Set(['campaignID', 'partnerCampaignID', 'aioScene', 'aioCode', 'aioChannel', 'customChannelID'])
const appFlags = new Set(['use_spark', 'disable_ttnet_proxy', 'should_full_screen'])

function hasUnexpectedParams(params: URLSearchParams, accepts: (key: string, value: string) => boolean) {
  return Array.from(params).some(([key, value]) => params.getAll(key).length !== 1 || !accepts(key, value))
}

export function parseProjectEntry(input: string): ProjectEntry | null {
  const text = input.trim()
  if (!text || text.length > 2048 || /[\u0000-\u0020\u007f\\]/.test(text)) return null
  try {
    const url = new URL(text)
    if (url.username || url.password || url.port || text.includes('#')) return null

    if (url.protocol === 'https:' && !url.search && (
      ((url.hostname === 'www.tiktok.com' || url.hostname === 'tiktok.com') && /^\/t\/[\w-]+\/?$/.test(url.pathname)) ||
      (shortHosts.has(url.hostname) && /^\/[\w-]+\/?$/.test(url.pathname))
    )) return { openUrl: url.href, qrUrl: url.href, appOnly: false }

    const app = url.protocol === 'snssdk1180:'
    if (app && (url.hostname !== 'webview' || url.pathname !== '/' ||
        hasUnexpectedParams(url.searchParams, (key, value) => key === 'url' || (appFlags.has(key) && /^[01]$/.test(value))))) return null
    const detail = app ? new URL(url.searchParams.get('url') || '') : url
    if (detail.protocol !== 'https:' || detail.hostname !== detailHost || detail.pathname !== detailPath ||
        detail.username || detail.password || detail.port || detail.href.includes('#') ||
        hasUnexpectedParams(detail.searchParams, (key, value) => detailKeys.has(key) && /^[\w:-]{1,160}$/.test(value))) return null
    const campaignId = detail.searchParams.get('campaignID')
    const partnerCampaignId = detail.searchParams.get('partnerCampaignID') || undefined
    if (!campaignId || !/^\d{1,32}$/.test(campaignId) || (partnerCampaignId && !/^\d{1,32}$/.test(partnerCampaignId))) return null
    const appUrl = app ? url.href : appPrefix + encodeURIComponent(detail.href)
    return { openUrl: appUrl, qrUrl: appUrl, appOnly: true, campaignId, partnerCampaignId }
  } catch {
    return null
  }
}
