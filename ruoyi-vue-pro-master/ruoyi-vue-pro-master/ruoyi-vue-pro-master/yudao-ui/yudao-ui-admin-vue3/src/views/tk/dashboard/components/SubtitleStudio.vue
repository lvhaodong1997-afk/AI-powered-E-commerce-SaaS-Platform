<template>
  <section class="studio" :class="{ english }">
    <el-segmented class="modes" :model-value="settings.subtitleMode" :options="modes"
      :aria-label="t('生成模式', 'Template mode')" @change="changeMode" />
    <div class="section-title">
      <strong>{{ random ? t(`已选 ${settings.subtitlePool.length} 款`, `${settings.subtitlePool.length} selected`) : t('字幕模板', 'Style') }}</strong>
      <button type="button" class="more" @click="open = true">
        {{ t('全部模板', 'All styles') }} ({{ catalog.length }}) <Icon icon="ep:arrow-right" />
      </button>
    </div>
    <div class="tiles">
      <button v-for="p in quick" :key="p.id" type="button" class="tile" :aria-pressed="selected(p.id)"
        :title="label(p)" @click="choose(p.id)">
        <span class="swatch"><span :style="theme(p)">{{ t('今日', 'New') }} <b :style="{ color: p.accent }">{{ t('精选', 'look') }}</b></span></span>
        <span class="name">{{ label(p) }}</span>
        <Icon v-if="selected(p.id)" class="tick" icon="ep:check" />
      </button>
    </div>
    <el-dialog v-model="open" append-to-body destroy-on-close width="min(720px, 94vw)" top="7vh"
      :title="random ? t(`随机组合 · 已选 ${settings.subtitlePool.length} 款`, `Shuffle · ${settings.subtitlePool.length} selected`) : t('字幕模板', 'Caption styles')">
      <div class="catalog">
        <div class="filters">
          <button v-for="g in groups" :key="g[0]" type="button" :aria-pressed="filter === g[0]" @click="filter = g[0]">{{ t(g[1], g[2]) }}</button>
          <button v-if="random" type="button" @click="pickAll">{{ t('全选', 'Select all') }}</button>
          <button v-if="random" type="button" @click="update({ subtitlePool: [current.id] })">{{ t('仅保留当前', 'Keep current') }}</button>
        </div>
        <div class="tiles full">
          <button v-for="p in visible" :key="p.id" type="button" class="tile" :aria-pressed="selected(p.id)" @click="choose(p.id)">
            <span class="swatch"><span :style="theme(p)">{{ t('今日', 'New') }} <b :style="{ color: p.accent }">{{ t('精选', 'look') }}</b></span></span>
            <span class="name">{{ label(p) }}</span>
            <Icon v-if="selected(p.id)" class="tick" icon="ep:check" />
          </button>
        </div>
      </div>
      <template v-if="random" #footer><el-button type="primary" @click="open = false">{{ t('完成', 'Done') }}</el-button></template>
    </el-dialog>
    <div class="fields">
      <div><strong>{{ t('字幕动效', 'Motion') }}</strong>
        <el-select :model-value="settings.subtitleEffect" :aria-label="t('字幕动效', 'Motion')" @change="value => update({ subtitleEffect: value })">
          <el-option v-for="option in effects" :key="option[0]" :value="option[0]" :label="t(option[1],option[2])" />
        </el-select>
      </div>
      <div><strong>{{ t('字幕位置', 'Position') }}</strong>
        <el-select :model-value="settings.subtitlePositionMode" :aria-label="t('字幕位置', 'Position')" @change="value => update({ subtitlePositionMode: value })">
          <el-option v-for="position in positions" :key="position.value" :label="label(position)" :value="position.value" />
        </el-select>
      </div>
    </div>
    <div class="size"><strong>{{ t('字号', 'Size') }}</strong>
      <el-segmented :model-value="settings.subtitleFontSize" :aria-label="t('字幕字号', 'Font size')" :options="sizeOptions" @change="value => update({ subtitleFontSize: value })" />
    </div>
    <div class="section-title">
      <strong>{{ t('关键词高亮', 'Highlight keywords') }}</strong>
      <el-switch :model-value="settings.subtitleKeywordEnabled" :aria-label="t('关键词高亮', 'Highlight keywords')" @change="value => update({ subtitleKeywordEnabled: Boolean(value) })" />
    </div>
    <el-input v-if="settings.subtitleKeywordEnabled" :model-value="settings.subtitleKeywords" clearable
      :placeholder="t('添加关键词，用逗号分隔', 'Keywords, separated by commas')" @input="value => update({ subtitleKeywords: value })" />
    <div class="section-title">
      <strong>{{ t('动态预览', 'Preview') }} · {{ label(current) }}</strong>
      <span class="meta">{{ script.trim() ? `${page + 1} / ${samples.length}` : t('示例文案', 'Sample') }}</span>
    </div>
    <div ref="screen" class="subtitle-preview-screen" :class="{ paused: !playing }">
      <video v-if="video && !videoFailed" ref="media" :src="video" :poster="cover" muted loop playsinline preload="metadata" @error="videoFailed = true" />
      <img v-else-if="cover && !imageFailed" :src="cover" alt="" @error="imageFailed = true" />
      <div :key="`${page}-${effect}-${current.id}-${cycle}`" ref="caption" class="subtitle-preview-caption" :class="`fx-${effect}`"
        :style="{ ...theme(current), top: top + '%', fontSize: fontSize || subtitlePreviewFontSize(settings.subtitleFontSize), '--accent': current.accent, '--active': current.active }">
        <span v-for="(line, i) in lines" :key="i" class="subtitle-preview-line"><span v-for="w in line" :key="w.tokenIndex"
          :class="{ keyword: (settings.subtitleKeywordEnabled && w.keyword) || (effect === 'price' && w.price), price: w.price }"
          :style="{ '--delay': `${w.tokenIndex * 2400 / tokens.length}ms` }">{{ w.text }}</span></span>
      </div>
      <div class="transport">
        <button type="button" :title="t('上一句','Previous')" :disabled="samples.length < 2" @click="advance(-1)"><Icon icon="ep:arrow-left" /></button>
        <button type="button" :title="playing ? t('暂停','Pause') : t('播放','Play')" @click="playing = !playing"><Icon :icon="playing ? 'ep:video-pause' : 'ep:video-play'" /></button>
        <button type="button" :title="t('下一句','Next')" :disabled="samples.length < 2" @click="advance(1)"><Icon icon="ep:arrow-right" /></button>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, onMounted, onBeforeUnmount, watch, nextTick } from 'vue'
