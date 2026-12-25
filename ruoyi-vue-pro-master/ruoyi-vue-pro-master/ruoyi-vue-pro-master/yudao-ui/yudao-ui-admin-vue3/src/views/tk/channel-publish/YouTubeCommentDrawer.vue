<template>
  <el-drawer v-model="open" title="评论管理" size="min(560px, 100vw)" append-to-body destroy-on-close
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving" @closed="emit('close')">
    <template #header>
      <h2>评论管理</h2>
      <el-tooltip content="刷新">
        <el-button circle text aria-label="刷新评论" :disabled="busy" @click="reload()"><Icon icon="ep:refresh" /></el-button>
      </el-tooltip>
    </template>
    <div class="panel">
      <div class="video">
        <div class="thumbnail">
          <img v-if="!thumbnailFailed" :src="`https://i.ytimg.com/vi/${record.youtubeVideoId}/mqdefault.jpg`" alt="" referrerpolicy="no-referrer" @error="thumbnailFailed = true" />
          <Icon v-else icon="simple-icons:youtube" :size="24" />
        </div>
        <div><strong>{{ record.title }}</strong><small>{{ record.accountName }}<template v-if="record.publishedTime"> · {{ date(record.publishedTime) }}</template></small></div>
      </div>
      <el-tabs :model-value="tab" @tab-change="switchTab">
        <el-tab-pane label="已发布" name="published" :disabled="busy" />
        <el-tab-pane label="待审核" name="held" :disabled="busy" />
        <el-tab-pane label="操作记录" name="activity" :disabled="busy" />
      </el-tabs>
      <form v-if="tab !== 'activity' && state !== 'AUTH_REQUIRED'" class="search" @submit.prevent="search">
        <el-input v-model="query" maxlength="120" clearable placeholder="搜索评论" aria-label="搜索评论" :disabled="busy" @clear="search" />
        <el-button aria-label="搜索" title="搜索" native-type="submit" :disabled="busy"><Icon icon="ep:search" /></el-button>
      </form>
      <div v-if="state === 'AUTH_REQUIRED'" class="consent">
        <Icon icon="ep:lock" :size="26" />
        <h3>授权管理频道评论</h3>
        <p>请在 Google 选择「{{ record.accountName }}」。授权后可查看、发表和回复评论，编辑或删除自己的评论，以及审核视频下的留言。</p>
        <p>取消不会改变原有发布绑定。<a href="/privacy-policy" target="_blank" rel="noopener">隐私政策</a></p>
        <el-button v-if="canWrite && canAuthorize" type="primary" :loading="authorizing" @click="emit('authorize')">{{ authorizing ? '等待 Google 授权' : '使用 Google 补充授权' }}</el-button>
        <p v-else>需要频道授权和发布权限。</p>
      </div>
      <template v-else>
        <el-alert v-if="state !== 'OK'" type="warning" :title="message(state)" :closable="false" show-icon />
        <el-button v-if="state === 'FORBIDDEN' && canWrite && canAuthorize" :loading="authorizing" @click="emit('authorize')">重新授权原频道</el-button>
        <div v-loading="loading" class="results" aria-live="polite">
          <template v-if="tab === 'activity'">
            <div v-for="(entry, index) in activity" :key="index" class="receipt">
              <span>{{ labels[entry.action] }}</span><small>{{ date(Number(entry.created)) }}</small>
              <el-tag :type="entry.outcome === 'OK' ? 'success' : 'warning'">{{ entry.outcome === 'OK' ? '成功' : message(entry.outcome) }}</el-tag>
            </div>
          </template>
          <template v-else>
            <section v-for="thread in rows" :key="thread.id" class="thread">
              <article v-for="item in [thread, ...(thread.pendingReplies || replies[thread.id]?.items || [])]" :key="item.id" :class="{ nested: item !== thread }">
                <el-avatar :size="item === thread ? 34 : 28" :src="item.avatar">{{ item.author.slice(0, 1) }}</el-avatar>
                <div class="body">
                  <div class="byline"><strong>{{ item.author }}</strong><el-tag v-if="item.mine" size="small">本频道</el-tag>
                    <el-tag v-if="item.held" type="warning" size="small">待审核</el-tag><small>{{ date(item.publishedAt) }}</small></div>
                  <p>{{ item.text }}</p>
                  <div class="tools">
                    <small v-if="item.likes != null">{{ item.likes }} 赞</small>
                    <template v-if="canWrite && state === 'OK' && (tab !== 'held' || (item.held && !item.mine))">
                      <el-button v-if="item.canReply && !item.held" link type="primary" :disabled="busy" @click="compose('REPLY', item)">回复</el-button>
                      <template v-if="item.mine">
                        <el-button link :disabled="busy" @click="compose('EDIT', item)">编辑</el-button>
                        <el-button link type="danger" :disabled="busy" @click="mutate('DELETE', item)">删除</el-button>
                      </template>
                      <template v-else>
                        <el-button v-if="item.held" link type="success" :disabled="busy" @click="mutate('APPROVE', item)">通过</el-button>
                        <el-button link type="danger" :disabled="busy" @click="mutate('REJECT', item)">拒绝</el-button>
                      </template>
                    </template>
                  </div>
                </div>
              </article>
              <small v-if="tab === 'held' && !thread.held && !thread.pendingReplies?.length">YouTube 未返回待审核回复，请到 YouTube Studio 核实。</small>
              <div v-if="tab !== 'held' && (thread.replyCount || replies[thread.id])" class="reply-tools">
                <el-button link type="primary" :disabled="busy" @click="toggle(thread)">{{ replies[thread.id] ? '收起回复' : `查看回复${thread.replyCount ? ` (${thread.replyCount})` : ''}` }}</el-button>
                <el-button v-if="replies[thread.id]?.next" link :disabled="busy" @click="loadReplies(thread, replies[thread.id].next)">更多回复</el-button>
                <small v-if="replies[thread.id]?.items.length === 0">没有可见的回复</small>
              </div>
            </section>
            <el-button v-if="next" class="more" text type="primary" :disabled="busy" @click="reload(next)">加载更多评论</el-button>
          </template>
          <el-empty v-if="!loading && state === 'OK' && !(tab === 'activity' ? activity.length : rows.length)" :image-size="64"
            :description="tab === 'activity' ? '暂无操作记录' : filter ? '没有匹配的评论' : tab === 'held' ? '暂无待审核评论' : '暂无评论'" />
        </div>
      </template>
    </div>
    <template v-if="canWrite && tab === 'published' && state === 'OK'" #footer>
      <div class="composer">
        <div v-if="target" class="context"><span>{{ mode === 'EDIT' ? '编辑评论' : `回复 ${target.author}` }} · {{ target.text }}</span>
          <el-button text circle aria-label="取消编辑" :disabled="busy" @click="reset"><Icon icon="ep:close" /></el-button></div>
        <el-input ref="input" v-model="text" type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" maxlength="10000" :disabled="busy"
          :placeholder="mode === 'REPLY' ? '写下回复' : '发表评论'" aria-label="评论内容" />
        <div class="send"><small>以 {{ record.accountName }} 身份</small>
          <el-button type="primary" :loading="saving" :disabled="busy || !text.trim() || (mode === 'EDIT' && target?.text === text.trim())" @click="mutate(mode, target)">
            <Icon :icon="mode === 'EDIT' ? 'ep:check' : 'ep:promotion'" />{{ mode === 'EDIT' ? '保存修改' : mode === 'REPLY' ? '发送回复' : '发表评论' }}
          </el-button>
        </div>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { youtubeComments, type ChannelRecord, type CommentAction, type YoutubeActivity, type YoutubeComment } from '@/api/tk/channelPublish'

