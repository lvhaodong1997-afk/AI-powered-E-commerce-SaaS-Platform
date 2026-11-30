<template>
  <ContentWrap>
    <div class="mb-12px flex flex-wrap items-center justify-between gap-8px">
      <h3 class="m-0 text-base font-semibold">TikTok One 合作发布</h3>
      <div class="flex flex-wrap gap-8px">
        <el-button @click="load"><Icon icon="ep:refresh" class="mr-4px" />刷新</el-button>
        <el-button @click="openOfficialCampaigns()" v-hasPermi="['tk:video-publish-center:query']">
          拉取官方活动
        </el-button>
        <el-button type="primary" @click="showCreate = true" v-hasPermi="['tk:tiktok-publish:create']">
          <Icon icon="ep:plus" class="mr-4px" />新建合作任务
        </el-button>
      </div>
    </div>
    <el-alert
      class="mb-12px"
      type="warning"
      show-icon
      :closable="false"
      title="「发布并挂载」走 Business Organic，不是普通 Content Posting 或 inbox 发布。商务应用仍在审核中，凭证尚未填写时点击可能失败。成功标准是普通观众能点击 Watch Now，当前不能视为已验证。"
    />
    <el-table v-loading="loading" :data="rows" row-key="id" empty-text="暂无合作发布任务">
      <el-table-column label="项目" min-width="200" show-overflow-tooltip>
        <template #default="{ row }">
          <div>{{ row.projectName }}</div>
          <div class="text-secondary">@{{ row.tiktokUsername }} · 成片 #{{ row.generationTaskId }}</div>
        </template>
      </el-table-column>
      <el-table-column label="官方邀请链接" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          <el-link v-if="row.officialInviteLink" :href="row.officialInviteLink" target="_blank" rel="noopener noreferrer" type="primary">{{ row.inviteLinkSource === 'TCM_CAMPAIGN' ? '官方已同步' : '已保存' }}</el-link>
          <span v-else>未保存</span>
        </template>
      </el-table-column>
      <el-table-column label="视频发布" width="132">
        <template #default="{ row }">
          <el-link v-if="row.videoUrl" :href="row.videoUrl" target="_blank" rel="noopener noreferrer" type="primary">已登记视频</el-link>
          <span v-else>待发布登记</span>
        </template>
      </el-table-column>
      <el-table-column label="项目关联" width="130">
        <template #default="{ row }">{{ row.projectConfirmed ? '用户已确认' : '待确认' }}</template>
      </el-table-column>
      <el-table-column label="网页锚点" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">
          <span v-if="!row.anchorName">未要求</span>
          <div v-else>
            <div>{{ row.anchorName }}</div>
            <div>{{ row.anchorConfirmed ? '用户已确认' : '待确认' }}</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="操作" min-width="300">
        <template #default="{ row }">
          <el-button link type="primary" @click="download(row.generationTaskId)"><Icon icon="ep:download" class="mr-4px" />成片</el-button>
          <el-button link type="primary" @click="openHandoff(row)">官方入口</el-button>
          <el-button link type="warning" @click="openAttach(row)" v-hasPermi="['tk:tiktok-publish:create']">发布并挂载</el-button>
          <el-button link type="primary" @click="openResult(row)" v-hasPermi="['tk:tiktok-publish:create']">登记结果</el-button>
        </template>
      </el-table-column>
    </el-table>
    <Pagination :total="total" v-model:page="pager.pageNo" v-model:limit="pager.pageSize" @pagination="load" />
  </ContentWrap>

  <Dialog v-model="showCreate" title="新建 TikTok One 合作任务" width="min(560px, 94vw)">
    <el-form label-position="top" @submit.prevent="create">
      <el-form-item label="成片" required>
        <el-select v-model="form.generationTaskId" filterable class="w-full" placeholder="选择成片">
          <el-option v-for="video in videos" :key="video.id" :value="video.id!" :label="video.title || `成片 #${video.id}`" />
        </el-select>
      </el-form-item>
      <el-form-item label="TikTok 达人用户名" required>
        <el-input v-model.trim="form.tiktokUsername" maxlength="25" placeholder="@username" />
      </el-form-item>
      <el-form-item label="TikTok One 项目名称或编号" required>
        <el-input v-model.trim="form.projectName" maxlength="160" />
      </el-form-item>
      <el-checkbox v-model="form.anchorRequired">要求展示网页锚点</el-checkbox>
      <template v-if="form.anchorRequired">
        <el-form-item label="已审核的网页锚点名称" required class="mt-8px">
          <el-input v-model.trim="form.anchorName" maxlength="160" />
        </el-form-item>
        <el-checkbox v-model="form.anchorApproved" class="wrap-checkbox">已核对锚点审核通过，且与项目市场一致</el-checkbox>
      </template>
    </el-form>
    <template #footer>
      <el-button @click="showCreate = false">取消</el-button>
      <el-button type="primary" :disabled="!canCreate" :loading="saving" @click="create">创建任务</el-button>
    </template>
  </Dialog>

  <Dialog v-model="showHandoff" title="前往 TikTok One" width="min(620px, 94vw)" @closed="resetHandoff">
    <el-form label-position="top" @submit.prevent="saveInvite">
      <el-form-item label="TikTok One 官方邀请链接">
        <el-input v-model.trim="inviteForm.officialInviteLink" maxlength="2048" autocomplete="off" placeholder="https://…" />
      </el-form-item>
      <el-form-item label="campaign ID（可选）">
        <el-input v-model.trim="inviteForm.campaignId" maxlength="64" placeholder="来自 /tto/tcm/campaign/ 或项目详情" />
      </el-form-item>
      <el-form-item label="partner campaign ID（可选）">
        <el-input v-model.trim="inviteForm.partnerCampaignId" maxlength="64" />
      </el-form-item>
      <p class="hint">优先点击「拉取官方活动」保存 /tto/tcm/campaign/ 返回的 invite_link。项目二维码短链不一定等于 tto_invite_link，可用比对工具核对。也可在此手工粘贴官方链接。</p>
      <el-link href="https://www.tiktok.com/tiktokone" target="_blank" rel="noopener noreferrer" type="primary">打开 TikTok One</el-link>
    </el-form>
    <template #footer>
      <el-button @click="openOfficialCampaigns(selected)">拉取官方活动</el-button>
      <el-button @click="showCompare = true">比对官方邀请链接</el-button>
      <el-button @click="showHandoff = false">关闭</el-button>
      <el-button :disabled="!inviteForm.officialInviteLink" @click="openInvite">打开邀请链接</el-button>
      <el-button type="primary" :disabled="!inviteForm.officialInviteLink || !selected" :loading="saving" @click="saveInvite">保存邀请链接</el-button>
    </template>
  </Dialog>

  <Dialog v-model="showCompare" title="比对官方邀请链接" width="min(680px, 94vw)">
    <el-form label-position="top">
      <el-form-item label="参考短链">
        <el-input v-model.trim="compareForm.referenceLink" maxlength="2048" />
      </el-form-item>
      <el-form-item label="tto_tcm_account_id（可选）">
        <el-input v-model.trim="compareForm.ttoTcmAccountId" maxlength="64" placeholder="留空则使用已授权的品牌 TCM 账户" />
      </el-form-item>
      <el-form-item label="粘贴 /tto/tcm/campaign/ JSON 响应（可选）">
        <el-input v-model="compareForm.campaignResponseJson" type="textarea" :rows="6" maxlength="20000" />
      </el-form-item>
      <el-checkbox v-model="compareForm.fetchLive">尝试实时拉取官方活动（不会把一次性 token 写入配置）</el-checkbox>
      <pre v-if="compareResult" class="compare-result">{{ compareResult }}</pre>
    </el-form>
    <template #footer>
      <el-button @click="showCompare = false">关闭</el-button>
      <el-button type="primary" :loading="comparing" @click="runCompare">开始比对</el-button>
    </template>
  </Dialog>

  <Dialog v-model="showOfficial" title="官方 TikTok One 活动" width="min(760px, 94vw)">
    <p class="hint">数据来自 GET /tto/tcm/campaign/。不要把项目二维码短链直接当作 tto_invite_link，除非比对命中。</p>
    <el-table v-loading="officialLoading" :data="officialCampaigns" empty-text="暂无官方活动，请先完成品牌 TCM 授权">
      <el-table-column label="活动" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <div>{{ row.campaignName || row.campaignId }}</div>
          <div class="text-secondary">{{ row.campaignType }} · {{ row.brandName }}</div>
        </template>
      </el-table-column>
      <el-table-column label="官方邀请链接" min-width="200" show-overflow-tooltip>
        <template #default="{ row }">
          <el-link v-if="row.inviteLink" :href="row.inviteLink" target="_blank" rel="noopener noreferrer" type="primary">{{ row.inviteLink }}</el-link>
          <span v-else>无 invite_link</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="120">
        <template #default="{ row }">
          <el-button link type="primary" :disabled="!selected || !row.inviteLink" @click="applyOfficial(row)">保存到任务</el-button>
        </template>
      </el-table-column>
    </el-table>
    <template #footer>
      <el-button @click="showOfficial = false">关闭</el-button>
      <el-button type="primary" :loading="officialLoading" @click="loadOfficialCampaigns">重新拉取</el-button>
    </template>
  </Dialog>

  <Dialog v-model="showAttach" title="发布并挂载（Business Organic）" width="min(640px, 94vw)">
    <el-alert class="mb-12px" type="warning" show-icon :closable="false" :title="attachResult?.productionNote || '此路径不是普通 Content Posting / inbox 发布。应用仍在审核中时不要对真实账号做 Watch Now 验证。成功标准是普通观众能点击 Watch Now。'" />
    <el-form label-position="top">
      <el-form-item label="商务发布账号" required>
        <el-select v-model="attachForm.businessAccountId" filterable class="w-full" placeholder="选择已完成商务发布授权的达人账号">
          <el-option v-for="account in businessAccounts" :key="account.id" :value="account.id" :label="account.displayName || account.username || account.openId" />
        </el-select>
      </el-form-item>
      <el-form-item label="官方邀请链接" required>
        <el-input v-model.trim="attachForm.officialInviteLink" maxlength="2048" />
      </el-form-item>
      <el-form-item label="已验证域名上的 video_url">
        <el-input v-model.trim="attachForm.videoUrl" maxlength="2048" placeholder="默认尝试使用成片在 https://tkpublish.fnn.net.cn 的地址" />
      </el-form-item>
      <el-form-item label="标题/说明（可选）">
        <el-input v-model.trim="attachForm.caption" maxlength="4000" />
      </el-form-item>
    </el-form>
    <pre v-if="attachResult" class="compare-result">状态：{{ attachResult.attachStatus }}
