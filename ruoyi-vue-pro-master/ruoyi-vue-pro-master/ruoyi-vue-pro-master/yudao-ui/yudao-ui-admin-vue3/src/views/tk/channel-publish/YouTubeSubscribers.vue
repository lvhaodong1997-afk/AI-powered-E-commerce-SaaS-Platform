<template>
  <section class="yt-subs" :aria-label="video ? '视频订阅变化' : '频道统计'">
    <div class="sync-row">
      <strong>{{ video ? '观看页订阅变化' : '频道统计' }}</strong>
      <span v-if="data?.syncedAt">同步于 {{ stamp(data.syncedAt) }}</span>
      <span v-if="busy || data?.state === 'SYNCING'" role="status">同步中</span>
      <span v-else-if="data?.throttled" role="status">已显示最近结果</span>
      <el-tooltip content="刷新订阅数据">
        <el-button link :loading="busy" aria-label="刷新订阅数据" @click="load(true)"><Icon icon="ep:refresh" :size="16" /></el-button>
      </el-tooltip>
    </div>
    <dl v-if="totals" class="totals">
      <div><dt>订阅人数 <el-tooltip content="YouTube 向下取整，最多保留三位有效数字"><Icon icon="ep:info-filled" /></el-tooltip></dt>
        <dd>{{ totals.hidden ? '已隐藏' : count(totals.subscriberCount) }}</dd></div>
      <div><dt>累计播放</dt><dd>{{ count(totals.viewCount) }}</dd></div>
      <div><dt>公开视频</dt><dd>{{ count(totals.videoCount) }}</dd></div>
    </dl>
    <div v-if="message" class="notice" role="status">
      {{ message }}
      <el-button v-if="status === 'AUTH_REQUIRED' && canAuthorize && data?.accountId" link type="primary" :loading="authorizing"
        @click="emit('authorize', data.accountId)">授权读取分析数据</el-button>
    </div>
    <template v-if="status === 'OK' && days.length">
      <div class="range-row">
        <el-radio-group v-model="period" size="small" aria-label="统计范围">
          <el-radio-button :value="1">昨日</el-radio-button>
          <el-radio-button :value="7">近 7 天</el-radio-button>
          <el-radio-button :value="30">近 30 天</el-radio-button>
        </el-radio-group>
        <el-button v-if="!video && period !== 1" link type="primary" :aria-expanded="expanded" @click="expanded = !expanded">
          {{ expanded ? '收起趋势' : '涨粉趋势' }}<Icon :icon="expanded ? 'ep:arrow-up' : 'ep:arrow-down'" />
        </el-button>
      </div>
      <div class="coverage">{{ range }} · 太平洋时间 <span v-if="missing">{{ valid.length ? `已统计 ${valid.length} 天，` : '' }}{{ missing }} 天待更新</span></div>
      <dl class="changes">
        <div><dt>新增订阅</dt><dd>{{ count(summary?.gained) }}</dd></div>
        <div><dt>取消订阅</dt><dd>{{ count(summary?.lost) }}</dd></div>
        <div><dt>净增订阅</dt><dd :class="summary && (summary.net > 0 ? 'gain' : summary.net < 0 ? 'loss' : '')">{{ signed(summary?.net) }}</dd></div>
      </dl>
      <template v-if="(expanded || video) && period !== 1">
        <div v-if="valid.length" ref="chartEl" class="chart" role="img" aria-label="每日新增和取消订阅趋势" />
        <details>
          <summary>每日明细</summary>
          <div class="daily"><table><thead><tr><th>日期</th><th>新增</th><th>取消</th><th>净增</th></tr></thead>
            <tbody><tr v-for="row in [...visibleDays].reverse()" :key="row.day"><td>{{ row.day }}</td>
              <template v-if="hasData(row)"><td>{{ count(row.gained) }}</td><td>{{ count(row.lost) }}</td><td>{{ signed(row.gained - row.lost) }}</td></template>
              <td v-else colspan="3">待更新</td>
            </tr></tbody>
          </table></div>
        </details>
      </template>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import echarts from '@/plugins/echarts'
import { youtubeSubscribers, type SubscriberDay, type SubscriberSnapshot } from '@/api/tk/channelPublish'

