<template>
  <section class="project-entry">
    <el-form label-position="top" @submit.prevent>
      <el-form-item label="目标达人">
        <span>{{ handle ? `@${handle}` : '未选择具备用户名的商务账号' }}</span>
      </el-form-item>
      <el-form-item label="TikTok 项目链接" :error="projectLink.trim() && !entry ? '请输入受支持的 TikTok 项目链接' : undefined">
        <el-input v-model="projectLink" maxlength="2048" clearable placeholder="粘贴 TikTok 分享链接或二维码中的链接" />
      </el-form-item>
      <div v-if="entry?.campaignId" class="project-ids">
        <span>活动 ID：{{ entry.campaignId }}</span>
        <span v-if="entry.partnerCampaignId">合作活动 ID：{{ entry.partnerCampaignId }}</span>
      </div>
      <el-alert v-if="entry" :closable="false" type="warning" show-icon
        :title="handle ? `TikTok 使用设备上已登录的账号。加入前请核对 @${handle}。` : 'TikTok 使用设备上已登录的账号，请核对后再加入。'" />
      <div class="project-actions">
        <a v-if="entry" :href="entry.openUrl" :target="entry.appOnly ? undefined : '_blank'" rel="noopener noreferrer"
          class="el-button el-button--primary"><Icon icon="ep:top-right" class="mr-4px" />{{ entry.appOnly ? '在 TikTok App 打开' : '打开 TikTok 项目' }}</a>
        <el-button v-else type="primary" disabled>打开 TikTok 项目</el-button>
        <el-button :disabled="!entry" @click="showQr = true"><Icon icon="ep:grid" class="mr-4px" />二维码</el-button>
        <el-button :disabled="!entry" @click="copyLink"><Icon icon="ep:copy-document" class="mr-4px" />复制链接</el-button>
      </div>
    </el-form>

    <el-divider />
    <h3>合作结果</h3>
    <el-form label-position="top" @submit.prevent="saveResult">
      <el-form-item label="系统成片">
        <el-select v-model="generationId" :disabled="hasPendingRecord" filterable clearable class="w-full" placeholder="选择关联的系统成片">
          <el-option v-for="video in videos" :key="video.generationTaskId" :value="video.generationTaskId"
            :label="video.title || `成片 #${video.generationTaskId}`" />
        </el-select>
      </el-form-item>
      <el-form-item label="项目名称或编号">
        <el-input v-model.trim="projectName" :disabled="hasPendingRecord" maxlength="160" :placeholder="entry?.campaignId || '输入项目名称或编号'" />
      </el-form-item>
      <el-form-item label="已提交的视频链接" :error="videoUrl && !matchesAccount ? '请输入目标达人已发布视频的完整 TikTok 链接' : undefined">
        <el-input v-model.trim="videoUrl" :disabled="!!lastSaved" maxlength="2048" placeholder="https://www.tiktok.com/@用户名/video/作品ID" />
      </el-form-item>
      <el-checkbox v-model="projectConfirmed" :disabled="lastSaved?.confirmed">已在 TikTok 确认项目关联</el-checkbox>
      <div class="project-actions">
        <el-button type="primary" native-type="submit" :loading="saving" :disabled="!canSave"
          v-hasPermi="['tk:tiktok-publish:create']">登记结果</el-button>
        <el-button v-if="lastSaved" :disabled="saving" @click="startNextRecord">登记其他作品</el-button>
      </div>
      <el-alert v-if="lastSaved" class="mt-12px" :closable="false" type="success" show-icon
        :title="`任务 #${lastSaved.id}：用户登记${lastSaved.confirmed ? '，已确认项目关联' : '，项目关联待确认'}`" />
    </el-form>

    <el-dialog v-model="showQr" title="TikTok 项目二维码" width="min(420px, 92vw)" destroy-on-close>
      <div v-if="entry" class="project-qr">
        <Qrcode :text="entry.qrUrl" :width="240" />
        <span v-if="handle">目标达人：@{{ handle }}</span>
      </div>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import request from '@/config/axios'
import { Qrcode } from '@/components/Qrcode'
import { useMessage } from '@/hooks/web/useMessage'
import type { TkBusinessCenterReadyVideoVO } from '@/api/tk/businessPublishCenter'
import type { TkTiktokBusinessAccountVO } from '@/api/tk/videoPublishCenter'
import { parseProjectEntry } from './projectEntry'

const props = defineProps<{ account?: TkTiktokBusinessAccountVO; videos: TkBusinessCenterReadyVideoVO[] }>()
const message = useMessage()
const projectLink = ref('')
const entry = computed(() => parseProjectEntry(projectLink.value))
const handle = computed(() => props.account?.username?.replace(/^@/, '') || '')
const showQr = ref(false)
const generationId = ref<number>()
const projectName = ref('')
const videoUrl = ref('')
const projectConfirmed = ref(false)
const saving = ref(false)
const lastSaved = ref<{ id: number; confirmed: boolean }>()
let pendingRecord: { id: number; account: string; generation: number; project: string } | undefined
const hasPendingRecord = ref(false)
const project = computed(() => projectName.value || entry.value?.campaignId || '')
const matchesAccount = computed(() => {
  const match = /^https:\/\/www\.tiktok\.com\/@([A-Za-z0-9_.]{1,24})\/video\/\d{1,32}\/?(?:\?[^\s#]*)?$/i.exec(videoUrl.value)
  return !!match && match[1].toLowerCase() === handle.value.toLowerCase()
})
const canSave = computed(() => !!(handle.value && generationId.value && project.value && matchesAccount.value &&
  (!lastSaved.value || (projectConfirmed.value && !lastSaved.value.confirmed))))

function startNextRecord() {
  pendingRecord = undefined
  hasPendingRecord.value = false
  lastSaved.value = undefined
  generationId.value = undefined
  projectName.value = ''
  videoUrl.value = ''
  projectConfirmed.value = false
}

async function copyLink() {
  if (!entry.value) return
  try {
    await navigator.clipboard.writeText(entry.value.openUrl)
    message.success('已复制项目链接')
  } catch {
    message.warning('复制失败，可选中输入框中的链接复制')
  }
}

async function saveResult() {
  if (!canSave.value || !generationId.value || saving.value) return
  const account = handle.value
  const generation = generationId.value
  const name = project.value
  const confirmation = { videoUrl: videoUrl.value, projectConfirmed: projectConfirmed.value }
  if (pendingRecord && (pendingRecord.account !== account || pendingRecord.generation !== generation || pendingRecord.project !== name)) {
    message.warning('请恢复原任务的达人和项目，再继续登记')
    return
  }
  const endpoint = '/tk/tiktok-one/publish/tasks'
  saving.value = true
  try {
    if (!pendingRecord) {
      const id = await request.post<number>({ url: endpoint, data: { generationTaskId: generation, tiktokUsername: account, projectName: name } })
      pendingRecord = { id, account, generation, project: name }
      hasPendingRecord.value = true
      projectName.value = name
    }
    const { id } = pendingRecord
    await request.post({ url: `${endpoint}/${id}/confirm`, data: confirmation })
    lastSaved.value = { id, confirmed: confirmation.projectConfirmed }
    message.success('已登记合作结果')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.project-entry {
  max-width: 640px;
}

.project-actions,
.project-ids {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-block: 12px;
}

.project-actions :deep(.el-button) {
  margin-left: 0;
}

.project-ids {
  overflow-wrap: anywhere;
  color: var(--el-text-color-secondary);
}

.project-qr {
  display: grid;
  justify-items: center;
  gap: 12px;
}
</style>