加入：{{ attachResult.joinStatus || '-' }}
发布：{{ attachResult.publishStatus || '-' }}
share_id：{{ attachResult.shareId || '-' }}
post_ids：{{ attachResult.postIds || '-' }}
失败原因：{{ attachResult.failReason || '-' }}
Watch Now 已验证：否（本轮不进行真实验证）</pre>
    <template #footer>
      <el-button @click="showPosthoc = true">事后挂载（备选，非默认）</el-button>
      <el-button @click="showAttach = false">关闭</el-button>
      <el-button v-if="attachResult?.id" @click="pollAttach">刷新状态</el-button>
      <el-button type="warning" :disabled="!attachForm.businessAccountId || !attachForm.officialInviteLink || !selected" :loading="attaching" @click="submitAttach">发布并挂载</el-button>
    </template>
  </Dialog>

  <Dialog v-model="showPosthoc" title="事后挂载（备选路径）" width="min(620px, 94vw)">
    <p class="hint">默认请使用「发布并挂载」。此备选路径用于成片已经发布后再关联项目，不会自动执行。</p>
    <el-form label-position="top">
      <el-form-item label="video_id">
        <el-input v-model.trim="posthoc.videoId" maxlength="64" />
      </el-form-item>
      <el-form-item label="campaign ID">
        <el-input v-model.trim="posthoc.campaignId" maxlength="64" />
      </el-form-item>
      <el-form-item label="官方邀请链接">
        <el-input v-model.trim="posthoc.officialInviteLink" maxlength="2048" />
      </el-form-item>
      <el-form-item label="商务发布账号">
        <el-select v-model="posthoc.businessAccountId" filterable class="w-full" clearable>
          <el-option v-for="account in businessAccounts" :key="account.id" :value="account.id" :label="account.displayName || account.username || account.openId" />
        </el-select>
      </el-form-item>
    </el-form>
    <pre v-if="posthocResult" class="compare-result">{{ posthocResult }}</pre>
    <template #footer>
      <el-button @click="showPosthoc = false">关闭</el-button>
      <el-button :disabled="!posthoc.videoId || !posthoc.campaignId" :loading="posthocLoading" @click="runBrandLink">品牌发起关联</el-button>
      <el-button :disabled="!posthoc.videoId || !posthoc.officialInviteLink || !posthoc.businessAccountId" :loading="posthocLoading" @click="runCreatorLink">达人主动关联</el-button>
    </template>
  </Dialog>

  <Dialog v-model="showResult" title="登记 TikTok One 发布结果" width="min(560px, 94vw)">
    <el-form label-position="top" @submit.prevent="confirm">
      <el-form-item label="视频完整链接" required>
        <el-input v-model.trim="result.videoUrl" :disabled="!!selected?.videoUrl" maxlength="2048" placeholder="https://www.tiktok.com/@username/video/…" />
      </el-form-item>
      <div><el-checkbox v-model="result.projectConfirmed" :disabled="!!selected?.projectConfirmed">已在 TikTok 确认视频关联此项目</el-checkbox></div>
      <div v-if="selected?.anchorName">
        <el-checkbox v-model="result.anchorConfirmed" :disabled="!result.projectConfirmed || !!selected.anchorConfirmed">已在目标市场确认网页锚点可见</el-checkbox>
      </div>
    </el-form>
    <template #footer>
      <el-button @click="showResult = false">取消</el-button>
      <el-button type="primary" :disabled="!result.videoUrl" :loading="saving" @click="confirm">保存登记</el-button>
    </template>
  </Dialog>
