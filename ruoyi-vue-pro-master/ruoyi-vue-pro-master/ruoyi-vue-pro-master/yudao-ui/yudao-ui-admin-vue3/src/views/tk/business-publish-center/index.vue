<template>
  <div class="biz-center">
    <ContentWrap>
      <div class="page-head">
        <div>
          <h2 class="page-title">商务发布中心</h2>
          <p class="page-sub">仅使用已完成「商务发布授权」的账号，走 TikTok API for Business（Organic）。与「视频发布中心」的 Content Posting 普通发布互不混用，也不会改那边的账号列表。</p>
        </div>
        <div class="head-actions">
          <el-select v-model="accountId" filterable clearable placeholder="选择商务账号" class="account-select" @change="onAccountChange">
            <el-option v-for="item in accounts" :key="item.id" :label="accountLabel(item)" :value="item.id" />
          </el-select>
          <el-button type="primary" @click="startAuthorize" v-hasPermi="['tk:tiktok-account:authorize']">商务发布授权</el-button>
          <el-button @click="loadAccounts"><Icon icon="ep:refresh" class="mr-4px" />刷新账号</el-button>
        </div>
      </div>
    </ContentWrap>

    <ContentWrap>
      <el-tabs v-model="activeTab" class="biz-tabs">
        <el-tab-pane label="账号" name="account">
          <el-table v-loading="accountLoading" :data="accounts" stripe>
            <el-table-column label="账号" min-width="200">
              <template #default="{ row }">
                <div class="account-cell">
                  <el-avatar :src="row.avatarUrl" :size="36"><Icon icon="ep:user" /></el-avatar>
                  <div>
                    <strong>{{ row.displayName || '未命名' }}</strong>
                    <div class="muted">{{ row.username ? '@' + row.username : row.openId }}</div>
                  </div>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="授权状态" width="110" prop="authStatus" />
            <el-table-column label="Token" width="120" prop="tokenStatus" />
            <el-table-column label="权限范围" min-width="220">
              <template #default="{ row }">
                <div class="scope-wrap">{{ row.scopes || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="Access Token 到期" width="170">
              <template #default="{ row }">{{ formatTimestamp(row.accessTokenExpireTime) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="280" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="selectAndLoadProfile(row)">资料与洞察</el-button>
                <el-button link type="primary" @click="loadTokenInfo(row.id)">Token 范围</el-button>
                <el-button link type="danger" @click="unbindAccount(row)" v-hasPermi="['tk:tiktok-account:update']">解绑</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!accountLoading && !accounts.length" description="还没有商务发布授权账号。请先点右上角「商务发布授权」。" />

          <el-row :gutter="16" class="mt-16px" v-if="profile">
            <el-col :span="12">
              <el-card shadow="never">
                <template #header>账号资料（GET /business/get/）</template>
                <el-descriptions :column="1" border size="small">
                  <el-descriptions-item v-for="item in profileRows" :key="item[0]" :label="item[0]">{{ item[1] }}</el-descriptions-item>
                </el-descriptions>
              </el-card>
            </el-col>
            <el-col :span="12">
              <el-card shadow="never">
                <template #header>
                  <div class="card-head">
                    <span>账号洞察（仅展示官方返回字段）</span>
                    <div>
                      <el-date-picker v-model="insightRange" type="daterange" value-format="YYYY-MM-DD" start-placeholder="开始" end-placeholder="结束" size="small" class="!w-240px" />
                      <el-button size="small" class="ml-8px" :disabled="!accountId" @click="loadInsights">查询</el-button>
                    </div>
                  </div>
                </template>
                <el-descriptions v-if="insightRows.length" :column="1" border size="small">
                  <el-descriptions-item v-for="item in insightRows" :key="item[0]" :label="item[0]">
                    <pre class="json-value">{{ item[1] }}</pre>
                  </el-descriptions-item>
                </el-descriptions>
                <el-empty v-else description="选择账号后查询洞察。官方默认日期为最近 7 天（不含当天），最长回溯 60 天。" />
              </el-card>
            </el-col>
          </el-row>
          <el-card v-if="tokenInfo" shadow="never" class="mt-16px">
            <template #header>Token 权限范围（GET /tt_user/token_info/get/）</template>
            <pre class="json-block">{{ pretty(tokenInfo) }}</pre>
          </el-card>
        </el-tab-pane>

        <el-tab-pane label="发布" name="publish">
          <el-alert type="info" :closable="false" class="mb-12px" title="此块是商务 Organic 纯发布，不依赖品牌 TCM，也不会传 tto_invite_link 或 is_branded_content。视频/图片 URL 必须在已验证前缀 https://tkpublish.fnn.net.cn/ 下。发到草稿箱需要 video.upload 权限；直接发布需要 video.publish。" />
          <el-form :model="publishForm" label-width="120px" class="publish-form">
            <el-form-item label="作品类型">
              <el-radio-group v-model="publishForm.mediaType">
                <el-radio-button label="VIDEO">视频</el-radio-button>
                <el-radio-button label="PHOTO">图文</el-radio-button>
              </el-radio-group>
            </el-form-item>
            <el-form-item v-if="publishForm.mediaType === 'VIDEO'" label="成片来源">
              <el-radio-group v-model="videoSource">
                <el-radio-button label="ready">系统成片</el-radio-button>
                <el-radio-button label="upload">本地上传</el-radio-button>
                <el-radio-button label="url">已验证 URL</el-radio-button>
              </el-radio-group>
            </el-form-item>
            <el-form-item v-if="publishForm.mediaType === 'VIDEO' && videoSource === 'ready'" label="系统成片">
              <el-select v-model="publishForm.generationTaskId" filterable clearable placeholder="选择已生成成功的成片" class="!w-520px" @focus="loadReadyVideos">
                <el-option v-for="item in readyVideos" :key="item.generationTaskId" :label="readyLabel(item)" :value="item.generationTaskId" :disabled="!item.publicUrl" />
              </el-select>
              <el-button class="ml-8px" @click="loadReadyVideos">刷新成片</el-button>
            </el-form-item>
            <el-form-item v-if="publishForm.mediaType === 'VIDEO' && videoSource === 'upload'" label="上传视频">
              <el-upload :show-file-list="false" :http-request="uploadVideoFile" accept="video/mp4,video/quicktime,video/webm">
                <el-button :loading="uploading">上传到已验证域名</el-button>
              </el-upload>
              <div v-if="publishForm.videoUrl" class="muted mt-6px">{{ publishForm.videoUrl }}</div>
            </el-form-item>
            <el-form-item v-if="publishForm.mediaType === 'VIDEO' && videoSource === 'url'" label="video_url">
              <el-input v-model="publishForm.videoUrl" placeholder="https://tkpublish.fnn.net.cn/..." />
            </el-form-item>
            <el-form-item v-if="publishForm.mediaType === 'PHOTO'" label="图文图片">
              <el-upload multiple :show-file-list="true" :http-request="uploadPhotoFile" accept="image/jpeg,image/png,image/webp">
                <el-button :loading="uploading">上传图片（最多 35 张）</el-button>
              </el-upload>
              <div class="muted">已选 {{ publishForm.photoImages.length }} 张，封面索引 {{ publishForm.photoCoverIndex }}</div>
            </el-form-item>
            <el-form-item v-if="publishForm.mediaType === 'PHOTO'" label="标题 / 封面">
              <el-input v-model="publishForm.title" placeholder="可选标题" class="!w-280px" />
              <el-input-number v-model="publishForm.photoCoverIndex" :min="0" :max="Math.max(publishForm.photoImages.length - 1, 0)" class="ml-8px" />
            </el-form-item>
            <el-form-item label="文案">
              <el-input v-model="publishForm.caption" type="textarea" :rows="3" placeholder="文案，可包含 #话题" />
            </el-form-item>
            <el-form-item label="推荐话题">
              <el-input v-model="hashtagKeyword" placeholder="关键词" class="!w-220px" />
              <el-button class="ml-8px" :disabled="!accountId" @click="loadHashtags">获取推荐</el-button>
              <div class="chip-row">
                <el-check-tag v-for="tag in hashtagOptions" :key="tag" :checked="publishForm.hashtags.includes(tag)" @change="toggleHashtag(tag)">#{{ tag }}</el-check-tag>
              </div>
            </el-form-item>
            <el-form-item label="地域标签">
              <el-input v-model="locationKeyword" placeholder="搜索地域" class="!w-220px" />
              <el-button class="ml-8px" :disabled="!accountId" @click="loadLocations">搜索</el-button>
              <el-select v-if="locationOptions.length" v-model="selectedLocation" value-key="id" clearable placeholder="选择地域" class="!w-280px ml-8px" @change="onLocationPicked">
                <el-option v-for="item in locationOptions" :key="item.id" :label="item.name" :value="item" />
              </el-select>
            </el-form-item>
            <el-form-item label="发布方式">
              <el-radio-group v-model="publishForm.draft">
                <el-radio :label="false">直接发布</el-radio>
                <el-radio :label="true">发到草稿箱</el-radio>
              </el-radio-group>
              <el-checkbox v-model="publishForm.isAiGenerated" class="ml-16px" v-if="publishForm.mediaType === 'VIDEO'">标记为 AI 生成</el-checkbox>
              <el-checkbox v-model="publishForm.autoAddMusic" class="ml-16px" v-if="publishForm.mediaType === 'PHOTO'">自动配乐</el-checkbox>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="publishing" :disabled="!accountId" @click="submitPublish" v-hasPermi="['tk:business-publish-center:create']">开始发布</el-button>
              <el-button @click="loadSettings" :disabled="!accountId">查看隐私设置</el-button>
            </el-form-item>
          </el-form>
          <pre v-if="settingsJson" class="json-block">{{ settingsJson }}</pre>
          <h3 class="section-title">发布记录</h3>
          <el-table :data="publishRecords" v-loading="recordLoading" stripe>
            <el-table-column label="时间" width="170">
              <template #default="{ row }">{{ formatTimestamp(row.createTime) }}</template>
            </el-table-column>
            <el-table-column label="类型" width="80" prop="mediaType" />
            <el-table-column label="草稿" width="70">
              <template #default="{ row }">{{ row.draftFlag ? '是' : '否' }}</template>
            </el-table-column>
            <el-table-column label="share_id / publish_id" min-width="180" prop="shareId" />
            <el-table-column label="状态" width="140" prop="officialStatus" />
            <el-table-column label="官方信息" min-width="180" prop="officialMessage" />
            <el-table-column label="操作" width="120">
              <template #default="{ row }">
                <el-button link type="primary" :disabled="!row.id && !row.shareId" @click="pollRecord(row)">轮询状态</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="作品与数据" name="videos">
          <div class="toolbar">
            <el-button type="primary" :disabled="!accountId" @click="loadVideos">拉取作品列表</el-button>
            <span class="muted">对接 GET /business/video/list/，只展示官方返回的播放/点赞/评论/分享等字段，不编造指标。</span>
          </div>
          <el-table :data="videos" v-loading="videoLoading" stripe>
            <el-table-column label="封面" width="90">
              <template #default="{ row }">
                <el-image v-if="row.thumbnail_url" :src="row.thumbnail_url" style="width:56px;height:72px" fit="cover" />
              </template>
            </el-table-column>
            <el-table-column label="item_id" width="180" prop="item_id" />
            <el-table-column label="文案" min-width="180" prop="caption" show-overflow-tooltip />
            <el-table-column label="播放" width="90" prop="video_views" />
            <el-table-column label="点赞" width="80" prop="likes" />
            <el-table-column label="评论" width="80" prop="comments" />
            <el-table-column label="分享" width="80" prop="shares" />
            <el-table-column label="收藏" width="80" prop="favorites" />
            <el-table-column label="覆盖" width="80" prop="reach" />
            <el-table-column label="操作" width="160">
              <template #default="{ row }">
                <el-button link type="primary" @click="useVideoForComments(row.item_id)">看评论</el-button>
                <el-button link type="primary" @click="useVideoForSpark(row.item_id)">Spark</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="toolbar" v-if="videoCursor">
            <el-button @click="loadVideos(videoCursor)">下一页</el-button>
          </div>
        </el-tab-pane>

        <el-tab-pane label="评论" name="comments">
          <div class="toolbar">
            <el-input v-model="commentVideoId" placeholder="video_id / item_id" class="!w-280px" />
            <el-button type="primary" :disabled="!accountId || !commentVideoId" @click="loadComments">加载评论</el-button>
          </div>
          <el-form inline class="mb-12px">
            <el-form-item label="发表评论">
              <el-input v-model="newComment" placeholder="评论内容（text 与图片至少填一项）" class="!w-320px" />
            </el-form-item>
            <el-form-item label="评论图片">
              <el-upload :show-file-list="false" :http-request="uploadCommentImage" accept="image/jpeg,image/png,image/webp">
                <el-button :disabled="!accountId">上传官方评论图</el-button>
              </el-upload>
              <span v-if="commentImage?.image_uri" class="muted ml-8px">已选 image_uri</span>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :disabled="!accountId || !commentVideoId" @click="submitComment" v-hasPermi="['tk:business-publish-center:create']">发送</el-button>
            </el-form-item>
          </el-form>
          <el-table :data="comments" v-loading="commentLoading" stripe>
            <el-table-column label="comment_id" width="180" prop="comment_id" />
            <el-table-column label="内容" min-width="200" prop="text" show-overflow-tooltip />
            <el-table-column label="点赞" width="80" prop="likes" />
            <el-table-column label="状态" width="100" prop="status" />
            <el-table-column label="操作" width="420">
              <template #default="{ row }">
                <el-button link type="primary" @click="loadCommentReplies(row)" >查看回复</el-button>
                <el-button link type="primary" @click="replyComment(row)" v-hasPermi="['tk:business-publish-center:create']">回复</el-button>
                <el-button link type="primary" @click="likeComment(row, 'LIKE')" v-hasPermi="['tk:business-publish-center:update']">点赞</el-button>
                <el-button link type="warning" @click="hideComment(row, 'HIDE')" v-hasPermi="['tk:business-publish-center:update']">隐藏</el-button>
                <el-button link type="primary" @click="hideComment(row, 'UNHIDE')" v-hasPermi="['tk:business-publish-center:update']">取消隐藏</el-button>
                <el-button link type="danger" @click="deleteComment(row)" v-hasPermi="['tk:business-publish-center:delete']">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="发现" name="discover">
          <div class="toolbar">
            <el-checkbox v-model="personalized">针对该账号个性化</el-checkbox>
            <el-button type="primary" :disabled="!accountId" @click="loadTrending">热搜词</el-button>
            <el-input v-model="discoverQuery" placeholder="搜索词（官方参数 query）" class="!w-240px ml-8px" />
            <el-button :disabled="!accountId || !discoverQuery" @click="loadRecommendKeywords">推荐搜索词</el-button>
          </div>
          <el-row :gutter="16">
            <el-col :span="12">
              <el-card shadow="never">
                <template #header>热搜词（/discovery/trending/search/）</template>
                <el-tag v-for="word in trendingWords" :key="word" class="mr-8px mb-8px" @click="discoverQuery = word">{{ word }}</el-tag>
                <el-empty v-if="!trendingWords.length" description="选择商务账号后查询" />
              </el-card>
            </el-col>
            <el-col :span="12">
              <el-card shadow="never">
                <template #header>推荐搜索词（/discovery/trending/search/keyword/）</template>
                <el-tag v-for="word in recommendWords" :key="word" class="mr-8px mb-8px">{{ word }}</el-tag>
                <el-empty v-if="!recommendWords.length" description="输入搜索词后查询" />
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>

        <el-tab-pane label="Spark 授权" name="spark">
          <el-alert type="warning" :closable="false" class="mb-12px" title="只做已发布自然视频的广告授权（授权开关、授权码、状态、删除和推荐素材），不接入广告投放后台，也不安装 Marketing API 插件。" />
          <el-form inline>
            <el-form-item label="item_id">
              <el-input v-model="sparkItemId" placeholder="作品 item_id" class="!w-240px" />
            </el-form-item>
            <el-form-item label="授权天数">
              <el-select v-model="sparkDays" class="!w-120px">
                <el-option :value="7" label="7 天" />
                <el-option :value="30" label="30 天" />
                <el-option :value="60" label="60 天" />
                <el-option :value="365" label="365 天" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button :disabled="!accountId || !sparkItemId" @click="sparkSetting(true)" v-hasPermi="['tk:business-publish-center:update']">开启授权设置</el-button>
              <el-button :disabled="!accountId || !sparkItemId" @click="sparkSetting(false)" v-hasPermi="['tk:business-publish-center:update']">关闭授权设置</el-button>
              <el-button type="primary" :disabled="!accountId || !sparkItemId" @click="sparkAuthorize" v-hasPermi="['tk:business-publish-center:create']">生成/延长授权码</el-button>
              <el-button :disabled="!accountId || !sparkItemId" @click="sparkStatus">查看状态</el-button>
              <el-button type="danger" plain :disabled="!accountId || !sparkItemId" @click="sparkDelete" v-hasPermi="['tk:business-publish-center:delete']">删除授权码</el-button>
            </el-form-item>
          </el-form>
          <el-button class="mb-12px" :disabled="!accountId" @click="loadSparkRecommend">查看推荐素材</el-button>
          <pre v-if="sparkResult" class="json-block">{{ sparkResult }}</pre>
          <el-table v-if="sparkRecommend.length" :data="sparkRecommend" stripe>
            <el-table-column v-for="key in sparkRecommendKeys" :key="key" :label="key" :prop="key" min-width="120" show-overflow-tooltip />
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="TikTok One" name="tto">
          <el-alert :type="ttoReady ? 'success' : 'warning'" :closable="false" class="mb-12px">
            <div>{{ ttoHint }}</div>
          </el-alert>
          <p class="muted">达人加入活动、把已有视频挂到活动，走官方 /tto/creator/campaign/join/ 与 /tto/creator/campaign/video/link/。带 TTO 邀请链接的「发布并挂载」仍保留在「视频发布中心」，本页不删除该入口。</p>
          <el-form label-width="130px" class="mt-12px">
            <el-form-item label="官方邀请链接">
              <el-input v-model="inviteLink" placeholder="粘贴官方 tto_invite_link" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :disabled="!accountId || !inviteLink" @click="joinCampaign" v-hasPermi="['tk:business-publish-center:create']">达人加入活动</el-button>
            </el-form-item>
            <el-form-item label="video_id">
              <el-input v-model="ttoVideoId" placeholder="要挂到活动的已发布视频 ID" class="!w-320px" />
              <el-button class="ml-8px" type="primary" :disabled="!accountId || !inviteLink || !ttoVideoId" @click="linkVideo" v-hasPermi="['tk:business-publish-center:create']">把视频挂到活动</el-button>
            </el-form-item>
            <el-form-item>
              <el-button type="warning" @click="goAttachPublish">前往「视频发布中心」发布并挂载</el-button>
            </el-form-item>
          </el-form>
          <pre v-if="ttoResult" class="json-block">{{ ttoResult }}</pre>
        </el-tab-pane>
      </el-tabs>
    </ContentWrap>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { useMessage } from '@/hooks/web/useMessage'
import { formatTimestamp } from '@/utils/formatTime'
import {
  TkTiktokBusinessAccountApi,
  type TkTiktokBusinessAccountVO
} from '@/api/tk/videoPublishCenter'
import {
  TkBusinessPublishCenterApi,
  type TkBusinessCenterPublishReq,
  type TkBusinessCenterPublishVO,
  type TkBusinessCenterReadyVideoVO,
  type TkBusinessCenterTtoPrerequisiteVO
} from '@/api/tk/businessPublishCenter'

defineOptions({ name: 'TkBusinessPublishCenter' })

const message = useMessage()
const router = useRouter()
const activeTab = ref('account')
const accountId = ref<number>()
const accounts = ref<TkTiktokBusinessAccountVO[]>([])
const accountLoading = ref(false)
const profile = ref<any>()
const insights = ref<any>()
const tokenInfo = ref<any>()
const insightRange = ref<string[]>()

const publishForm = reactive<TkBusinessCenterPublishReq & { photoImages: string[] }>({
  businessAccountId: 0,
  mediaType: 'VIDEO',
  photoImages: [],
  photoCoverIndex: 0,
  hashtags: [],
  draft: false,
  isAiGenerated: false,
  autoAddMusic: false
})
const videoSource = ref<'ready' | 'upload' | 'url'>('ready')
const readyVideos = ref<TkBusinessCenterReadyVideoVO[]>([])
const uploading = ref(false)
const publishing = ref(false)
const hashtagKeyword = ref('')
const hashtagOptions = ref<string[]>([])
const locationKeyword = ref('')
const locationOptions = ref<Array<{ id: string; name: string }>>([])
const selectedLocation = ref<any>()
const settingsJson = ref('')
const publishRecords = ref<TkBusinessCenterPublishVO[]>([])
const recordLoading = ref(false)

const videos = ref<any[]>([])
const videoLoading = ref(false)
const videoCursor = ref('')
const commentVideoId = ref('')
const comments = ref<any[]>([])
const commentLoading = ref(false)
const newComment = ref('')
const commentImage = ref<any>(null)

const personalized = ref(false)
const discoverQuery = ref('')
const trendingWords = ref<string[]>([])
const recommendWords = ref<string[]>([])

const sparkItemId = ref('')
const sparkDays = ref(30)
const sparkResult = ref('')
const sparkRecommend = ref<any[]>([])
const sparkRecommendKeys = ref<string[]>([])

const ttoInfo = ref<TkBusinessCenterTtoPrerequisiteVO>()
const inviteLink = ref('')
const ttoVideoId = ref('')
const ttoResult = ref('')

const ttoReady = computed(() => !!ttoInfo.value?.officialInviteReady)
const ttoHint = computed(() => {
  if (!ttoInfo.value) return '正在检查品牌 TCM 前置条件…'
  return [ttoInfo.value.blockedReason, ttoInfo.value.hint].filter(Boolean).join(' ')
})

const profileRows = computed(() => flattenOfficial(profile.value))
const insightRows = computed(() => flattenOfficial(insights.value))

function accountLabel(item: TkTiktokBusinessAccountVO) {
  const name = item.displayName || '未命名'
  return item.username ? `${name} (@${item.username})` : name
}

function readyLabel(item: TkBusinessCenterReadyVideoVO) {
  const title = item.title || `成片 #${item.generationTaskId}`
  return item.publicUrl ? title : `${title}（地址不在已验证域名，不可直接发布）`
}

function pretty(value: any) {
  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}

function flattenOfficial(payload: any): Array<[string, string]> {
  if (!payload) return []
  const data = payload.data ?? payload
  if (!data || typeof data !== 'object' || Array.isArray(data)) {
    return data ? [['data', pretty(data)]] : []
  }
  return Object.entries(data).map(([key, val]) => [
    key,
    typeof val === 'object' ? pretty(val) : String(val ?? '')
  ])
}

function officialList(payload: any, keys: string[]): any[] {
  const data = payload?.data ?? payload
  if (!data) return []
  for (const key of keys) {
    if (Array.isArray(data[key])) return data[key]
  }
  if (Array.isArray(data)) return data
  return []
}

function officialStrings(payload: any): string[] {
  const data = payload?.data ?? payload
  if (Array.isArray(data)) {
    return data.map((item) => (typeof item === 'string' ? item : item?.keyword || item?.search_keyword || pretty(item)))
  }
  const list = data?.search_keywords || data?.keywords || data?.list || data?.trending_search_keywords || data?.search_list
  if (Array.isArray(list)) {
    return list.map((item: any) => (typeof item === 'string' ? item : item?.keyword || item?.search_keyword || pretty(item)))
  }
  return []
}

async function loadAccounts() {
  accountLoading.value = true
  try {
    const data = await TkTiktokBusinessAccountApi.getPage({ pageNo: 1, pageSize: 100 })
    accounts.value = data.list || []
    if (!accountId.value && accounts.value.length) {
      accountId.value = accounts.value[0].id
      onAccountChange()
    }
  } finally {
    accountLoading.value = false
  }
}

function onAccountChange() {
  publishForm.businessAccountId = accountId.value || 0
  profile.value = undefined
  insights.value = undefined
  tokenInfo.value = undefined
  videos.value = []
  comments.value = []
  if (accountId.value) {
    loadProfile(accountId.value)
    loadPublishRecords()
  }
}

async function loadProfile(id: number) {
  profile.value = await TkBusinessPublishCenterApi.getProfile(id)
}

async function loadInsights() {
  if (!accountId.value) return
  insights.value = await TkBusinessPublishCenterApi.getInsights(accountId.value, {
    startDate: insightRange.value?.[0],
    endDate: insightRange.value?.[1]
  })
}

async function loadTokenInfo(id: number) {
  accountId.value = id
  tokenInfo.value = await TkBusinessPublishCenterApi.getTokenInfo(id)
  activeTab.value = 'account'
}

async function selectAndLoadProfile(row: TkTiktokBusinessAccountVO) {
  accountId.value = row.id
  onAccountChange()
}

async function startAuthorize() {
  const data = await TkTiktokBusinessAccountApi.authorizeByRedirect({})
  if (data?.authorizeUrl) {
    window.open(data.authorizedUrl, 'tk-business-auth', 'width=920,height=760')
    message.success('已打开商务发布授权页')
    return
  }
  message.warning(data?.failReason || '商务发布授权配置不完整')
}

async function unbindAccount(row: TkTiktokBusinessAccountVO) {
  await ElMessageBox.confirm(
    `确认解绑商务发布账号「${accountLabel(row)}」？这只清除 Business Organic Token，不影响普通发布授权。`,
    '解绑确认',
    { type: 'warning' }
  )
  await TkTiktokBusinessAccountApi.unbind(row.id)
  message.success('商务发布账号已解绑')
  await loadAccounts()
}

function onAuthMessage(event: MessageEvent) {
  const payload = event.data
  if (!payload || payload.type !== 'TK_TIKTOK_BUSINESS_AUTH_RESULT') return
  if (payload.success) {
    message.success(payload.message || '商务发布授权完成')
    loadAccounts()
  } else {
    message.warning(payload.message || '商务发布授权失败，请重新发起授权')
  }
}

async function loadReadyVideos() {
  readyVideos.value = (await TkBusinessPublishCenterApi.listReadyVideos()) || []
}

async function uploadVideoFile(option: any) {
  uploading.value = true
  try {
    const form = new FormData()
    form.append('file', option.file)
    const data = await TkBusinessPublishCenterApi.uploadMedia(form)
    publishForm.videoUrl = data.url
    publishForm.generationTaskId = undefined
    message.success('已上传到已验证域名')
    option.onSuccess?.(data)
  } catch (error) {
    option.onError?.(error)
    throw error
  } finally {
    uploading.value = false
  }
}

async function uploadPhotoFile(option: any) {
  uploading.value = true
  try {
    const form = new FormData()
    form.append('file', option.file)
    const data = await TkBusinessPublishCenterApi.uploadMedia(form)
    if (!publishForm.photoImages) publishForm.photoImages = []
    if (publishForm.photoImages.length >= 35) {
      message.warning('最多 35 张图片')
      return
    }
    publishForm.photoImages.push(data.url)
    option.onSuccess?.(data)
  } finally {
    uploading.value = false
  }
}

async function loadHashtags() {
  if (!accountId.value || !hashtagKeyword.value) return
  const data = await TkBusinessPublishCenterApi.suggestHashtags(accountId.value, hashtagKeyword.value, 'zh-Hans')
  const list = officialList(data, ['suggestions', 'hashtags', 'list', 'keywords'])
  hashtagOptions.value = list
    .map((item: any) => (typeof item === 'string' ? item : item?.hashtag_name || item?.name || item?.keyword || ''))
    .filter(Boolean)
    .map((tag: string) => tag.replace(/^#/, ''))
}

async function loadLocations() {
  if (!accountId.value || !locationKeyword.value) return
  const data = await TkBusinessPublishCenterApi.searchLocations(accountId.value, locationKeyword.value)
  const list = officialList(data, ['locations', 'list', 'location_list'])
  locationOptions.value = list.map((item: any) => ({
    id: String(item.location_id || item.id || ''),
    name: String(item.location_name || item.name || item.location_id || '')
  })).filter((item: any) => item.id)
}

function onLocationPicked(item: any) {
  publishForm.locationId = item?.id
  publishForm.locationName = item?.name
}

function toggleHashtag(tag: string) {
  const list = publishForm.hashtags || []
  const idx = list.indexOf(tag)
  if (idx >= 0) list.splice(idx, 1)
  else list.push(tag)
  publishForm.hashtags = list
}

async function loadSettings() {
  if (!accountId.value) return
  settingsJson.value = pretty(await TkBusinessPublishCenterApi.getVideoSettings(accountId.value))
}

async function submitPublish() {
  if (!accountId.value) {
    message.warning('请先选择商务账号')
    return
  }
  publishForm.businessAccountId = accountId.value
  publishing.value = true
  try {
    const payload: TkBusinessCenterPublishReq = { ...publishForm, businessAccountId: accountId.value }
    if (payload.mediaType === 'VIDEO' && videoSource.value !== 'ready') {
      payload.generationTaskId = undefined
    }
    if (payload.mediaType === 'VIDEO' && videoSource.value === 'ready') {
      payload.videoUrl = undefined
    }
    const data = await TkBusinessPublishCenterApi.publish(payload)
    message.success('已提交商务发布，可在记录里轮询官方状态')
    await loadPublishRecords()
    if (data?.id) await pollRecord(data)
  } finally {
    publishing.value = false
  }
}

async function loadPublishRecords() {
  if (!accountId.value) {
    publishRecords.value = []
    return
  }
  recordLoading.value = true
  try {
    const data = await TkBusinessPublishCenterApi.getPublishPage({
      businessAccountId: accountId.value,
      pageNo: 1,
      pageSize: 20
    })
    publishRecords.value = data.list || []
  } finally {
    recordLoading.value = false
  }
}

async function pollRecord(row: TkBusinessCenterPublishVO) {
  if (!row.id) return
  const data = await TkBusinessPublishCenterApi.pollPublish(row.id)
  Object.assign(row, data)
  message.success(data.officialStatus || data.officialMessage || '已轮询官方状态')
}

async function loadVideos(cursor?: string) {
  if (!accountId.value) return
  videoLoading.value = true
  try {
    const params: Record<string, any> = { businessAccountId: accountId.value }
    if (typeof cursor === 'string' && cursor) params.cursor = cursor
    const data = await TkBusinessPublishCenterApi.listVideos(params)
    const list = officialList(data, ['videos', 'list', 'posts'])
    if (cursor) videos.value = videos.value.concat(list)
    else videos.value = list
    videoCursor.value = data?.data?.cursor || data?.cursor || ''
    if (data?.data?.has_more === false) videoCursor.value = ''
  } finally {
    videoLoading.value = false
  }
}

function useVideoForComments(id: string) {
  commentVideoId.value = id
  activeTab.value = 'comments'
  loadComments()
}

function useVideoForSpark(id: string) {
  sparkItemId.value = id
  activeTab.value = 'spark'
}

async function loadComments() {
  if (!accountId.value || !commentVideoId.value) return
  commentLoading.value = true
  try {
    const data = await TkBusinessPublishCenterApi.listComments({
      businessAccountId: accountId.value,
      video_id: commentVideoId.value
    })
    comments.value = officialList(data, ['comments', 'list'])
  } finally {
    commentLoading.value = false
  }
}

async function uploadCommentImage(option: any) {
  if (!accountId.value) return
  const data: any = await TkBusinessPublishCenterApi.uploadCommentImage(accountId.value, option.file)
  const payload = data?.data && typeof data.data === 'object' ? data.data : data
  if (!payload?.image_uri) {
    message.warning('官方未返回 image_uri')
    return
  }
  commentImage.value = payload
  message.success('评论图片已上传，发送时会带上 image_uri')
}

async function submitComment() {
  if (!accountId.value || !commentVideoId.value) return
  if (!newComment.value && !commentImage.value?.image_uri) {
    message.warning('请填写评论文案或上传评论图片')
    return
  }
  const body: Record<string, any> = { video_id: commentVideoId.value }
  if (newComment.value) body.text = newComment.value
  if (commentImage.value?.image_uri) {
    body.image_uri = commentImage.value.image_uri
    if (commentImage.value.image_width != null) body.image_width = commentImage.value.image_width
    if (commentImage.value.image_height != null) body.image_height = commentImage.value.image_height
  }
  await TkBusinessPublishCenterApi.createComment(accountId.value, body)
  message.success('已发表评论')
  newComment.value = ''
  commentImage.value = null
  await loadComments()
}

async function loadCommentReplies(row: any) {
  if (!accountId.value || !commentVideoId.value) return
  const data = await TkBusinessPublishCenterApi.listCommentReplies({
    businessAccountId: accountId.value,
    video_id: commentVideoId.value,
    comment_id: row.comment_id
  })
  ElMessageBox.alert(pretty(data), '评论回复', { customStyle: { maxWidth: '720px' } })
}

async function replyComment(row: any) {
  const { value } = await ElMessageBox.prompt('请输入回复内容', '回复评论', { confirmButtonText: '发送' })
  await TkBusinessPublishCenterApi.createCommentReply(accountId.value!, {
    video_id: commentVideoId.value,
    comment_id: row.comment_id,
    text: value
  })
  message.success('已回复')
}

async function likeComment(row: any, action: string) {
  await TkBusinessPublishCenterApi.likeComment(accountId.value!, row.comment_id, action)
  message.success('已提交点赞操作')
}

async function hideComment(row: any, action: string) {
  await TkBusinessPublishCenterApi.hideComment(accountId.value!, row.comment_id, commentVideoId.value, action)
  message.success('已提交隐藏操作')
  await loadComments()
}

async function deleteComment(row: any) {
  await ElMessageBox.confirm('确认删除这条自有评论？', '删除确认', { type: 'warning' })
  await TkBusinessPublishCenterApi.deleteComment(accountId.value!, row.comment_id)
  message.success('已删除')
  await loadComments()
}

async function loadTrending() {
  if (!accountId.value) return
  const data = await TkBusinessPublishCenterApi.trendingSearch(accountId.value, personalized.value)
  trendingWords.value = officialStrings(data)
}

async function loadRecommendKeywords() {
  if (!accountId.value || !discoverQuery.value) return
  const data = await TkBusinessPublishCenterApi.recommendedKeywords(
    accountId.value,
    discoverQuery.value,
    personalized.value
  )
  recommendWords.value = officialStrings(data)
}

async function sparkSetting(on: boolean) {
  const data = await TkBusinessPublishCenterApi.updateSparkSetting({
    businessAccountId: accountId.value!,
    itemId: sparkItemId.value,
    adPromotable: on,
    authorizationDays: sparkDays.value
  })
  sparkResult.value = pretty(data)
  message.success(on ? '已开启广告授权设置' : '已关闭广告授权设置')
}

async function sparkAuthorize() {
  sparkResult.value = pretty(
    await TkBusinessPublishCenterApi.createSparkAuthorize({
      businessAccountId: accountId.value!,
      itemId: sparkItemId.value,
      authorizationDays: sparkDays.value
    })
  )
  message.success('已提交生成/延长授权码')
}

async function sparkStatus() {
  sparkResult.value = pretty(await TkBusinessPublishCenterApi.getSparkStatus(accountId.value!, sparkItemId.value))
}

async function sparkDelete() {
  await ElMessageBox.confirm('确认删除该视频的广告授权码？', '删除确认', { type: 'warning' })
  sparkResult.value = pretty(await TkBusinessPublishCenterApi.deleteSparkAuthorize(accountId.value!, sparkItemId.value))
  message.success('已删除授权码')
}

async function loadSparkRecommend() {
  const data = await TkBusinessPublishCenterApi.recommendSparkVideos(accountId.value!)
  sparkResult.value = pretty(data)
  const list = officialList(data, ['videos', 'list', 'recommendations'])
  sparkRecommend.value = list
  sparkRecommendKeys.value = list[0] ? Object.keys(list[0]) : []
}

async function loadTto() {
  ttoInfo.value = await TkBusinessPublishCenterApi.getTtoPrerequisites()
}

async function joinCampaign() {
  ttoResult.value = pretty(await TkBusinessPublishCenterApi.joinCampaign(accountId.value!, inviteLink.value))
  message.success('已提交加入活动')
}

async function linkVideo() {
  ttoResult.value = pretty(
    await TkBusinessPublishCenterApi.linkCampaignVideo(accountId.value!, inviteLink.value, ttoVideoId.value)
  )
  message.success('已提交把视频挂到活动')
}

function goAttachPublish() {
  router.push({ name: 'TkVideoPublishCenter' })
}

onMounted(() => {
  window.addEventListener('message', onAuthMessage)
  loadAccounts()
  loadTto()
  loadReadyVideos()
})

onUnmounted(() => {
  window.removeEventListener('message', onAuthMessage)
})
</script>

<style scoped>
.biz-center {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.page-head {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  align-items: flex-start;
}
.page-title {
  margin: 0 0 6px;
  font-size: 20px;
}
.page-sub,
.muted {
  color: #64748b;
  line-height: 1.6;
  margin: 0;
}
.head-actions,
.toolbar,
.card-head,
.account-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.account-select {
  width: 280px;
}
.scope-wrap {
  word-break: break-all;
  color: #475569;
  font-size: 12px;
}
.json-block,
.json-value {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 12px;
  line-height: 1.5;
}
.json-block {
  background: #f8fafc;
  padding: 12px;
  border-radius: 6px;
}
.section-title {
  margin: 20px 0 10px;
  font-size: 16px;
}
.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}
.publish-form {
  max-width: 920px;
}
.mt-16px {
  margin-top: 16px;
}
.mb-12px {
  margin-bottom: 12px;
}
</style>