import { captionSamples, measureSubtitlePreview, recommendedStyle, subtitlePreviewFontSize } from '../subtitlePreview.mjs'
import catalog from '../../../../../../../yudao-module-tk/src/main/resources/subtitle/templates.json'

type Preset = typeof catalog[number]
interface Settings {
  subtitleMode: string
  subtitlePool: string[]
  subtitleStyle: string
  subtitleEffect: string
  subtitleFontSize: string
  subtitlePositionMode: string
  subtitleKeywordEnabled: boolean
  subtitleKeywords: string
}
const props = defineProps<{
  settings: Settings; english: boolean; script: string; cover?: string; video?: string
  positions: Array<{ value: string; zh: string; en: string }>; sizes: Array<{ value: string; label: string }>
}>()
const emit = defineEmits<{ change: [value: Partial<Settings>] }>()
const update = (value: Partial<Settings>) => emit('change', value)
const t = (zh: string, en: string) => props.english ? en : zh
const label = (p: {zh: string; en: string}) => t(p.zh, p.en)
const sizeOptions = computed(() => props.sizes.map((size, i) => ({ ...size, label: t(size.label, ['S','M','L','XL'][i]) })))
const modes = computed(() => [
  { value: 'smart', label: t('智能推荐', 'Smart') },
  { value: 'fixed', label: t('固定模板', 'Fixed') },
  { value: 'random', label: t('随机组合', 'Shuffle') }
])
const groups = [['all','全部','All'],['classic','经典','Classic'],['social','热门','Social'],['shop','带货','Commerce'],['brand','质感','Brand'],['story','口播','Story'],['guide','教程','Guides']]
const effects = [['template','跟随模板','Preset'],['sweep','逐词变色','Word sweep'],['pop','当前词放大','Word zoom'],['reveal','逐词弹出','Word pop'],['fade','逐句淡入','Fade'],['bounce','关键词弹跳','Bounce'],['marker','重点词色块','Marker'],['price','价格放大','Price zoom'],['type','打字机','Typewriter'],['still','静态字幕','Static']]
const filter = ref('all')
const open = ref(false)
const random = computed(() => props.settings.subtitleMode === 'random')
const current = computed(() => {
  const s = props.settings
  const id = s.subtitleMode === 'smart' ? recommendedStyle(props.script) : random.value && !s.subtitlePool.includes(s.subtitleStyle) ? s.subtitlePool[0] : s.subtitleStyle
  return catalog.find(p => p.id === id) || catalog[0]
})
const visible = computed(() => catalog.filter(p => filter.value === 'all' || p.group === filter.value))
const quick = computed(() => {
  const ids = ['classic_white', 'yellow_keyword', 'tiktok_large', 'price_flash', 'clean_product', 'brand_minimal']
  if (!ids.includes(current.value.id)) ids[5] = current.value.id
  return ids.map(id => catalog.find(p => p.id === id)!)
})
const selected = (id: string) => random.value ? props.settings.subtitlePool.includes(id) : current.value.id === id
function changeMode(mode: string) {
  const pool = props.settings.subtitlePool
  update({ subtitleMode: mode, subtitleStyle: current.value.id,
    subtitlePool: mode === 'random' && !pool.includes(current.value.id) ? [current.value.id, ...pool] : pool })
}
function choose(id: string) {
  if (!random.value) {
    update({ subtitleMode: 'fixed', subtitleStyle: id })
    open.value = false
    return
  }
  const pool = props.settings.subtitlePool
  const next = pool.includes(id) ? pool.filter(p => p !== id) : [...pool, id]
  if (next.length) update({ subtitlePool: next, subtitleStyle: next.includes(id) ? id : next[0] })
}
function pickAll() { update({ subtitlePool: catalog.map(p => p.id) }) }
function theme(p: Preset) {
  return {
    fontFamily: p.serif ? '"Noto Serif CJK SC", SimSun, serif' : '"Noto Sans CJK SC", "Microsoft YaHei", sans-serif',
    fontWeight: p.light ? 400 : 700, fontStyle: p.italic ? 'italic' : 'normal', color: p.ink,
    background: p.box ? p.edge + (p.translucent ? '99' : '') : 'transparent',
    textShadow: p.box ? 'none' : `0 1px ${p.shadow || 0}px ${p.edge}, 1px 0 ${p.edge}, -1px 0 ${p.edge}, 0 -1px ${p.edge}`
  }
}
const effect = computed(() => props.settings.subtitleEffect === 'template' ? current.value.effect : props.settings.subtitleEffect)
const samples = computed(() => captionSamples(props.script, props.settings.subtitleKeywords, current.value.group, props.english, effect.value))
const page = ref(0), cycle = ref(0)
const tokens = computed(() => samples.value[page.value] || samples.value[0])
const top = computed(() => {
  const mode = props.settings.subtitlePositionMode
  if (mode === 'fixed_middle') return 49
  if (mode === 'alternate') return cycle.value % 2 ? 24 : 55
  if (mode === 'sentence_rotate') return [24,36,46,55][cycle.value % 4]
  if (mode === 'random_safe') return [46,24,55,36][cycle.value % 4]
  return 55
})
const screen = ref<HTMLElement>(), caption = ref<HTMLElement>(), media = ref<HTMLVideoElement>()
const playing = ref(!window.matchMedia('(prefers-reduced-motion: reduce)').matches)
const videoFailed = ref(false), imageFailed = ref(false)
const fontSize = ref('')
type Word = { text: string; keyword: boolean; price: boolean; tokenIndex: number }
const lines = ref<Word[][]>([])
let frame = 0, revision = 0, timer: number | undefined, observer: ResizeObserver | undefined
function measure() {
  const run = ++revision
  cancelAnimationFrame(frame)
  frame = requestAnimationFrame(async () => {
    await document.fonts.ready
    await nextTick()
    if (run !== revision || !caption.value || !screen.value) return
    const layout = measureSubtitlePreview(caption.value, screen.value, props.settings.subtitleFontSize, current.value.id, tokens.value)
    if (!layout) return
    lines.value = layout.lines
    const reserve = ['pop','bounce','price'].includes(effect.value) ? 1.18 : 1
    const heightLimit = (screen.value.clientHeight - 36) * .72 / (1.38 * layout.lines.length)
    fontSize.value = `${Math.min(layout.fontSize, heightLimit) / reserve}px`
  })
}
function schedule() {
  window.clearTimeout(timer)
  if (playing.value) timer = window.setTimeout(() => advance(1), 3400)
}
function advance(delta: number) {
  page.value = (page.value + delta + samples.value.length) % samples.value.length
  cycle.value++
  schedule()
}
watch([samples, current, () => props.settings.subtitleFontSize], () => {
  page.value = 0
  cycle.value++
  schedule()
}, { flush: 'sync' })
watch([tokens, cycle], measure, { flush: 'post' })
watch([playing, media], () => {
  if (playing.value) media.value?.play().catch(() => {})
  else media.value?.pause()
  schedule()
}, { flush: 'post' })
watch(() => [props.cover, props.video], () => { videoFailed.value = imageFailed.value = false })
onMounted(() => {
  observer = new ResizeObserver(measure)
  observer.observe(screen.value!)
  document.fonts.addEventListener('loadingdone', measure)
  measure()
  schedule()
})
onBeforeUnmount(() => {
  revision++
  window.clearTimeout(timer)
  cancelAnimationFrame(frame)
  observer?.disconnect()
  document.fonts.removeEventListener('loadingdone', measure)
})
</script>