</template>

<script setup lang="ts">
import request from '@/config/axios'
import { TkGenerationApi, type TkGenerationTaskVO } from '@/api/tk/generation'
import {
  TkTiktokBusinessAccountApi,
  type TkTiktokBusinessAccountVO,
  TkTiktokOneAttachApi,
  type TkTiktokOneAttachPublishVO,
  type TkTiktokOneOfficialCampaignVO
} from '@/api/tk/videoPublishCenter'

interface PublishRecord {
  id: number
  generationTaskId: number
  tiktokUsername: string
  projectName: string
  anchorName?: string
  videoUrl?: string
  officialInviteLink?: string
  campaignId?: string
  partnerCampaignId?: string
  inviteLinkSource?: string
  projectConfirmed: boolean
  anchorConfirmed: boolean
}

const props = defineProps<{ videos: TkGenerationTaskVO[]; source?: TkGenerationTaskVO }>()
const endpoint = '/tk/tiktok-one/publish/tasks'
const message = useMessage()
const pager = reactive({ pageNo: 1, pageSize: 10 })
const rows = ref<PublishRecord[]>([])
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const showCreate = ref(false)
const showResult = ref(false)
const showHandoff = ref(false)
const showCompare = ref(false)
const showOfficial = ref(false)
const showAttach = ref(false)
const showPosthoc = ref(false)
const comparing = ref(false)
const officialLoading = ref(false)
const attaching = ref(false)
const posthocLoading = ref(false)
const compareResult = ref('')
const officialCampaigns = ref<TkTiktokOneOfficialCampaignVO[]>([])
const businessAccounts = ref<TkTiktokBusinessAccountVO[]>([])
const attachResult = ref<TkTiktokOneAttachPublishVO>()
const posthocResult = ref('')
const selected = ref<PublishRecord>()
const emptyInvite = () => ({ officialInviteLink: '', campaignId: '', partnerCampaignId: '' })
const inviteForm = reactive(emptyInvite())
const compareForm = reactive({
  referenceLink: 'https://www.tiktok.com/t/ZS9Pn7H4vtKmB-vLwqa/',
  ttoTcmAccountId: '',
  campaignResponseJson: '',
  fetchLive: false
})
const attachForm = reactive({
  businessAccountId: undefined as number | undefined,
  officialInviteLink: '',
  campaignId: '',
  videoUrl: '',
  caption: ''
})
const posthoc = reactive({
  videoId: '',
  campaignId: '',
  officialInviteLink: '',
  businessAccountId: undefined as number | undefined
})
const emptyForm = () => ({ generationTaskId: undefined as number | undefined, tiktokUsername: '', projectName: '',
  anchorRequired: false, anchorName: '', anchorApproved: false })