const props = defineProps<{ record: ChannelRecord; canWrite: boolean; canAuthorize: boolean; authorizing: boolean }>()
const emit = defineEmits<{ close: []; authorize: [] }>()
const api = youtubeComments(props.record.id)
const thumbnailFailed = ref(false)
const labels: Record<CommentAction, string> = { POST: '发表评论', REPLY: '回复评论', EDIT: '编辑评论', DELETE: '删除评论', APPROVE: '通过审核', REJECT: '拒绝评论' }
const messages: Record<string, string> = {
  DISABLED: '该视频已关闭评论', NOT_FOUND: '评论或视频已不可用，请刷新', FORBIDDEN: 'YouTube 拒绝了请求，请检查频道权限或配额。',
  NOT_ALLOWED: '评论归属或审核状态已变化，请刷新', LIMIT: '请求过于频繁，请稍后再试', AUTH_REQUIRED: '需重新授权',
  UNKNOWN: '结果待核实。请先在 YouTube 或刷新后确认，避免重复发送。', DUPLICATE: '请求已受理，请刷新确认结果。'
}
const message = (key: string) => messages[key] || '评论暂不可用，请稍后刷新。'
const date = (value: string | number) => value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : ''
const open = ref(true), loading = ref(false), saving = ref(false), state = ref('OK')
const tab = ref('published'), query = ref(''), filter = ref(''), next = ref<string>()
const rows = ref<YoutubeComment[]>([]), activity = ref<YoutubeActivity[]>([])
const replies = ref<Record<string, { items: YoutubeComment[]; next?: string }>>(Object.create(null))
const busy = computed(() => loading.value || saving.value || props.authorizing)
const uncertain = computed(() => ['UNKNOWN', 'DUPLICATE'].includes(state.value))
const input = ref<{ focus: () => void }>(), text = ref(''), target = ref<YoutubeComment>()
const mode = ref<'POST' | 'EDIT' | 'REPLY'>('POST')
let disposed = false
onBeforeUnmount(() => { disposed = true })
function reset() { text.value = ''; target.value = undefined; mode.value = 'POST' }
function compose(action: 'EDIT' | 'REPLY', item: YoutubeComment) {
  target.value = item; mode.value = action; text.value = action === 'EDIT' ? item.text : ''
  nextTick(() => input.value?.focus())
}
function search() { if (!busy.value) { filter.value = query.value.trim(); void reload() } }
function switchTab(name: string | number) {
  if (busy.value || tab.value === name) return
  tab.value = String(name); query.value = filter.value = ''; reset(); void reload()
}
function append(items: YoutubeComment[], more: YoutubeComment[] = []) {
  return [...new Map([...items, ...more].map(item => [item.id, item])).values()]
}
async function reload(page?: string) {
  if (loading.value || disposed) return
  loading.value = true
  if (!page) { rows.value = []; replies.value = Object.create(null); next.value = undefined; activity.value = [] }
  if (uncertain.value) reset()
  try {
    if (tab.value === 'activity') { activity.value = await api.activity(); state.value = 'OK'; return }
    const data = await api.list({ held: tab.value === 'held', query: filter.value, page })
    state.value = data.state
    if (data.state === 'OK') {
      if (tab.value === 'held') {
        for (const thread of data.items || []) {
          for (const item of [thread, ...(thread.pendingReplies || [])]) item.review = { page, query: filter.value }
        }
      }
      rows.value = append(rows.value, data.items); next.value = data.next
    }
  } catch { state.value = 'UNAVAILABLE' }
  finally { loading.value = false }
}
async function loadReplies(thread: YoutubeComment, page?: string) {
  if (loading.value || disposed) return
  loading.value = true
  try {
    const data = await api.list({ threadId: thread.threadId, page })
    if (data.state !== 'OK') { state.value = data.state; return }
    replies.value[thread.id] = { items: append(page ? replies.value[thread.id].items : [], data.items), next: data.next }
  } catch { ElMessage.warning('回复加载失败') }
  finally { loading.value = false }
}
function toggle(thread: YoutubeComment) {
  if (replies.value[thread.id]) delete replies.value[thread.id]
  else void loadReplies(thread)
}
async function mutate(action: CommentAction, item?: YoutubeComment) {
  if (busy.value || !props.canWrite || state.value !== 'OK') return
  const writing = ['POST', 'EDIT', 'REPLY'].includes(action)
  if (writing && !text.value.trim()) return
  saving.value = true
  try {
    if (action === 'DELETE' || action === 'REJECT') {
      const warning = action === 'DELETE' ? '确认从 YouTube 永久删除这条评论？此操作无法撤销。' : '拒绝后，这条评论及其回复将被隐藏，无法在这里直接恢复。确认拒绝？'
      try { await ElMessageBox.confirm(warning, labels[action], { type: 'warning', confirmButtonText: labels[action], cancelButtonText: '取消' }) } catch { return }
    }
    if (disposed || !open.value) return
    const result = await api.change({ action, commentId: item?.id, threadId: item?.threadId, review: item?.review,
      text: writing ? text.value.trim() : undefined, requestId: crypto.randomUUID() })
    if (disposed) return
    if (result.state !== 'OK') { state.value = result.state; return }
    ElMessage.success(labels[action] + '成功')
    if (writing || target.value?.id === item?.id) reset()
    if (action === 'POST') { tab.value = 'published'; query.value = filter.value = '' }
    await reload()
    const parent = rows.value.find(row => row.threadId === item?.threadId)
    if (parent && tab.value === 'published' && (action === 'REPLY' || parent.id !== item?.id)) await loadReplies(parent)
  } catch { state.value = 'UNKNOWN' }
  finally { saving.value = false }
}
onMounted(() => reload())
defineExpose({ reload })
</script>