const props = defineProps<{ id: string; video?: boolean; canAuthorize: boolean; authorizing: boolean }>()
const emit = defineEmits<{ authorize: [accountId: string] }>()
const data = ref<SubscriberSnapshot>()
const period = ref(7), expanded = ref(false), busy = ref(false)
const totals = computed(() => data.value?.totals)
const status = computed(() => data.value?.state === 'OK' ? data.value.report?.state : data.value?.state)
const labels: Record<string, string> = {
  AUTH_REQUIRED: '涨粉趋势需要 YouTube Analytics 只读权限。', EMPTY: '所选频道或视频近 30 天暂无订阅报表。',
  REAUTH_REQUIRED: '频道授权不可用，请重新绑定。', NOT_PERMITTED: 'YouTube 暂未允许读取此项数据。',
  UNAVAILABLE: '统计数据暂不可用，请稍后刷新。'
}
const message = computed(() => labels[status.value || ''])
const days = computed(() => data.value?.report?.days || [])
const visibleDays = computed(() => days.value.slice(-period.value))
function hasData(d: SubscriberDay): d is Required<SubscriberDay> {
  return typeof d.gained === 'number' && typeof d.lost === 'number'
}
const valid = computed(() => visibleDays.value.filter(hasData))
const missing = computed(() => visibleDays.value.length - valid.value.length)
const range = computed(() => {
  const list = visibleDays.value
  return list.length > 1 ? `${list[0].day} 至 ${list[list.length - 1].day}` : list[0]?.day
})
const summary = computed(() => {
  if (!valid.value.length) return null
  const gained = valid.value.reduce((sum, d) => sum + d.gained, 0)
  const lost = valid.value.reduce((sum, d) => sum + d.lost, 0)
  return { gained, lost, net: gained - lost }
})
const stamp = (iso: string) => new Date(iso).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false })
const count = (n?: number | string) => n == null ? '暂无' : String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
const signed = (n?: number) => (n && n > 0 ? '+' : '') + count(n)
let stopped = false, timer: number | undefined
async function load(refresh = false, retry = 0) {
  if (busy.value || stopped) return
  window.clearTimeout(timer)
  busy.value = true
  try {
    const result = await youtubeSubscribers(props.id, props.video).read(refresh)
    if (stopped) return
    data.value = result
    if (result.state === 'SYNCING') {
      if (retry >= 30) data.value = { state: 'UNAVAILABLE' }
      else timer = window.setTimeout(() => load(false, retry + 1), 5000)
    }
  } catch { data.value = { state: 'UNAVAILABLE' } }
  finally { busy.value = false }
}
onMounted(() => load())
onBeforeUnmount(() => { stopped = true; window.clearTimeout(timer) })

const chartEl = ref<HTMLElement>()
watch([chartEl, visibleDays], ([el, rows], _, cleanup) => {
  if (!el) return
  const chart = echarts.init(el)
  const resize = new ResizeObserver(() => chart.resize())
  resize.observe(el)
  cleanup(() => { resize.disconnect(); chart.dispose() })
  chart.setOption({
    color: ['#15856c', '#d45d52'], tooltip: { trigger: 'axis', confine: true },
    legend: { bottom: 0, textStyle: { color: '#84909f' } }, grid: { top: 16, bottom: 48, left: 6, right: 12, containLabel: true },
    xAxis: { type: 'category', data: rows.map(d => d.day.slice(5)), axisLabel: { hideOverlap: true } },
    yAxis: { type: 'value', minInterval: 1 },
    series: [ { type: 'line', name: '新增订阅', data: rows.map(d => d.gained ?? null) },
      { type: 'line', name: '取消订阅', data: rows.map(d => d.lost ?? null) } ]
  })
}, { flush: 'post' })
</script>

<style scoped>
.yt-subs { margin: 0 0 20px; padding: 12px 0; border-block: 1px solid var(--el-border-color-light); line-height: 1.5; font-size: 13px; }
.sync-row, .range-row, .notice { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 10px; }
.sync-row strong { font-size: 14px; margin-right: auto; }
.sync-row span, dt, .coverage, .notice { color: var(--el-text-color-regular); }
.sync-row span, .coverage { font-size: 12px; }
.coverage span { display: inline-block; color: var(--el-color-warning-dark-2); }
dl { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; margin: 12px 0 0; }
dt { display: flex; align-items: center; gap: 4px; }
dd { font-size: 16px; font-variant-numeric: tabular-nums; font-weight: 600; margin: 2px 0 0; overflow-wrap: anywhere; }
.totals dd { font-size: 19px; }
.gain { color: #15856c; }
.loss { color: #d45d52; }
.range-row { justify-content: space-between; margin: 14px 0 6px; }
.notice, details { margin-top: 12px; }
.chart { height: 208px; margin-top: 8px; }
summary { cursor: pointer; color: var(--el-color-primary); }
.daily { max-height: 240px; overflow: auto; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { text-align: right; padding: 6px 2px; border-bottom: 1px solid var(--el-border-color-light); }
th:first-child, td:first-child { text-align: left; }
@media (max-width: 520px) {
  .totals dd, dd { font-size: 14px; }
  .totals, .changes { gap: 8px; font-size: 12px; grid-template-columns: 1fr 1.25fr 0.8fr; }
  dl > div { min-width: 0; }
}
</style>