const form = reactive(emptyForm())
const result = reactive({ videoUrl: '', projectConfirmed: false, anchorConfirmed: false })
const canCreate = computed(() => form.generationTaskId && /^@?[A-Za-z0-9_.]{1,24}$/.test(form.tiktokUsername) &&
  form.projectName && (!form.anchorRequired || (form.anchorName && form.anchorApproved)))

const load = async () => {
  if (loading.value) return
  loading.value = true
  try {
    const data = await request.get<{ list: PublishRecord[]; total: number }>({ url: endpoint, params: { ...pager } })
    rows.value = data.list
    total.value = data.total
  } finally {
    loading.value = false
  }
}

const loadBusinessAccounts = async () => {
  const data = await TkTiktokBusinessAccountApi.getPage({ pageNo: 1, pageSize: 100 })
  businessAccounts.value = (data.list || []).filter((item: TkTiktokBusinessAccountVO) => item.authStatus === 'AUTHORIZED')
}

const create = async () => {
  if (!canCreate.value || saving.value) return
  saving.value = true
  try {
    const created = await request.post({ url: endpoint, data: { ...form } })
    showCreate.value = false
    Object.assign(form, emptyForm())
    message.success('合作任务已创建，待官方发布')
    const createdId = Number(created)
    pager.pageNo = 1
    await load()
    openHandoff(rows.value.find(row => row.id === createdId) || rows.value[0])
  } finally {
    saving.value = false
  }
}