<style scoped>
h2, h3, p { margin: 0; }
h2 { flex: 1; font-size: 18px; color: var(--el-text-color-primary); }
.panel, .composer { font-size: 14px; line-height: 1.55; overflow-wrap: anywhere; text-align: left; color: var(--el-text-color-primary); }
.video, .search, article, .byline, .tools, .reply-tools, .receipt, .context, .send { display: flex; gap: 10px; align-items: center; }
.video { gap: 14px; margin-bottom: 14px; }
.thumbnail { display: grid; place-items: center; width: 100px; flex-shrink: 0; aspect-ratio: 16 / 9; overflow: hidden; border-radius: 5px; color: var(--el-text-color-secondary); background: var(--el-fill-color); }
.thumbnail img { width: 100%; height: 100%; object-fit: cover; }
.video strong { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
small { color: var(--el-text-color-secondary); font-size: 12px; }
.search { margin-bottom: 12px; }
.results { min-height: 90px; }
.thread, .receipt { padding: 16px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
article { align-items: flex-start; }
.body { flex: 1; min-width: 0; }
.body p { white-space: pre-wrap; margin: 5px 0; }
.byline, .tools, .reply-tools, .receipt { flex-wrap: wrap; gap: 4px 12px; }
.nested, .reply-tools { margin: 12px 0 0 44px; }
.tools :deep(.el-button), .reply-tools :deep(.el-button) { margin: 0; padding: 4px 0; font-size: 13px; }
.receipt, .context, .send { justify-content: space-between; }
.receipt :deep(.el-tag) { white-space: normal; height: auto; padding-block: 4px; line-height: 1.45; }
.context span { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.more { width: 100%; margin-top: 12px; }
.composer { border-top: 1px solid var(--el-border-color-light); padding-top: 12px; }
.send { margin-top: 12px; }
.send :deep(.el-icon) { margin-right: 5px; }
.consent { display: grid; gap: 12px; justify-items: start; padding: 22px 0; }
.consent p { color: var(--el-text-color-regular); }
.consent a { color: var(--el-color-primary); }
@media (max-width: 440px) { .nested, .reply-tools { margin-left: 20px; } .thumbnail { width: 76px; } }
</style>
