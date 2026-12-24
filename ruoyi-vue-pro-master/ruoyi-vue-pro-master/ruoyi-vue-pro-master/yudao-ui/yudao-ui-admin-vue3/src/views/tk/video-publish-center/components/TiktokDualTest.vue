<template>
  <el-button v-if="enabled" plain :loading="starting" @click="begin">
    <Icon icon="ep:connection" class="mr-5px" /> 双授权测试
  </el-button>
  <el-dialog v-model="opened" title="TikTok 双授权测试" width="min(450px, 94vw)" append-to-body
    destroy-on-close :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy" @close="finish">
    <div class="pair" v-if="run">
      <div class="pair-meta"><span>仅限测试 · 不绑定正式账号</span><span v-if="!terminal">测试剩余 {{ time }}</span></div>
      <div v-if="scanning && !expired" class="pair-qr" aria-live="polite">
        <strong>{{ run.phase === 'B' ? '第 1 次扫码 · 授权 B 发布' : '第 2 次扫码 · 授权 A 查询播放量' }}</strong>
        <div class="pair-code">
          <Qrcode v-if="run.qrUrl && qrRemaining > 0 && !run.scanned" :key="run.qrUrl" :text="run.qrUrl" :width="216" />
          <span v-else-if="qrRemaining <= 0">二维码已过期</span>
          <span v-else>已扫码，请在 TikTok 中确认授权</span>
        </div>
        <span v-if="!run.scanned && qrRemaining > 0">{{ run.phase === 'B' ? '使用 TikTok App 扫一扫' : '请用同一个 TikTok 账号再次扫码' }} · {{ qrRemaining }} 秒</span>
        <small>测试凭证加密暂存，最长 30 分钟，结束测试后清除。</small>
      </div>
      <dl class="pair-stages">
        <div v-for="item in stages" :key="item.title">
          <dt>{{ item.title }}</dt><dd :class="{ granted: item.complete }">{{ item.value }}</dd>
        </div>
      </dl>
      <p v-if="notice" role="status" :class="{ warn: expired || problem || ['FAILED', 'RETRY'].includes(run.phase) }">{{ notice }}</p>
      <p v-if="!expired && run.phase === 'PENDING' && !busy && autoIn > 0">{{ autoIn }} 秒后自动核验</p>
      <p v-if="!expired && run.phase === 'READY' && !canSend">账号没有发送测试草稿的发布权限。</p>
      <template v-if="!expired && run.phase === 'READY' && canSend">
        <label class="pair-file">测试视频 · MP4，最多 8 MB
          <input type="file" accept="video/mp4,.mp4" :disabled="busy" @change="selectFile" />
        </label>
        <el-checkbox v-model="confirmed" :disabled="busy">已核对两次所选账号，确认发送到 B 收件箱</el-checkbox>
        <p>只发送一条草稿，不会自动公开发布。公开发布须在 TikTok 内确认。</p>
      </template>
      <p v-if="run.phase === 'VERIFIED'" class="pair-match">作品 {{ run.videoId }} · 播放量 {{ run.views ?? '--' }}</p>
    </div>
    <template #footer>
      <div class="pair-footer">
        <el-button :disabled="busy" @click="opened = false">结束测试</el-button>
        <el-button v-if="expired || terminal" type="primary" :loading="starting" @click="begin">重新测试</el-button>
        <el-button v-else-if="run?.phase === 'RETRY'" type="primary" :loading="busy" @click="act('retry')">
          重新获取 {{ run.publisherGranted ? 'A' : 'B' }} 二维码
        </el-button>
        <el-button v-else-if="run?.phase === 'READY' && canSend" type="primary" :loading="busy" :disabled="!file || !confirmed" @click="act('draft')">发送测试草稿</el-button>
        <el-button v-else-if="run?.phase === 'PENDING'" type="primary" :loading="busy" :disabled="cooldown > 0" @click="act('verify')">
          {{ cooldown > 0 ? `${cooldown} 秒后核验` : '核验播放量' }}
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onDeactivated, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { hasPermission } from '@/directives/permission/hasPermi'
import { Qrcode } from '@/components/Qrcode'
import { dualTest, type DualTestStatus } from '@/api/tk/videoPublishCenter/dualTest'

const canSend = computed(() => hasPermission(['tk:tiktok-publish:create']))
const enabled = ref(false), opened = ref(false), starting = ref(false), busy = ref(false)
const run = ref<DualTestStatus>(), file = ref<File>(), confirmed = ref(false)
const remaining = ref(0), cooldown = ref(0), problem = ref('')
const qrRemaining = ref(0), autoIn = ref(0)
let interval: number | undefined, revision = 0, pending = false, endTime = 0, qrEnd = 0
const terminal = computed(() => ['FAILED', 'VERIFIED'].includes(run.value?.phase || ''))
const scanning = computed(() => run.value?.phase === 'B' || run.value?.phase === 'A')
const expired = computed(() => !terminal.value && remaining.value <= 0)
const time = computed(() => `${Math.floor(remaining.value / 60)}:${String(remaining.value % 60).padStart(2, '0')}`)
const notice = computed(() => expired.value ? '测试已过期或在其他窗口结束' : problem.value || run.value?.note)
const stages = computed(() => {
  const r = run.value!
  const label = (granted: boolean, name: string | undefined, channel: string) => {
    if (granted) return name ? `已授权 · ${name}` : '已授权'
    if (expired.value || terminal.value) return '未完成'
    if (r.phase === 'RETRY') return channel === (r.publisherGranted ? 'A' : 'B') ? '待重试' : '待授权'
    return r.phase === channel ? (r.scanned ? '等待手机确认' : '等待扫码') : '待授权'
  }
  const checked = r.phase === 'VERIFIED'
  return [
    { title: 'B · 发布与上传', value: label(r.publisherGranted, r.publisherName, 'B'), complete: r.publisherGranted },
    { title: 'A · 公开视频统计', value: label(r.statsGranted, r.statsName, 'A'), complete: r.statsGranted },
    { title: '作品与播放量', value: checked ? '核验通过' : r.phase === 'PENDING' ? (busy.value ? '核验中' : '等待核验') : '未核验', complete: checked }
  ]
})