const resetHandoff = () => {
  Object.assign(inviteForm, emptyInvite())
}

const openHandoff = (row?: PublishRecord) => {
  if (row) {
    selected.value = row
    Object.assign(inviteForm, {
      officialInviteLink: row.officialInviteLink || '',
      campaignId: row.campaignId || '',
      partnerCampaignId: row.partnerCampaignId || ''
    })
  }
  showHandoff.value = true
}

const saveInvite = async () => {
  if (saving.value || !selected.value || !inviteForm.officialInviteLink) return
  saving.value = true
  try {
    await request.post({
      url: `${endpoint}/${selected.value.id}/invite-link`,
      data: { ...inviteForm }
    })
    message.success('官方邀请链接已保存')
    await load()
    const refreshed = rows.value.find(row => row.id === selected.value?.id)
    if (refreshed) selected.value = refreshed
  } finally {
    saving.value = false
  }
}

const openOfficialCampaigns = async (row?: PublishRecord) => {
  if (row) selected.value = row
  showOfficial.value = true
  await loadOfficialCampaigns()
}

const loadOfficialCampaigns = async () => {
  officialLoading.value = true
  try {
    const data = await TkTiktokOneAttachApi.listOfficialCampaigns({ page: 1, pageSize: 5 })
    officialCampaigns.value = data.campaigns || []
    if (data.note) {
      message.success(data.note)
    }
  } catch (error: any) {
    officialCampaigns.value = []
    message.warning(error?.message || '无法拉取官方活动，请先完成品牌 TCM 授权，或改用手工粘贴 / 比对')
  } finally {
    officialLoading.value = false
  }
}

const applyOfficial = async (campaign: TkTiktokOneOfficialCampaignVO) => {
  if (!selected.value || !campaign.inviteLink) return
  await TkTiktokOneAttachApi.applyOfficialInviteLink(selected.value.id, campaign)
  message.success('已将官方邀请链接保存到任务')
  await load()
  const refreshed = rows.value.find(row => row.id === selected.value?.id)
  if (refreshed) {
    selected.value = refreshed
    Object.assign(inviteForm, {
      officialInviteLink: refreshed.officialInviteLink || campaign.inviteLink,
      campaignId: refreshed.campaignId || campaign.campaignId || '',
      partnerCampaignId: refreshed.partnerCampaignId || ''
    })
  }
}

const runCompare = async () => {
  if (comparing.value) return
  comparing.value = true
  try {
    const data = await request.post({
      url: '/tk/tiktok-one/campaigns/compare',
      data: {
        referenceLink: compareForm.referenceLink,
        ttoTcmAccountId: compareForm.ttoTcmAccountId || undefined,
        campaignResponseJson: compareForm.campaignResponseJson || undefined,
        fetchLive: compareForm.fetchLive
      }
    })
    compareResult.value = JSON.stringify(data, null, 2)
    if (data?.compared && data?.anyOverlap) {
      message.success('已比对：存在字段重合，请人工确认后再保存。不会自动视为同一条 tto_invite_link')
    } else if (data?.compared) {
      message.warning('已比对：未发现与参考短链重合，不能视为同一条链接')
    } else {
      message.warning(data?.summary || '尚未拿到官方 campaign 响应，不能断言短链等于官方邀请链接')
    }
  } finally {
    comparing.value = false
  }
}