<style scoped>
.studio { container-type: inline-size; display: grid; grid-template-columns: minmax(0,1fr); gap: 10px; padding-top: 12px; color: #253249; font-size: 12px; }
.studio strong { font-weight: 600; }
.studio button,.catalog button { cursor: pointer; font: inherit; color: inherit; background: none; border: 0; padding: 0; }
.studio .modes { width: 100%; --el-segmented-item-selected-bg-color: #fff; --el-segmented-item-selected-color: var(--el-color-primary); }
.studio :deep(.el-segmented__item) { min-width: 0; padding: 0 5px; font-size: 12px; }
.section-title,.size,.filters,.more,.transport,.transport button { display: flex; align-items: center; }
.section-title,.size { justify-content: space-between; gap: 8px; }
.studio .more { color: var(--el-color-primary); gap: 3px; }
.tiles { display: grid; grid-template-columns: repeat(3, minmax(0,1fr)); gap: 7px; }
.tiles .tile { display: grid; grid-template-rows: 42px auto; gap: 4px; position: relative; min-width: 0; border: 1px solid #dce3ed; border-radius: 6px; overflow: hidden; padding-bottom: 4px; background: #fff; }
.tile:is(:hover,[aria-pressed=true]) { border-color: var(--el-color-primary); color: var(--el-color-primary); }
.tile[aria-pressed=true] { box-shadow: 0 0 0 1px var(--el-color-primary); }
.swatch { display: grid; place-items: center; background: #46515c; font-size: 13px; }
.swatch span { padding: 1px 3px; line-height: 1.3; white-space: nowrap; }
.swatch b { font-weight: inherit; }
.name { align-self: center; padding-inline: 2px; font-size: 11px; line-height: 16px; overflow-wrap: break-word; }
.tile .tick { position: absolute; right: 0; top: 0; background: var(--el-color-primary); border-radius: 0 0 0 4px; color: white; width: 14px; height: 14px; }
.filters { gap: 5px; flex-wrap: wrap; margin-bottom: 12px; }
.filters button { padding: 5px 9px; border-radius: 5px; }
.filters button:hover,.filters button[aria-pressed=true] { background: var(--el-color-primary-light-9); color: var(--el-color-primary); }
.full { max-height: 50vh; overflow-y: auto; padding: 2px; grid-template-columns: repeat(auto-fill, minmax(110px,1fr)); gap: 12px; }
.full .tile { grid-template-rows: 63px auto; }
.full .swatch { font-size: 17px; }
.full .name { font-size: 13px; line-height: 20px; }
.fields { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 10px; }
.fields strong { display: block; margin-bottom: 6px; }
.size :deep(.el-segmented) { flex: 1; }
.meta { color: #67758a; font-size: 11px; white-space: nowrap; }
.subtitle-preview-screen { container-type: inline-size; position: relative; width: 100%; min-width: 0; max-width: 100%; aspect-ratio: 2 / 1; min-height: 158px; padding: 0; overflow: hidden; background: #293342; border-radius: 7px; }
.subtitle-preview-screen :is(video,img) { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.subtitle-preview-caption { position: absolute; width: max-content; box-sizing: border-box; max-width: 94%; left: 50%; transform: translate(-50%, -50%); text-align: center; padding: 1px 3px; line-height: 1.38; }
.subtitle-preview-line { display: block; white-space: pre; }
.subtitle-preview-line > span { display: inline-block; }
.keyword { color: var(--accent); }
.fx-sweep .subtitle-preview-line > span:not(.keyword) { animation: sweep 250ms var(--delay) forwards; }
.fx-reveal .subtitle-preview-line > span { animation: reveal 140ms var(--delay) backwards; }
.fx-type .subtitle-preview-line > span { animation: reveal 1ms var(--delay) backwards; }
.fx-pop .subtitle-preview-line > span { animation: pop 330ms var(--delay); }
.fx-bounce .keyword { animation: pop 310ms; }
.fx-marker .keyword { background: var(--accent); color: #101821; text-shadow: none; }
.fx-price .price { font-size: 1.18em; }
.fx-fade .subtitle-preview-line { animation: fade 3400ms; }
.paused .subtitle-preview-line,.paused .subtitle-preview-line > span { animation: none !important; }
@keyframes sweep { to { color: var(--active); } }
@keyframes reveal { from { opacity: 0; transform: scale(.8); } }
@keyframes pop { 50% { transform: scale(1.18); } }
@keyframes fade { 0%,100% { opacity: 0; } 5%,95% { opacity: 1; } }
.transport { position: absolute; bottom: 0; width: 100%; justify-content: center; background: #10172099; color: white; }
.transport button { justify-content: center; height: 32px; width: 38px; font-size: 16px; }
.transport button:disabled { opacity: .4; cursor: default; }
@container (max-width: 345px) {
  .english .fields { grid-template-columns: minmax(0,1fr); }
}
@container (max-width: 255px) {
  .tiles { grid-template-columns: repeat(2,minmax(0,1fr)); }
  .fields { grid-template-columns: minmax(0,1fr); }
  .size { align-items: stretch; flex-direction: column; }
  .studio :deep(.el-segmented__item) { padding-inline: 1px; font-size: 11px; }
}
</style>