function display(data: DualTestStatus | null) {
  if (!data) {
    remaining.value = 0
    endTime = 0
    qrRemaining.value = 0
    autoIn.value = 0
    return
  }
  run.value = data
  qrRemaining.value = data.qrRemainingSeconds
  qrEnd = Date.now() + data.qrRemainingSeconds * 1000
  autoIn.value = data.phase === 'PENDING' ? 30 : 0
  remaining.value = data.remainingSeconds
  endTime = Date.now() + data.remainingSeconds * 1000
  problem.value = ''
}

async function poll() {
  const id = run.value?.id, version = revision
  if (!id || !opened.value || busy.value || pending || !scanning.value || expired.value) return
  pending = true
  try {
    const status = await dualTest.status(id)
    if (version === revision) display(status)
  } catch {
    if (version === revision) problem.value = '状态暂时不可用，正在重试'
  } finally { pending = false }
}

async function begin() {
  if (starting.value || busy.value) return
  const version = ++revision
  starting.value = true
  try {
    const data = await dualTest.start()
    if (version !== revision) { await dualTest.close(data.id); return }
    window.clearInterval(interval)
    file.value = undefined
    confirmed.value = false
    cooldown.value = 0
    display(data)
    opened.value = true
    let tick = 0
    interval = window.setInterval(() => {
      remaining.value = Math.max(0, Math.ceil((endTime - Date.now()) / 1000))
      qrRemaining.value = Math.max(0, Math.ceil((qrEnd - Date.now()) / 1000))
      if (cooldown.value) cooldown.value--
      if (document.hidden || expired.value || busy.value) return
      if (autoIn.value > 0 && --autoIn.value === 0) void act('verify')
      if (++tick % 3 === 0) void poll()
    }, 1000)
  } finally { starting.value = false }
}

function selectFile(event: Event) {
  const input = event.target as HTMLInputElement
  const chosen = input.files?.[0]
  confirmed.value = false
  file.value = undefined
  if (chosen && (!chosen.size || chosen.size > 8 * 1024 * 1024 || chosen.type !== 'video/mp4')) {
    input.value = ''
    return ElMessage.warning('请选择不超过 8 MB 的 MP4 视频')
  }
  file.value = chosen
}

async function act(action: 'verify' | 'draft' | 'retry') {
  if (!run.value || busy.value || expired.value) return
  if (action === 'draft' && (!confirmed.value || !file.value)) return
  const version = ++revision, id = run.value.id
  busy.value = true
  try {
    const result = action === 'draft' ? await dualTest.draft(id, file.value!) : await dualTest[action](id)
    if (version !== revision) return
    if (action === 'verify') cooldown.value = 10
    display(result)
  } catch {
    if (version !== revision) return
    autoIn.value = 0
    if (action === 'verify') {
      problem.value = '自动核验已暂停，请稍后手动核验'
    } else {
      try {
        const latest = await dualTest.status(id)
        if (version === revision) display(latest)
      } catch {
        if (version === revision) problem.value = '状态暂不可用，请重新打开测试并核对进度'
      }
    }
  } finally {
    busy.value = false
    confirmed.value = false
  }
}

function finish() {
  revision++
  window.clearInterval(interval)
  const id = run.value?.id
  run.value = undefined
  file.value = undefined
  opened.value = false
  if (id) void dualTest.close(id).catch(() => {})
}

onMounted(async () => { enabled.value = await dualTest.available().catch(() => false) })
onBeforeUnmount(finish)
onDeactivated(finish)
</script>

<style scoped>
.pair { display: grid; gap: 14px; font-size: 13px; line-height: 1.65; color: var(--el-text-color-regular); }
.pair-meta, .pair-stages > div, .pair-footer { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.pair-meta { font-size: 12px; color: var(--el-text-color-secondary); }
.pair-qr { display: grid; justify-items: center; text-align: center; gap: 10px; }
.pair-qr strong { font-size: 16px; }
.pair-qr small { color: var(--el-text-color-secondary); font-size: 12px; }
.pair-code { display: grid; place-items: center; min-height: 216px; font-weight: 600; }
.pair-qr :deep(canvas) { max-width: 100%; height: auto; }
.pair-stages, .pair-stages dd, .pair p { margin: 0; overflow-wrap: anywhere; }
.pair-stages > div { padding: 10px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.pair-stages dt { font-weight: 600; }
.granted, .pair-match { color: #117567; }
.warn { color: #a25411; }
.pair-file { display: grid; gap: 6px; }
.pair-file input { max-width: 100%; min-width: 0; font: inherit; }
.pair :deep(.el-checkbox) { white-space: normal; height: auto; }
.pair :deep(.el-checkbox__label) { line-height: 1.5; }
.pair-footer { justify-content: flex-end; }
.pair-footer :deep(.el-button) { margin: 0; }
</style>