const openInvite = () => {
  try {
    const url = new URL(inviteForm.officialInviteLink)
    if (url.protocol !== 'https:' || url.port || url.username || url.password ||
        !['tiktok.com', 'www.tiktok.com', 'ads.tiktok.com', 'creatormarketplace.tiktok.com', 'tto.tiktok.com', 'vm.tiktok.com', 'vt.tiktok.com'].includes(url.hostname)) {
      throw new Error('Invalid TikTok host')
    }
    window.open(url.href, '_blank', 'noopener,noreferrer')
  } catch {
    message.warning('请输入 TikTok 官方 HTTPS 邀请链接')
  }
}

const download = async (id: number) => {
  const source = props.videos.find(video => video.id === id) || await TkGenerationApi.getGeneration(id)
  if (!source?.outputUrl) {
    message.warning('当前任务暂无成片')
    return
  }
  const link = document.createElement('a')
  link.href = source.outputUrl
  link.download = `video-${id}.mp4`
  link.target = '_blank'
  link.rel = 'noopener noreferrer'
  link.click()
}

const openAttach = async (row: PublishRecord) => {
  selected.value = row
  const source = props.videos.find(video => video.id === row.generationTaskId)
  Object.assign(attachForm, {
    businessAccountId: attachForm.businessAccountId,
    officialInviteLink: row.officialInviteLink || '',
    campaignId: row.campaignId || '',
    videoUrl: source?.outputUrl || '',
    caption: ''
  })
  attachResult.value = undefined
  await loadBusinessAccounts()
  showAttach.value = true
}

const submitAttach = async () => {
  if (!selected.value || !attachForm.businessAccountId || attaching.value) return
  attaching.value = true
  try {
    attachResult.value = await TkTiktokOneAttachApi.publishAndAttach({
      onePublishId: selected.value.id,
      businessAccountId: attachForm.businessAccountId,
      officialInviteLink: attachForm.officialInviteLink,
      campaignId: attachForm.campaignId || undefined,
      videoUrl: attachForm.videoUrl || undefined,
      caption: attachForm.caption || undefined
    })
    message.success('已提交发布并挂载。这不是普通发布；Watch Now 仍需以后用真实观众验证。')
  } finally {
    attaching.value = false
  }
}

const pollAttach = async () => {
  if (!attachResult.value?.id) return
  attachResult.value = await TkTiktokOneAttachApi.getAttach(attachResult.value.id)
}

const runBrandLink = async () => {
  posthocLoading.value = true
  try {
    const data = await TkTiktokOneAttachApi.brandLink({
      campaignId: posthoc.campaignId,
      videoId: posthoc.videoId,
      action: 'LINK'
    })
    posthocResult.value = JSON.stringify(data, null, 2)
    message.success('已按备选路径发起品牌关联请求')
  } finally {
    posthocLoading.value = false
  }
}

const runCreatorLink = async () => {
  posthocLoading.value = true
  try {
    const data = await TkTiktokOneAttachApi.creatorLink({
      businessAccountId: posthoc.businessAccountId,
      officialInviteLink: posthoc.officialInviteLink || attachForm.officialInviteLink,
      videoId: posthoc.videoId
    })
    posthocResult.value = JSON.stringify(data, null, 2)
    message.success('已按备选路径发起达人关联请求')
  } finally {
    posthocLoading.value = false
  }
}

const openResult = (row: PublishRecord) => {
  selected.value = row
  Object.assign(result, { videoUrl: row.videoUrl || '', projectConfirmed: row.projectConfirmed,
    anchorConfirmed: row.anchorConfirmed })
  showResult.value = true
}

const confirm = async () => {
  if (saving.value || !selected.value || !result.videoUrl) return
  saving.value = true
  try {
    await request.post({ url: `${endpoint}/${selected.value.id}/confirm`, data: { ...result,
      anchorConfirmed: result.projectConfirmed && result.anchorConfirmed } })
    showResult.value = false
    message.success('发布结果已登记')
    await load()
  } finally {
    saving.value = false
  }
}

watch(() => props.source, source => {
  if (!source?.id) return
  form.generationTaskId = source.id
  showCreate.value = true
}, { immediate: true })
onMounted(load)
</script>

<style scoped>
.wrap-checkbox {
  height: auto;
  white-space: normal;
}
.hint {
  margin: 0 0 8px;
  color: #64748b;
  line-height: 1.6;
  font-size: 13px;
}
.compare-result {
  margin-top: 12px;
  max-height: 240px;
  overflow: auto;
  padding: 8px 10px;
  border-radius: 6px;
  background: #f8fafc;
  font-size: 12px;
  line-height: 1.5;
  white-space: pre-wrap;
}
</style>
