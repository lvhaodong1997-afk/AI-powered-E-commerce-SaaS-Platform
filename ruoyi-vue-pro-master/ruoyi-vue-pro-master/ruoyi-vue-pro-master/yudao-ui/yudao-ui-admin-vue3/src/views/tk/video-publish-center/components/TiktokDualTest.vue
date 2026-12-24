<template>
  <el-button v-if="enabled" plain :loading="starting" @click="begin">
    <Icon icon="ep:connection" class="mr-5px" /> 双授权测试
  </el-button>
  <el-dialog v-model="opened" title="TikTok 双授权测试" width="min(450px, 94vw)" append-to-body
    destroy-on-close :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy" @close="finish">
    <div class="pair" v-if="run">
      <div class="pair-meta"><span>仅本次测试 · 不绑定正式账号</span><span v-if="!terminal">剩余 {{ time }}</span></div>
      <div v-if="run.phase === 'WAITING' && qr && !expired" class="pair-qr">
        <Qrcode :text="qr" :width="204" />
        <strong>手机相机扫码 · 同一浏览器两次授权</strong>
      </div>
      <dl class="pair-stages">
        <div v-for="item in stages" :key="item.title">
          <dt>{{ item.title }}</dt><dd :class="{ granted: item.complete }">{{ item.value }}</dd>
        </div>
      </dl>
      <p v-if="notice" role="status" :class="{ warn: expired || problem || ['FAILED', 'DECLINED'].includes(run.phase) }">{{ notice }}</p>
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
const run = ref<DualTestStatus>(), qr = ref(''), file = ref<File>(), confirmed = ref(false)
const remaining = ref(0), cooldown = ref(0), problem = ref('')
let interval: number | undefined, revision = 0, pending = false, endTime = 0
const terminal = computed(() => ['FAILED', 'DECLINED', 'VERIFIED'].includes(run.value?.phase || ''))
const expired = computed(() => !terminal.value && remaining.value <= 0)
const time = computed(() => `${Math.floor(remaining.value / 60)}:${String(remaining.value % 60).padStart(2, '0')}`)
const notice = computed(() => expired.value ? '测试已过期或在其他窗口结束' : problem.value || run.value?.note)
const stages = computed(() => {
  const r = run.value!
  const label = (granted: boolean, name: string | undefined, channel: string) => {
    if (granted) return name ? `已授权 · ${name}` : '已授权'
    if (expired.value || terminal.value) return '未完成'
    if (r.phase === channel + '_CHECK') return '核对权限中'
    return r.phase === channel ? '等待手机确认' : '待授权'
  }
  const checked = r.phase === 'VERIFIED'
  return [
    { title: 'B · 发布与上传', value: label(r.publisherGranted, r.publisherName, 'B'), complete: r.publisherGranted },
    { title: 'A · 公开视频统计', value: label(r.statsGranted, r.statsName, 'A'), complete: r.statsGranted },
    { title: '作品与播放量', value: checked ? '核验通过' : r.phase === 'UPLOADING' ? '发送中' : r.phase === 'CHECKING' ? '核验中' : '未核验', complete: checked }
  ]
})

function display(data: DualTestStatus | null) {
  if (!data) {
    remaining.value = 0
    endTime = 0
    qr.value = ''
    return
  }
  run.value = data
  if (data.phase !== 'WAITING') qr.value = ''
  remaining.value = data.remainingSeconds
  endTime = Date.now() + data.remainingSeconds * 1000
  problem.value = ''
}

async function poll() {
  const id = run.value?.id, version = revision
  if (!id || !opened.value || busy.value || pending || terminal.value || expired.value) return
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
    qr.value = data.qrUrl || ''
    display({ ...data, qrUrl: undefined })
    opened.value = true
    let tick = 0
    interval = window.setInterval(() => {
      remaining.value = Math.max(0, Math.ceil((endTime - Date.now()) / 1000))
      if (cooldown.value) cooldown.value--
      if (++tick % 3 === 0 && !document.hidden) void poll()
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

async function act(action: 'verify' | 'draft') {
  if (!run.value || busy.value || expired.value) return
  if (action === 'draft' && (!confirmed.value || !file.value)) return
  const version = ++revision, id = run.value.id
  busy.value = true
  try {
    const result = action === 'verify' ? await dualTest.verify(id) : await dualTest.draft(id, file.value!)
    if (version !== revision) return
    if (action === 'verify') cooldown.value = 10
    display(result)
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
  qr.value = ''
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
