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
            <el-option v-for="item in selectableAccounts" :key="item.id" :label="accountLabel(item)" :value="item.id" />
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
            <el-table-column label="授权状态" width="110">
              <template #default="{ row }">{{ formatAuthStatus(row.authStatus) }}</template>
            </el-table-column>
            <el-table-column label="Token 状态" width="120">
              <template #default="{ row }">{{ formatTokenStatus(row.tokenStatus) }}</template>
            </el-table-column>
            <el-table-column label="权限范围" min-width="220">
              <template #default="{ row }">
                <div class="scope-wrap">{{ formatScopes(row.scopes) }}</div>
              </template>
            </el-table-column>
            <el-table-column label="Access Token 到期" width="170">
              <template #default="{ row }">{{ formatTimestamp(row.accessTokenExpireTime) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="280" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="selectAndLoadProfile(row)">资料与洞察</el-button>
                <el-button link type="primary" @click="loadTokenInfo(row.id)">查看授权权限</el-button>
                <el-button link type="danger" @click="unbindAccount(row)" v-hasPermi="['tk:tiktok-account:update']">解绑</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!accountLoading && !accounts.length" description="还没有商务发布授权账号。请先点右上角「商务发布授权」。" />

          <el-row :gutter="16" class="mt-16px" v-if="profile">
            <el-col :span="12">
              <el-card shadow="never">
                <template #header>账号资料</template>
                <p v-if="profileView.error" class="official-error">{{ profileView.error }}</p>
                <div v-if="profileView.avatar" class="profile-hero">
                  <el-avatar :src="profileView.avatar" :size="56" />
                </div>
                <el-descriptions v-if="profileView.rows.length" :column="1" border size="small">
                  <el-descriptions-item v-for="item in profileView.rows" :key="item.label" :label="item.label">
                    <a v-if="item.href" :href="item.href" target="_blank" rel="noopener">{{ item.text }}</a>
                    <span v-else>{{ item.text }}</span>
                  </el-descriptions-item>
                </el-descriptions>
                <el-table v-if="profileView.series.columns.length" :data="profileView.series.rows" size="small" class="mt-12px" stripe>
                  <el-table-column v-for="col in profileView.series.columns" :key="col.key" :prop="col.key" :label="col.label" min-width="110" />
                </el-table>
                <el-collapse v-if="profileView.others.length" class="mt-12px">
                  <el-collapse-item title="其他信息">
                    <el-descriptions :column="1" border size="small">
                      <el-descriptions-item v-for="item in profileView.others" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
                    </el-descriptions>
                  </el-collapse-item>
                </el-collapse>
              </el-card>
            </el-col>
            <el-col :span="12">
              <el-card shadow="never">
                <template #header>
                  <div class="card-head">
                    <span>账号洞察</span>
                    <div>
                      <el-date-picker v-model="insightRange" type="daterange" value-format="YYYY-MM-DD" start-placeholder="开始" end-placeholder="结束" size="small" class="!w-240px" />
                      <el-button size="small" class="ml-8px" :disabled="!accountId" @click="loadInsights">查询</el-button>
                    </div>
                  </div>
                </template>
                <p v-if="insightView.error" class="official-error">{{ insightView.error }}</p>
                <div v-if="insightView.metrics.length" class="metric-grid">
                  <div v-for="item in insightView.metrics" :key="item.label" class="metric-card">
                    <div class="metric-label">{{ item.label }}</div>
                    <div class="metric-value">{{ item.text }}</div>
                  </div>
                </div>
                <el-table v-if="insightView.series.columns.length" :data="insightView.series.rows" size="small" class="mt-12px" stripe>
                  <el-table-column v-for="col in insightView.series.columns" :key="col.key" :prop="col.key" :label="col.label" min-width="110" />
                </el-table>
                <el-descriptions v-if="insightView.rows.length" :column="1" border size="small" class="mt-12px">
                  <el-descriptions-item v-for="item in insightView.rows" :key="item.label" :label="item.label">
                    <a v-if="item.href" :href="item.href" target="_blank" rel="noopener">{{ item.text }}</a>
                    <span v-else>{{ item.text }}</span>
                  </el-descriptions-item>
                </el-descriptions>
                <el-collapse v-if="insightView.others.length" class="mt-12px">
                  <el-collapse-item title="其他信息">
                    <el-descriptions :column="1" border size="small">
                      <el-descriptions-item v-for="item in insightView.others" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
                    </el-descriptions>
                  </el-collapse-item>
                </el-collapse>
                <el-empty v-if="!insightView.error && !insightView.metrics.length && !insightView.rows.length && !insightView.series.columns.length" description="选择账号后查询洞察。官方默认日期为最近 7 天（不含当天），最长回溯 60 天。只展示官方实际返回的字段，不编造指标。" />
              </el-card>
            </el-col>
          </el-row>
          <el-card v-if="tokenInfo" shadow="never" class="mt-16px">
            <template #header>授权权限</template>
            <p v-if="tokenView.error" class="official-error">{{ tokenView.error }}</p>
            <el-descriptions v-if="tokenView.rows.length" :column="1" border size="small">
              <el-descriptions-item v-for="item in tokenView.rows" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
            </el-descriptions>
            <el-collapse v-if="tokenView.others.length" class="mt-12px">
              <el-collapse-item title="其他信息">
                <el-descriptions :column="1" border size="small">
                  <el-descriptions-item v-for="item in tokenView.others" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
                </el-descriptions>
              </el-collapse-item>
            </el-collapse>
          </el-card>
        </el-tab-pane>

        <el-tab-pane label="发布" name="publish">
          <el-alert type="info" :closable="false" class="mb-12px" title="此块是商务 Organic 纯发布，不依赖品牌 TCM，也不会把内容标为付费合作或宣传内容，更不会传活动邀请链接。视频/图片地址必须在已验证前缀 https://tkpublish.fnn.net.cn/ 下。发到草稿箱需要「上传到草稿」权限；直接发布需要「直接发布」权限。" />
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
              <el-upload :disabled="!accountId || uploading || publishing" :show-file-list="false" :http-request="uploadVideoFile" accept="video/mp4,video/quicktime,video/webm">
                <el-button :loading="uploading">上传到已验证域名</el-button>
              </el-upload>
              <div v-if="publishForm.videoUrl" class="muted mt-6px">{{ publishForm.videoUrl }}</div>
            </el-form-item>
            <el-form-item v-if="publishForm.mediaType === 'VIDEO' && videoSource === 'url'" label="已验证视频地址">
              <el-input v-model="publishForm.videoUrl" placeholder="https://tkpublish.fnn.net.cn/..." />
            </el-form-item>
            <el-form-item v-if="publishForm.mediaType === 'PHOTO'" label="图文图片">
              <el-upload multiple :show-file-list="true" :http-request="uploadPhotoFile" accept="image/jpeg,image/webp">
                <el-button :loading="uploading">上传图片（最多 35 张）</el-button>
              </el-upload>
              <div class="muted">已选 {{ publishForm.photoImages.length }} 张，封面索引 {{ publishForm.photoCoverIndex }}。官方图文仅支持 JPG、JPEG 或 WebP，不支持 PNG。</div>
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
            <template v-if="!publishForm.draft">
              <el-form-item label="作品可见范围" :required="publishForm.mediaType === 'PHOTO'">
                <el-select v-if="publishForm.mediaType === 'PHOTO'" v-model="postChoices.privacyLevel" clearable
                  :loading="settingsLoading" :disabled="!postOptions.privacyLevels.length" placeholder="选择可见范围" class="!w-220px">
                  <el-option v-for="level in postOptions.privacyLevels" :key="level" :label="PRIVACY_LABELS[level]" :value="level" />
                </el-select>
                <span v-else>所有人（公开视频）</span>
              </el-form-item>
              <el-form-item label="作品互动">
                <el-checkbox v-model="postChoices.comment" :disabled="settingsLoading || !postOptions.comment">允许评论</el-checkbox>
                <template v-if="publishForm.mediaType === 'VIDEO'">
                  <el-checkbox v-model="postChoices.duet" :disabled="settingsLoading || !postOptions.duet">允许合拍</el-checkbox>
                  <el-checkbox v-model="postChoices.stitch" :disabled="settingsLoading || !postOptions.stitch">允许拼接</el-checkbox>
                </template>
              </el-form-item>
            </template>
            <el-form-item v-if="settingsError">
              <span class="official-error" role="status">未能获取账号发布限制，请刷新后重试。</span>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="publishing" :disabled="!accountId || uploading || (!publishForm.draft && (!settingsReady || settingsLoading))" @click="submitPublish" v-hasPermi="['tk:business-publish-center:create']">开始发布</el-button>
              <el-button @click="loadSettings" :loading="settingsLoading" :disabled="!accountId">刷新账号限制</el-button>
            </el-form-item>
          </el-form>
          <el-card v-if="videoSettings" shadow="never" class="mt-12px">
            <template #header>账号隐私与互动限制</template>
            <p v-if="settingsView.error" class="official-error">{{ settingsView.error }}</p>
            <el-descriptions v-if="settingsView.rows.length" :column="1" border size="small">
              <el-descriptions-item v-for="item in settingsView.rows" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
            </el-descriptions>
            <el-collapse v-if="settingsView.others.length" class="mt-12px">
              <el-collapse-item title="其他信息">
                <el-descriptions :column="1" border size="small">
                  <el-descriptions-item v-for="item in settingsView.others" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
                </el-descriptions>
              </el-collapse-item>
            </el-collapse>
          </el-card>
          <h3 class="section-title">发布记录</h3>
          <el-table :data="publishRecords" v-loading="recordLoading" stripe>
            <el-table-column label="时间" width="170">
              <template #default="{ row }">{{ formatTimestamp(row.createTime) }}</template>
            </el-table-column>
            <el-table-column label="类型" width="80" prop="mediaType" />
            <el-table-column label="草稿" width="70">
              <template #default="{ row }">{{ row.draftFlag ? '是' : '否' }}</template>
            </el-table-column>
            <el-table-column label="发布任务 ID" min-width="180" prop="shareId" />
            <el-table-column label="状态" width="140">
              <template #default="{ row }">{{ formatOfficialStatus(row.officialStatus) }}</template>
            </el-table-column>
            <el-table-column label="官方信息" min-width="220">
              <template #default="{ row }">{{ officialInfoText(row) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="120">
              <template #default="{ row }">
                <el-button link type="primary" :disabled="!row.id && !row.shareId" @click="pollRecord(row)">轮询状态</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="作品与数据" name="videos">
          <div class="toolbar">
            <el-button type="primary" :disabled="!accountId" @click="loadVideos()">拉取作品列表</el-button>
            <span class="muted">只展示官方返回的播放、点赞、评论、分享等字段，不编造指标。</span>
          </div>
          <el-table :data="videos" v-loading="videoLoading" stripe>
            <el-table-column label="封面" width="90">
              <template #default="{ row }">
                <el-image v-if="row.thumbnail_url" :src="row.thumbnail_url" style="width:56px;height:72px" fit="cover" />
              </template>
            </el-table-column>
            <el-table-column label="作品 ID" width="180" prop="item_id" />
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
            <el-input v-model="commentVideoId" placeholder="作品 ID" class="!w-280px" />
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
              <span v-if="commentImage?.image_uri" class="muted ml-8px">已上传评论图片</span>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :disabled="!accountId || !commentVideoId" @click="submitComment" v-hasPermi="['tk:business-publish-center:create']">发送</el-button>
            </el-form-item>
          </el-form>
          <el-table :data="comments" v-loading="commentLoading" stripe>
            <el-table-column label="评论 ID" width="180" prop="comment_id" />
            <el-table-column label="内容" min-width="200" prop="text" show-overflow-tooltip />
            <el-table-column label="点赞" width="80" prop="likes" />
            <el-table-column label="状态" width="100">
              <template #default="{ row }">{{ formatCommentStatus(row.status) }}</template>
            </el-table-column>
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
            <el-input v-model="discoverQuery" placeholder="搜索词" class="!w-240px ml-8px" />
            <el-button :disabled="!accountId || !discoverQuery" @click="loadRecommendKeywords">推荐搜索词</el-button>
          </div>
          <el-row :gutter="16">
            <el-col :span="12">
              <el-card shadow="never">
                <template #header>热搜词</template>
                <el-tag v-for="word in trendingWords" :key="word" class="mr-8px mb-8px" @click="discoverQuery = word">{{ word }}</el-tag>
                <el-empty v-if="!trendingWords.length" description="选择商务账号后查询" />
              </el-card>
            </el-col>
            <el-col :span="12">
              <el-card shadow="never">
                <template #header>推荐搜索词</template>
                <el-tag v-for="word in recommendWords" :key="word" class="mr-8px mb-8px">{{ word }}</el-tag>
                <el-empty v-if="!recommendWords.length" description="输入搜索词后查询" />
              </el-card>
            </el-col>
          </el-row>
        </el-tab-pane>

        <el-tab-pane label="Spark 授权" name="spark">
          <el-alert type="warning" :closable="false" class="mb-12px" title="只做已发布自然视频的广告授权（授权开关、授权码、状态、删除和推荐素材），不接入广告投放后台，也不安装 Marketing API 插件。" />
          <el-form inline>
            <el-form-item label="作品 ID">
              <el-input v-model="sparkItemId" placeholder="作品 ID" class="!w-240px" />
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
          <el-card v-if="sparkResult" shadow="never" class="mb-12px">
            <template #header>Spark 授权结果</template>
            <p v-if="sparkView.error" class="official-error">{{ sparkView.error }}</p>
            <el-descriptions v-if="sparkView.rows.length" :column="1" border size="small">
              <el-descriptions-item v-for="item in sparkView.rows" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
            </el-descriptions>
            <el-collapse v-if="sparkView.others.length" class="mt-12px">
              <el-collapse-item title="其他信息">
                <el-descriptions :column="1" border size="small">
                  <el-descriptions-item v-for="item in sparkView.others" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
                </el-descriptions>
              </el-collapse-item>
            </el-collapse>
          </el-card>
          <el-table v-if="sparkRecommend.length" :data="sparkRecommend" stripe>
            <el-table-column v-for="key in sparkRecommendKeys" :key="key" :label="fieldLabel(key)" :prop="key" min-width="120" show-overflow-tooltip />
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="TikTok One" name="tto">
          <el-alert :type="ttoReady ? 'success' : 'warning'" :closable="false" class="mb-12px">
            <div>{{ ttoHint }}</div>
          </el-alert>
          <el-form label-width="130px" class="mt-12px">
            <el-form-item label="官方邀请链接">
              <div class="flex flex-wrap gap-8px w-full min-w-0">
                <el-select v-model="ttoInviteId" filterable clearable placeholder="选择已保存的邀请链接"
                  :loading="ttoInvitesLoading" class="w-full max-w-560px">
                  <el-option v-for="invite in ttoInvites" :key="invite.id" :value="invite.id" :label="ttoInviteLabel(invite)">
                    <span :title="ttoInviteLabel(invite)">{{ ttoInviteLabel(invite) }}</span>
                  </el-option>
                </el-select>
                <el-button :disabled="ttoInvitesLoading" @click="openTtoInviteDialog()" v-hasPermi="['tk:business-publish-center:create']">
                  <Icon icon="ep:plus" class="mr-4px" />添加邀请
                </el-button>
                <el-button v-if="selectedTtoInvite" :disabled="ttoInvitesLoading" @click="openTtoInviteDialog(selectedTtoInvite)" v-hasPermi="['tk:business-publish-center:create']">编辑备注</el-button>
              </div>
            </el-form-item>
            <el-form-item label="达人加入状态">
              <div class="flex flex-wrap items-center gap-8px">
                <el-tag :type="ttoJoinTag" class="tto-join-status">{{ ttoJoinLabel }}</el-tag>
                <el-tooltip content="刷新加入状态">
                  <el-button aria-label="刷新加入状态" :loading="ttoJoinLoading" :disabled="!accountId || !ttoInviteId || ttoJoining || ttoVerifying" @click="loadTtoJoinState">
                    <Icon icon="ep:refresh" />
                  </el-button>
                </el-tooltip>
                <el-button v-if="checkPermi(['tk:video-publish-center:query'])" :loading="ttoVerifying"
                  :disabled="!accountId || !ttoInviteId || ttoJoinLoading || ttoJoining"
                  @click="verifyTtoJoin" v-hasPermi="['tk:business-publish-center:query']">核验加入状态</el-button>
                <el-button type="primary" :loading="ttoJoining"
                  :disabled="!accountId || !ttoInviteId || ttoJoinLoading || ttoVerifying || !ttoJoinState || ttoJoined"
                  @click="joinCampaign" v-hasPermi="['tk:business-publish-center:create']">达人加入活动</el-button>
              </div>
              <div v-if="ttoJoinCheck" class="w-full text-13px leading-5 text-gray-600" aria-live="polite">{{ ttoJoinCheck }}</div>
              <div v-if="!ttoJoinLoading && (ttoJoinState === 'JOIN_FAILED' || ttoJoinDetail?.ongoingCollabs)"
                class="w-full break-all text-13px leading-5 text-gray-600" aria-live="polite">
                <div>{{ ttoJoinDetail?.reason || '本次未记录详细原因' }}</div>
                <div v-if="ttoJoinDetail?.requestId">请求号：{{ ttoJoinDetail.requestId }}</div>
                <div v-if="ttoJoinDetail?.attemptedAt">尝试时间：{{ formatTimestamp(ttoJoinDetail.attemptedAt) }}</div>
              </div>
            </el-form-item>
            <el-form-item label="视频 ID">
              <el-input v-model="ttoVideoId" placeholder="要挂到活动的已发布视频 ID" class="!w-320px" />
              <el-button class="ml-8px" type="primary" :loading="ttoLinking" :disabled="!ttoJoined || !ttoVideoId.trim()" @click="linkVideo" v-hasPermi="['tk:business-publish-center:create']">把视频挂到活动</el-button>
            </el-form-item>
            <el-form-item>
              <el-radio-group v-model="ttoSource">
                <el-radio-button label="READY">系统成片</el-radio-button>
                <el-radio-button label="UPLOAD">本地上传</el-radio-button>
              </el-radio-group>
            </el-form-item>
            <el-form-item v-if="ttoSource === 'READY'" label="系统成片">
              <el-select v-model="ttoGenerationId" filterable clearable placeholder="选择系统成片">
                <el-option v-for="item in readyVideos" :key="item.generationTaskId" :label="readyLabel(item)" :value="item.generationTaskId" :disabled="!item.publicUrl" />
              </el-select>
            </el-form-item>
            <el-form-item v-else label="本地视频">
              <el-upload :disabled="ttoUploading || ttoSubmitting" :show-file-list="false" :http-request="uploadTtoVideo" accept=".mp4,.mov,.webm">
                <el-button :loading="ttoUploading"><Icon icon="ep:upload" class="mr-4px" />选择视频</el-button>
              </el-upload>
              <span class="ml-8px break-all">{{ ttoFileName }}</span>
              <div v-if="ttoUploading || ttoUploadFailed" class="w-full flex flex-wrap items-center gap-8px mt-8px">
                <el-progress :percentage="ttoUploadPercent" :status="ttoUploadFailed ? 'exception' : undefined" class="w-180px max-w-full" />
                <span v-if="ttoUploadFailed">上传未完成</span>
                <el-button v-if="ttoUploadFailed" link type="primary" @click="retryTtoUpload">重试</el-button>
                <el-button link @click="clearTtoUpload()">取消上传</el-button>
              </div>
            </el-form-item>
            <el-form-item label="视频文案">
              <el-input v-model="ttoCaption" type="textarea" maxlength="4000" :rows="2" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="ttoSubmitting" :disabled="!ttoJoined || ttoUploading || (ttoSource === 'READY' ? !ttoGenerationId : !ttoUploadedUrl)" @click="submitTtoPublish" v-hasPermi="['tk:business-publish-center:create']">发布并挂载</el-button>
            </el-form-item>
          </el-form>
          <el-dialog v-model="ttoInviteDialog" :title="ttoEditInviteId ? '编辑邀请备注' : '添加官方邀请'"
            width="min(540px, calc(100vw - 32px))" append-to-body :close-on-click-modal="false"
            :close-on-press-escape="!ttoInviteBusy" :show-close="!ttoInviteBusy">
            <el-form label-position="top" @submit.prevent>
              <el-form-item v-if="!ttoEditInviteId" label="邀请海报">
                <el-upload accept=".png,.jpg,.jpeg" :show-file-list="false" :disabled="ttoInviteBusy" :http-request="decodeTtoPoster">
                  <el-button :loading="ttoDecoding" :disabled="ttoInviteSaving"><Icon icon="ep:upload" class="mr-4px" />上传 PNG / JPG</el-button>
                </el-upload>
              </el-form-item>
              <el-form-item label="邀请链接">
                <el-select v-if="ttoDecodedLinks.length > 1" v-model="ttoInviteDraft.inviteLink" placeholder="选择识别到的邀请链接" class="w-full mb-8px" :disabled="ttoInviteBusy">
                  <el-option v-for="link in ttoDecodedLinks" :key="link" :value="link" :label="link" />
                </el-select>
                <el-input v-if="ttoDecodedLinks.length <= 1 || ttoInviteDraft.inviteLink" v-model="ttoInviteDraft.inviteLink"
                  type="textarea" :rows="2" :readonly="Boolean(ttoEditInviteId) || ttoDecodedLinks.length > 1"
                  :disabled="ttoInviteBusy" maxlength="2048" placeholder="粘贴官方邀请链接" />
              </el-form-item>
              <el-form-item label="备注">
                <el-input v-model="ttoInviteDraft.remark" :disabled="ttoInviteBusy" maxlength="200" show-word-limit placeholder="例如：品牌名或项目名" />
              </el-form-item>
            </el-form>
            <template #footer>
              <el-button :disabled="ttoInviteBusy" @click="ttoInviteDialog = false">取消</el-button>
              <el-button type="primary" :loading="ttoInviteSaving" :disabled="ttoDecoding || !ttoInviteDraft.inviteLink.trim()" @click="saveTtoInvite">保存</el-button>
            </template>
          </el-dialog>
          <el-table :data="ttoHistory" v-loading="ttoHistoryLoading" empty-text="暂无发布并挂载记录">
            <el-table-column label="提交时间" min-width="170"><template #default="{ row }">{{ formatTimestamp(row.createdAt) }}</template></el-table-column>
            <el-table-column label="达人加入" min-width="100"><template #default="{ row }">{{ ttoStateLabel(row.joinStatus) }}</template></el-table-column>
            <el-table-column label="发布状态" min-width="120"><template #default="{ row }">{{ ttoStateLabel(row.publishStatus || row.state) }}</template></el-table-column>
            <el-table-column label="项目关联" min-width="140"><template #default="{ row }">
              <el-tooltip :disabled="!row.campaignId && !row.verifiedAt" :content="[row.campaignId, row.verifiedAt ? formatTimestamp(row.verifiedAt) : ''].filter(Boolean).join(' · ')">
                <span>{{ ttoStateLabel(row.associationStatus) }}</span>
              </el-tooltip>
            </template></el-table-column>
            <el-table-column label="网页锚点" min-width="130"><template #default="{ row }">
              <el-tooltip :disabled="row.anchorStatus !== 'APPROVED'" content="已通过 TikTok 审核，尚未验证观众端是否展示">
                <span>{{ ttoStateLabel((row.anchorStatus === 'UNKNOWN' ? 'UNKNOWN_ANCHOR' : row.anchorStatus) || (row.state === 'PUBLISH_COMPLETE' ? 'UNKNOWN_ANCHOR' : undefined)) }}</span>
              </el-tooltip>
            </template></el-table-column>
            <el-table-column prop="postIds" label="作品 ID" min-width="150" show-overflow-tooltip />
            <el-table-column prop="error" label="异常" min-width="150" show-overflow-tooltip />
            <el-table-column label="操作" width="96"><template #default="{ row }"><el-button link type="primary" :loading="ttoRefreshing === row.id" :disabled="!['IN_FLIGHT', 'PROCESSING'].includes(row.state)" @click="refreshTtoPublish(row.id)"><Icon icon="ep:refresh" />刷新</el-button></template></el-table-column>
          </el-table>
          <el-card v-if="ttoResult" shadow="never" class="mt-12px">
            <template #header>TikTok One 结果</template>
            <p v-if="ttoView.error" class="official-error">{{ ttoView.error }}</p>
            <el-descriptions v-if="ttoView.rows.length" :column="1" border size="small">
              <el-descriptions-item v-for="item in ttoView.rows" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
            </el-descriptions>
            <el-collapse v-if="ttoView.others.length" class="mt-12px">
              <el-collapse-item title="其他信息">
                <el-descriptions :column="1" border size="small">
                  <el-descriptions-item v-for="item in ttoView.others" :key="item.label" :label="item.label">{{ item.text }}</el-descriptions-item>
                </el-descriptions>
              </el-collapse-item>
            </el-collapse>
          </el-card>
        </el-tab-pane>
        <el-tab-pane label="项目入口" name="project-entry" lazy>
          <TiktokProjectEntry :account="projectEntryAccount" :videos="readyVideos" />
        </el-tab-pane>
      </el-tabs>
    </ContentWrap>

    <el-dialog v-model="authQrVisible" title="商务发布授权" width="480px" destroy-on-close @closed="authAuthorizeUrl = ''">
      <div class="auth-qr-box">
        <p class="auth-qr-steps">请用<strong>已经登录要授权的那个 TikTok 账号</strong>的手机，扫描下面的二维码。扫码后会打开 <strong>TikTok 官方授权页</strong>，请在手机上确认并同意权限。</p>
        <p class="muted">授权完成后，回到这台电脑，点击「我已完成授权」，我们会重新查询账号是否已授权。这不是我们自己的登录接口，也不会绕过官方授权页。</p>
        <div class="auth-qr-canvas">
          <Qrcode v-if="authAuthorizeUrl" :text="authAuthorizeUrl" :width="240" />
        </div>
        <p class="muted">如果手机扫不了码，可以点「在电脑上打开授权页」，用当前浏览器完成同样的官方授权。</p>
      </div>
      <template #footer>
        <el-button @click="authQrVisible = false">关闭</el-button>
        <el-button @click="openAuthorizeInBrowser">在电脑上打开授权页</el-button>
        <el-button type="primary" :loading="accountLoading" @click="confirmAuthorizeDone">我已完成授权</el-button>
      </template>
    </el-dialog>
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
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
  type TkBusinessCenterTtoPrerequisiteVO,
  type TkBusinessAttachTask,
  type TkTtoSavedInvite,
  type TkTtoJoinDetail,
  type TkTtoJoinVerification,
  type TkTtoJoinState
} from '@/api/tk/businessPublishCenter'
import { Qrcode } from '@/components/Qrcode'
import { checkPermi } from '@/utils/permission'
import TiktokProjectEntry from './components/TiktokProjectEntry.vue'
import { putTtoPart, TTO_MAX_BYTES, uploadTtoParts } from './ttoOssUpload.mjs'

defineOptions({ name: 'TkBusinessPublishCenter' })

const message = useMessage()
const activeTab = ref('account')
const accountId = ref<number>()
const accounts = ref<TkTiktokBusinessAccountVO[]>([])
const projectEntryAccount = computed(() => accounts.value.find(item => item.id === accountId.value))
const accountLoading = ref(false)
const profile = ref<any>()
const insights = ref<any>()
const tokenInfo = ref<any>()
const insightRange = ref<string[]>()
const authQrVisible = ref(false)
const authAuthorizeUrl = ref('')

const publishForm = reactive<TkBusinessCenterPublishReq & { photoImages: string[]; hashtags: string[] }>({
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
const videoSettings = ref<any>()
const settingsLoading = ref(false)
const settingsError = ref(false)
let settingsRequest = 0
const postChoices = reactive({ privacyLevel: undefined as string | undefined, comment: false, duet: false, stitch: false })
const postOptions = computed(() => centerPostOptions(videoSettings.value))
const settingsReady = computed(() => postOptions.value.ready)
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
const sparkResult = ref<any>()
const sparkRecommend = ref<any[]>([])
const sparkRecommendKeys = ref<string[]>([])

const ttoInfo = ref<TkBusinessCenterTtoPrerequisiteVO>()
const ttoInvites = ref<TkTtoSavedInvite[]>([])
const ttoInvitesLoading = ref(false)
const ttoInviteId = ref<string>()
const selectedTtoInvite = computed(() => ttoInvites.value.find((invite) => invite.id === ttoInviteId.value))
const ttoInviteDialog = ref(false)
const ttoEditInviteId = ref<string>()
const ttoInviteDraft = reactive({ inviteLink: '', remark: '' })
const ttoDecodedLinks = ref<string[]>([])
const ttoDecoding = ref(false)
const ttoInviteSaving = ref(false)
const ttoInviteBusy = computed(() => ttoDecoding.value || ttoInviteSaving.value)
const ttoJoinLoading = ref(false)
const ttoJoinState = ref<TkTtoJoinState>()
const ttoJoinDetail = ref<TkTtoJoinDetail>()
const ttoVerifying = ref(false)
const ttoJoinCheck = ref('')
const ttoJoining = ref(false)
const ttoLinking = ref(false)
let ttoJoinRequest = 0
const ttoJoined = computed(() => !ttoJoinLoading.value && ttoJoinState.value === 'JOINED_CONFIRMED')
const ttoJoinLabel = computed(() => {
  if (!accountId.value || !ttoInviteId.value) return '请选择达人账号和邀请链接'
  if (ttoJoinLoading.value) return '查询中'
  switch (ttoJoinState.value) {
    case 'JOINED_CONFIRMED':
      switch (ttoJoinDetail.value?.source) {
        case 'MANUAL': return '已加入（人工确认）'
        case 'OFFICIAL': return '已加入（官方确认）'
        default: return '已加入（历史记录）'
      }
    case 'NEEDS_JOIN': return '需要加入本项目（ClipForge 暂无确认记录）'
    case 'JOIN_FAILED': return '加入失败'
    case 'UNKNOWN': return ttoJoinDetail.value?.ongoingCollabs ? '已有合作，待核对本项目' : '结果待核对'
    default: return '状态查询失败'
  }
})
const ttoJoinTag = computed(() => ttoJoined.value ? 'success' : ttoJoinState.value === 'JOIN_FAILED' ? 'danger' : 'info')
const ttoVideoId = ref('')
const ttoSource = ref<'READY' | 'UPLOAD'>('READY')
const ttoGenerationId = ref<number>()
const ttoUploadedUrl = ref('')
const ttoFileName = ref('')
const ttoCaption = ref('')
const ttoSubmitting = ref(false)
const ttoUploading = ref(false)
const ttoUploadFailed = ref(false)
const ttoUploadPercent = ref(0)
let ttoUpload: { file: File; account: number; id?: string; abort: AbortController } | undefined
let businessVideoUpload: AbortController | undefined
const ttoHistory = ref<TkBusinessAttachTask[]>([])
const ttoHistoryLoading = ref(false)
const ttoRefreshing = ref('')
let ttoHistoryRequest = 0
const ttoResult = ref<any>()

const ttoReady = computed(() => !!ttoInfo.value?.officialInviteReady)
const ttoHint = computed(() => {
  if (!ttoInfo.value) return '正在检查品牌 TCM 前置条件…'
  return [ttoInfo.value.blockedReason, ttoInfo.value.hint].filter(Boolean).join(' ')
})


const profileView = computed(() => presentOfficial(profile.value, { preferMetrics: false }))
const insightView = computed(() => presentOfficial(insights.value, { preferMetrics: true }))
const tokenView = computed(() => presentOfficial(tokenInfo.value, { preferMetrics: false }))
const settingsView = computed(() => presentOfficial(videoSettings.value, { preferMetrics: false, settings: true }))
const sparkView = computed(() => presentOfficial(sparkResult.value, { preferMetrics: false }))
const ttoView = computed(() => presentOfficial(ttoResult.value, { preferMetrics: false }))

const ENVELOPE_KEYS = new Set(['code', 'message', 'request_id', 'requestId', 'log_id', 'logid', 'X-Tt-Logid'])
const DATE_KEYS = new Set(['date', 'day', 'stat_time', 'stat_date', 'dt'])

const FIELD_LABELS: Record<string, string> = {
  display_name: '显示名称',
  username: '用户名',
  profile_image: '头像',
  profile_deep_link: '主页链接',
  bio_description: '简介',
  is_verified: '认证状态',
  is_business_account: '是否企业账号',
  has_advanced_access: '是否高级权限',
  following_count: '关注',
  followers_count: '粉丝',
  total_likes: '获赞',
  videos_count: '作品数',
  video_views: '播放',
  unique_video_views: '独立播放',
  profile_views: '主页访问',
  likes: '点赞',
  comments: '评论',
  shares: '分享',
  favorites: '收藏',
  reach: '覆盖人数',
  phone_number_clicks: '电话点击',
  lead_submissions: '线索提交',
  app_download_clicks: '应用下载点击',
  bio_link_clicks: '简介链接点击',
  email_clicks: '邮箱点击',
  address_clicks: '地址点击',
  daily_total_followers: '每日粉丝变化',
  daily_new_followers: '每日新增粉丝',
  daily_lost_followers: '每日流失粉丝',
  audience_activity: '每小时粉丝活跃',
  engaged_audience: '每日互动人数',
  audience_ages: '粉丝年龄分布',
  audience_genders: '粉丝性别分布',
  audience_countries: '粉丝国家/地区分布',
  audience_cities: '粉丝城市分布',
  comment_disabled: '评论',
  duet_disabled: '合拍（Duet）',
  stitch_disabled: '拼接（Stitch）',
  privacy_level_options: '可选可见范围',
  privacy_level: '可见范围',
  max_video_post_duration_sec: '最长视频时长（秒）',
  scope: '权限范围',
  scopes: '权限范围',
  granted_scopes: '已授权范围',
  expire_at: '到期时间',
  expires_in: '有效期（秒）',
  expires_at: '到期时间',
  expire_in: '有效期（秒）',
  expire_time: '到期时间',
  expiration: '到期时间',
  auth_code: '授权码',
  auth_code_expire_time: '授权码到期时间',
  authorization_days: '授权天数',
  status: '状态',
  item_id: '作品 ID',
  video_id: '作品 ID',
  share_id: '发布任务 ID',
  publish_id: '发布任务 ID',
  media_type: '作品类型',
  caption: '文案',
  create_time: '创建时间',
  video_duration: '时长（秒）',
  thumbnail_url: '封面',
  share_url: '分享链接',
  embed_url: '嵌入链接',
  app_id: '应用 ID',
  client_id: '应用 ID',
  open_id: '账号标识',
  business_id: '商务账号 ID',
  display_timezone: '时区'
}

const AUTH_STATUS_LABELS: Record<string, string> = {
  AUTHORIZED: '已授权',
  UNAUTHORIZED: '未授权',
  REVOKED: '已解除',
  EXPIRED: '已过期'
}

const TOKEN_STATUS_LABELS: Record<string, string> = {
  VALID: '有效',
  EXPIRED: '已过期',
  INVALID: '无效',
  AUTO_REFRESH: '即将自动刷新'
}

const PRIVACY_LABELS: Record<string, string> = {
  PUBLIC_TO_EVERYONE: '所有人',
  MUTUAL_FOLLOW_FRIENDS: '互关好友',
  FOLLOWER_OF_CREATOR: '仅粉丝',
  SELF_ONLY: '仅自己'
}

const SCOPE_LABELS: Record<string, string> = {
  'user.info.basic': '基本资料',
  'video.list': '作品列表',
  'video.publish': '直接发布',
  'video.upload': '上传到草稿',
  'biz.spark.auth': 'Spark 授权',
  'comment.list': '评论列表',
  'comment.manage': '管理评论'
}

const COMMENT_STATUS_LABELS: Record<string, string> = {
  PUBLIC: '公开',
  HIDDEN: '已隐藏',
  DELETED: '已删除',
  VISIBLE: '可见'
}

const OFFICIAL_STATUS_LABELS: Record<string, string> = {
  SUBMITTED: '已提交',
  PROCESSING: '处理中',
  PUBLISHING: '发布中',
  SUCCESS: '成功',
  PUBLISHED: '已发布',
  PUBLISH_COMPLETE: '发布完成',
  FAILED: '失败',
  FAIL: '失败',
  ERROR: '失败'
}

const OFFICIAL_FAIL_REASON_LABELS: Record<string, string> = {
  FILE_FORMAT_CHECK_FAILED: '文件格式校验失败（官方图文仅支持 JPG、JPEG 或 WebP，不支持 PNG）'
}

function fieldLabel(key: string) {
  return FIELD_LABELS[key] || key
}

function formatAuthStatus(value?: string) {
  if (!value) return '—'
  return AUTH_STATUS_LABELS[value] || value
}

function formatTokenStatus(value?: string) {
  if (!value) return '—'
  return TOKEN_STATUS_LABELS[value] || value
}

function formatCommentStatus(value?: string) {
  if (!value) return '—'
  return COMMENT_STATUS_LABELS[String(value).toUpperCase()] || value
}

function formatOfficialStatus(value?: string) {
  if (!value) return '—'
  return OFFICIAL_STATUS_LABELS[String(value).toUpperCase()] || value
}

function formatOfficialFailReason(value?: string) {
  if (!value) return ''
  return OFFICIAL_FAIL_REASON_LABELS[String(value).toUpperCase()] || value
}

function officialInfoText(row: { officialStatus?: string; officialMessage?: string; failReason?: string }) {
  const failed = /FAIL|ERROR/i.test(String(row?.officialStatus || ''))
  if (failed && row?.failReason && !/^ok$/i.test(String(row.failReason).trim())) {
    return formatOfficialFailReason(row.failReason)
  }
  const message = row?.officialMessage
  if (failed && message && /^ok$/i.test(String(message).trim()) && row?.failReason) {
    return formatOfficialFailReason(row.failReason)
  }
  return message || '—'
}

function formatPrivacy(value: any) {
  return privacyLevelValues(value)
    .map((level) => PRIVACY_LABELS[level] || level).join('、') || '—'
}

function privacyLevelValues(value: unknown): string[] {
  const levels = Array.isArray(value) ? value : typeof value === 'string' ? value.split(/[,;，；]/) : []
  return levels.map((item) => String(item ?? '').trim()).filter(Boolean)
}

function centerPostOptions(payload: any) {
  const data = officialPayloadData(payload)
  const ready = Boolean(data && typeof data === 'object' && !Array.isArray(data) && !officialError(payload))
  const allowed = (value: unknown) => value === false || value === 'false'
  return {
    ready,
    privacyLevels: ready ? [...new Set(privacyLevelValues(data.privacy_level_options))]
      .filter((level) => Object.prototype.hasOwnProperty.call(PRIVACY_LABELS, level)) : [],
    comment: ready && allowed(data.comment_disabled),
    duet: ready && allowed(data.duet_disabled),
    stitch: ready && allowed(data.stitch_disabled)
  }
}

function centerPostPayload(mediaType: string | undefined, draft: boolean | undefined, choices: typeof postChoices,
  options: ReturnType<typeof centerPostOptions>): Partial<TkBusinessCenterPublishReq> {
  if (draft) return {}
  const disableComment = !(options.comment && choices.comment)
  if (mediaType === 'PHOTO') return { validatePostSettings: true, privacyLevel: choices.privacyLevel, disableComment }
  return { validatePostSettings: true, disableComment, disableDuet: !(options.duet && choices.duet),
    disableStitch: !(options.stitch && choices.stitch) }
}

function splitScopes(raw: any): string[] {
  if (Array.isArray(raw)) return raw.map((item) => String(item)).filter(Boolean)
  if (raw == null || raw === '') return []
  const text = String(raw).trim()
  if (text.startsWith('[')) {
    try {
      const parsed = JSON.parse(text)
      if (Array.isArray(parsed)) return parsed.map((item) => String(item)).filter(Boolean)
    } catch {
      /* fall through */
    }
  }
  return text.split(/[,\s]+/).map((item) => item.trim()).filter(Boolean)
}

function formatScopes(raw: any) {
  const scopes = splitScopes(raw)
  if (!scopes.length) return '—'
  return scopes.map((scope) => SCOPE_LABELS[scope] || scope).join('、')
}

function officialPayloadData(payload: any) {
  if (!payload || typeof payload !== 'object' || Array.isArray(payload)) return payload
  if (payload.data !== undefined && payload.data !== null) return payload.data
  return payload
}

function officialError(payload: any) {
  if (!payload || typeof payload !== 'object' || Array.isArray(payload)) return ''
  const code = payload.code
  if (code === undefined || code === null || code === 0 || code === '0' || String(code).toUpperCase() === 'OK') {
    return ''
  }
  const msg = payload.message || payload.msg
  return msg ? String(msg) : `官方返回错误（code=${code}）`
}

function dateOf(item: any): string | null {
  if (!item || typeof item !== 'object') return null
  for (const key of DATE_KEYS) {
    if (item[key] != null && item[key] !== '') return String(item[key])
  }
  return null
}

function isDailySeries(value: any) {
  return Array.isArray(value) && value.length > 0 && value.every((item) => item && typeof item === 'object' && !Array.isArray(item) && dateOf(item))
}

function seriesColumns(value: any[]) {
  const keys: string[] = []
  for (const item of value) {
    for (const key of Object.keys(item)) {
      if (DATE_KEYS.has(key) || keys.includes(key)) continue
      keys.push(key)
    }
  }
  return keys
}

function formatScalar(key: string, value: any): { text: string; href?: string } {
  if (value == null || value === '') return { text: '—' }
  if (key === 'is_verified') return { text: value === true || value === 'true' ? '已认证' : '未认证' }
  if (key === 'comment_disabled' || key === 'duet_disabled' || key === 'stitch_disabled') {
    return { text: value === true || value === 'true' ? '已关闭' : '允许' }
  }
  if (typeof value === 'boolean' || value === 'true' || value === 'false') {
    return { text: value === true || value === 'true' ? '是' : '否' }
  }
  if (key === 'privacy_level' || key === 'privacy_level_options') return { text: formatPrivacy(value) }
  if (key === 'scope' || key === 'scopes' || key === 'granted_scopes') return { text: formatScopes(value) }
  if (key === 'username') return { text: String(value).startsWith('@') ? String(value) : '@' + value }
  if (key === 'media_type') return { text: String(value).toUpperCase() === 'PHOTO' ? '图文' : String(value).toUpperCase() === 'VIDEO' ? '视频' : String(value) }
  if (key === 'status') return { text: formatCommentStatus(String(value)) }
  if (typeof value === 'string' && /^(https?:)\/\//.test(value)) return { text: value, href: value }
  if (Array.isArray(value)) return { text: value.map((item) => (item == null ? '' : String(item))).filter(Boolean).join('、') || '—' }
  return { text: String(value) }
}

function compactUnknown(value: any): string {
  if (value == null || value === '') return '—'
  if (typeof value !== 'object') return String(value)
  if (Array.isArray(value)) {
    return value
      .map((item) => (item && typeof item === 'object' ? Object.values(item).filter((v) => v != null && v !== '').join(' / ') : String(item ?? '')))
      .filter(Boolean)
      .join('；') || '—'
  }
  return Object.entries(value)
    .filter(([key]) => !ENVELOPE_KEYS.has(key))
    .map(([key, val]) => `${fieldLabel(key)}：${val == null ? '—' : typeof val === 'object' ? compactUnknown(val) : String(val)}`)
    .join('；') || '—'
}

type OfficialRow = { label: string; text: string; href?: string }
type OfficialView = {
  error: string
  avatar?: string
  rows: OfficialRow[]
  metrics: OfficialRow[]
  series: { columns: Array<{ key: string; label: string }>; rows: any[] }
  others: OfficialRow[]
}

function presentOfficial(payload: any, options: { preferMetrics?: boolean; settings?: boolean } = {}): OfficialView {
  const empty: OfficialView = { error: '', rows: [], metrics: [], series: { columns: [], rows: [] }, others: [] }
  if (!payload) return empty
  const error = officialError(payload)
  const raw = officialPayloadData(payload)
  if (raw == null || raw === '') return { ...empty, error }
  if (typeof raw !== 'object' || Array.isArray(raw)) {
    return { ...empty, error, others: raw ? [{ label: '结果', text: compactUnknown(raw) }] : [] }
  }
  const data = { ...raw }
  const view: OfficialView = { error, rows: [], metrics: [], series: { columns: [], rows: [] }, others: [] }
  if (typeof data.profile_image === 'string' && data.profile_image) {
    view.avatar = data.profile_image
  }

  const byDate = new Map<string, any>()
  const seriesKeys: string[] = []
  const knownOrder = Object.keys(FIELD_LABELS)
  const keys = [...new Set([...knownOrder.filter((key) => key in data), ...Object.keys(data)])]

  for (const key of keys) {
    if (ENVELOPE_KEYS.has(key) || key === 'profile_image') continue
    const value = data[key]
    if (value == null || value === '') continue
    if (isDailySeries(value)) {
      const itemKeys = seriesColumns(value)
      const metricKey = itemKeys.length === 1 ? itemKeys[0] : null
      for (const item of value) {
        const date = dateOf(item)!
        const row = byDate.get(date) || { date }
        if (metricKey) {
          const col = FIELD_LABELS[key] ? key : metricKey
          if (!seriesKeys.includes(col)) seriesKeys.push(col)
          row[col] = item[metricKey]
        } else {
          for (const itemKey of itemKeys) {
            if (!seriesKeys.includes(itemKey)) seriesKeys.push(itemKey)
            row[itemKey] = item[itemKey]
          }
        }
        byDate.set(date, row)
      }
      continue
    }
    const labeledList = Array.isArray(value) && ['privacy_level_options', 'privacy_level', 'scope', 'scopes', 'granted_scopes'].includes(key)
    if (typeof value === 'object' && !labeledList) {
      view.others.push({ label: fieldLabel(key), text: compactUnknown(value) })
      continue
    }
    const formatted = formatScalar(key, value)
    const row = { label: fieldLabel(key), ...formatted }
    const numeric = typeof value === 'number' || (typeof value === 'string' && /^-?\d+(\.\d+)?$/.test(value))
    if (options.preferMetrics && numeric && !String(key).endsWith('_id') && key !== 'username') {
      view.metrics.push(row)
    } else {
      view.rows.push(row)
    }
  }

  if (byDate.size) {
    view.series.columns = [{ key: 'date', label: '日期' }, ...seriesKeys.map((key) => ({ key, label: fieldLabel(key) }))]
    view.series.rows = [...byDate.entries()]
      .sort((a, b) => String(a[0]).localeCompare(String(b[0])))
      .map(([, row]) => {
        const next: any = { ...row }
        for (const col of view.series.columns) {
          if (next[col.key] == null || next[col.key] === '') next[col.key] = '—'
        }
        return next
      })
  }
  return view
}

function accountLabel(item: TkTiktokBusinessAccountVO) {
  const name = item.displayName || '未命名'
  return item.username ? `${name} (@${item.username})` : name
}

function readyLabel(item: TkBusinessCenterReadyVideoVO) {
  const title = item.title || `成片 #${item.generationTaskId}`
  return item.publicUrl ? title : `${title}（地址不在已验证域名，不可直接发布）`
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
    return data.map((item) => (typeof item === 'string' ? item : item?.keyword || item?.search_keyword || compactUnknown(item)))
  }
  const list = data?.search_keywords || data?.keywords || data?.list || data?.trending_search_keywords || data?.search_list
  if (Array.isArray(list)) {
    return list.map((item: any) => (typeof item === 'string' ? item : item?.keyword || item?.search_keyword || compactUnknown(item)))
  }
  return []
}

const selectableAccounts = computed(() => accounts.value.filter((item) => item.authStatus === 'AUTHORIZED'))

async function loadAccounts() {
  accountLoading.value = true
  try {
    const data = await TkTiktokBusinessAccountApi.getPage({ pageNo: 1, pageSize: 100 })
    accounts.value = data.list || []
    if (accountId.value && !selectableAccounts.value.some((item) => item.id === accountId.value)) {
      accountId.value = undefined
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
  publishRecords.value = []
  if (accountId.value) {
    loadProfile(accountId.value)
    loadPublishRecords()
  }
}

async function loadProfile(id: number) {
  const data = await TkBusinessPublishCenterApi.getProfile(id)
  if (accountId.value === id) profile.value = data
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
  const authorizeUrl = data?.authorizeUrl
  if (!authorizeUrl) {
    message.warning(data?.failReason || '未获取到商务发布授权地址，请检查授权配置后重试')
    return
  }
  authAuthorizeUrl.value = authorizeUrl
  authQrVisible.value = true
}

function openAuthorizeInBrowser() {
  if (!authAuthorizeUrl.value) {
    message.warning('未获取到商务发布授权地址，请检查授权配置后重试')
    return
  }
  window.open(authAuthorizeUrl.value, 'tk-business-auth', 'width=920,height=760')
  message.success('已在电脑上打开 TikTok 官方授权页')
}

async function confirmAuthorizeDone() {
  await loadAccounts()
  message.success('已重新查询授权状态。若列表里还没有新账号或状态未更新，请稍等几秒后再点一次，并确认手机上已经点了同意。')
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
    authQrVisible.value = false
    loadAccounts()
  } else {
    message.warning(payload.message || '商务发布授权失败，请重新发起授权')
  }
}

async function loadReadyVideos() {
  readyVideos.value = (await TkBusinessPublishCenterApi.listReadyVideos()) || []
}

async function uploadVideoFile(option: any) {
  const account = accountId.value
  if (!account || uploading.value) return
  const file: File = option.file
  if (!isBusinessVideo(file)) {
    message.warning('请选择不超过 1 GB 的 MP4、MOV 或 WebM 视频')
    return
  }
  uploading.value = true
  const abort = new AbortController()
  businessVideoUpload = abort
  let uploadId: string | undefined
  try {
    let data
    if (file.size > 500_000_000) {
      const session = await TkBusinessPublishCenterApi.createTtoUpload({ businessAccountId: account, fileName: file.name, fileSize: file.size })
      uploadId = session.id
      data = await completeBusinessVideoUpload(file, session, abort.signal)
      uploadId = undefined
    } else {
      const form = new FormData()
      form.append('file', file)
      data = await TkBusinessPublishCenterApi.uploadMedia(form)
    }
    if (abort.signal.aborted || account !== accountId.value) return
    publishForm.videoUrl = data.url
    publishForm.generationTaskId = undefined
    message.success('已上传到已验证域名')
    option.onSuccess?.(data)
  } catch (error) {
    option.onError?.(error)
    throw error
  } finally {
    if (uploadId) void TkBusinessPublishCenterApi.cancelTtoUpload(uploadId).catch(() => {})
    businessVideoUpload = undefined
    uploading.value = false
  }
}

async function uploadPhotoFile(option: any) {
  const name = String(option?.file?.name || '')
  const ext = name.includes('.') ? name.slice(name.lastIndexOf('.') + 1).toLowerCase() : ''
  if (ext && !['jpg', 'jpeg', 'webp'].includes(ext)) {
    message.warning('官方图文仅支持 JPG、JPEG 或 WebP，不支持 ' + ext.toUpperCase())
    option.onError?.(new Error('unsupported photo type'))
    return
  }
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
  const id = accountId.value
  if (!id) return
  const requestId = ++settingsRequest
  settingsLoading.value = true
  settingsError.value = false
  try {
    const data = await TkBusinessPublishCenterApi.getVideoSettings(id)
    if (requestId !== settingsRequest || id !== accountId.value) return
    videoSettings.value = data
    settingsError.value = !settingsReady.value
    if (!postOptions.value.privacyLevels.includes(postChoices.privacyLevel || '')) postChoices.privacyLevel = undefined
    if (!postOptions.value.comment) postChoices.comment = false
    if (!postOptions.value.duet) postChoices.duet = false
    if (!postOptions.value.stitch) postChoices.stitch = false
  } catch {
    if (requestId !== settingsRequest || id !== accountId.value) return
    videoSettings.value = undefined
    settingsError.value = true
  } finally {
    if (requestId === settingsRequest) settingsLoading.value = false
  }
}

async function submitPublish() {
  if (!accountId.value) {
    message.warning('请先选择商务账号')
    return
  }
  if (!publishForm.draft && (!settingsReady.value || settingsLoading.value)) return
  if (publishForm.mediaType === 'PHOTO' && !publishForm.draft
    && !postOptions.value.privacyLevels.includes(postChoices.privacyLevel || '')) {
    message.warning('请选择本次图文作品的可见范围')
    return
  }
  publishForm.businessAccountId = accountId.value
  publishing.value = true
  try {
    const payload: TkBusinessCenterPublishReq = { ...publishForm, businessAccountId: accountId.value,
      ...centerPostPayload(publishForm.mediaType, publishForm.draft, postChoices, postOptions.value) }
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
  const selected = accountId.value
  if (!selected) {
    publishRecords.value = []
    return
  }
  recordLoading.value = true
  try {
    const data = await TkBusinessPublishCenterApi.getPublishPage({
      businessAccountId: selected,
      pageNo: 1,
      pageSize: 20
    })
    if (accountId.value === selected) publishRecords.value = data.list || []
  } finally {
    recordLoading.value = false
  }
}

async function pollRecord(row: TkBusinessCenterPublishVO) {
  if (!row.id) return
  const data = await TkBusinessPublishCenterApi.pollPublish(row.id)
  Object.assign(row, data)
  const failed = /FAIL|ERROR/i.test(String(data.officialStatus || ''))
  if (failed) {
    message.warning(officialInfoText(data) || formatOfficialStatus(data.officialStatus) || '官方发布失败')
  } else {
    message.success(formatOfficialStatus(data.officialStatus) || data.officialMessage || '已轮询官方状态')
  }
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
    const replies = officialList(data, ['comments', 'replies', 'reply_list', 'list'])
    const text = replies.length
      ? replies
          .map((item: any, index: number) => {
            const body = item?.text || item?.content || compactUnknown(item)
            const likes = item?.likes != null ? `，点赞 ${item.likes}` : ''
            return `${index + 1}. ${body}${likes}`
          })
          .join('\n')
      : compactUnknown(officialPayloadData(data) || data)
    ElMessageBox.alert(text || '没有回复', '评论回复', { customStyle: { maxWidth: '720px' }, dangerouslyUseHTMLString: false })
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
  sparkResult.value = data
  message.success(on ? '已开启广告授权设置' : '已关闭广告授权设置')
}

async function sparkAuthorize() {
  sparkResult.value = await TkBusinessPublishCenterApi.createSparkAuthorize({
    businessAccountId: accountId.value!,
    itemId: sparkItemId.value,
    authorizationDays: sparkDays.value
  })
  message.success('已提交生成/延长授权码')
}

async function sparkStatus() {
  sparkResult.value = await TkBusinessPublishCenterApi.getSparkStatus(accountId.value!, sparkItemId.value)
}

async function sparkDelete() {
  await ElMessageBox.confirm('确认删除该视频的广告授权码？', '删除确认', { type: 'warning' })
  sparkResult.value = await TkBusinessPublishCenterApi.deleteSparkAuthorize(accountId.value!, sparkItemId.value)
  message.success('已删除授权码')
}

async function loadSparkRecommend() {
  const data = await TkBusinessPublishCenterApi.recommendSparkVideos(accountId.value!)
  sparkResult.value = data
  const list = officialList(data, ['videos', 'list', 'recommendations'])
  sparkRecommend.value = list
  sparkRecommendKeys.value = list[0] ? Object.keys(list[0]) : []
}

async function loadTto() {
  ttoInfo.value = await TkBusinessPublishCenterApi.getTtoPrerequisites()
}

function ttoInviteLabel(invite: TkTtoSavedInvite) {
  return invite.remark ? `${invite.remark} · ${invite.inviteLink}` : invite.inviteLink
}

async function loadTtoInvites() {
  ttoInvitesLoading.value = true
  try {
    ttoInvites.value = await TkBusinessPublishCenterApi.listTtoInvites()
  } finally {
    ttoInvitesLoading.value = false
  }
}

function openTtoInviteDialog(invite?: TkTtoSavedInvite) {
  ttoEditInviteId.value = invite?.id
  Object.assign(ttoInviteDraft, { inviteLink: invite?.inviteLink || '', remark: invite?.remark || '' })
  ttoDecodedLinks.value = []
  ttoInviteDialog.value = true
}

async function decodeTtoPoster({ file }: { file: File }) {
  if (ttoInviteBusy.value) return
  if (file.size > 8 * 1024 * 1024) {
    message.warning('请选择不超过 8 MB 的 PNG 或 JPEG 海报')
    return
  }
  ttoDecoding.value = true
  try {
    const data = new FormData()
    data.append('file', file)
    const links = await TkBusinessPublishCenterApi.decodeTtoInvitePoster(data)
    ttoDecodedLinks.value = links
    ttoInviteDraft.inviteLink = links.length === 1 ? links[0] : ''
  } finally {
    ttoDecoding.value = false
  }
}

async function saveTtoInvite() {
  if (ttoInviteBusy.value || !ttoInviteDraft.inviteLink.trim()) return
  ttoInviteSaving.value = true
  try {
    const invite = ttoEditInviteId.value
      ? await TkBusinessPublishCenterApi.updateTtoInviteRemark(ttoEditInviteId.value, ttoInviteDraft.remark)
      : await TkBusinessPublishCenterApi.saveTtoInvite(ttoInviteDraft)
    ttoInvites.value = [invite, ...ttoInvites.value.filter((row) => row.id !== invite.id)]
    ttoInviteId.value = invite.id
    ttoInviteDialog.value = false
    message.success('邀请已保存')
  } finally {
    ttoInviteSaving.value = false
  }
}

async function loadTtoJoinState() {
  const request = ++ttoJoinRequest
  const account = accountId.value
  const invite = ttoInviteId.value
  ttoJoinState.value = undefined
  ttoJoinDetail.value = undefined
  ttoVerifying.value = false
  ttoJoinCheck.value = ''
  ttoJoinLoading.value = Boolean(account && invite)
  if (!account || !invite) return
  try {
    const detail = await TkBusinessPublishCenterApi.getTtoJoinDetail(invite, account)
    if (request === ttoJoinRequest) {
      ttoJoinDetail.value = detail
      ttoJoinState.value = detail.state
    }
  } catch {
    // Request errors are surfaced by the shared HTTP client.
  } finally {
    if (request === ttoJoinRequest) ttoJoinLoading.value = false
  }
}

const ttoJoinCheckMessages: Record<TkTtoJoinVerification['outcome'], string> = {
  RECORDED_OFFICIAL: '已找到该达人加入本活动的官方回执',
  AUTH_REQUIRED: '待核验：当前公司没有可用的品牌 TCM 授权',
  QUERY_UNAVAILABLE: '待核验：暂时无法查询官方活动',
  CAMPAIGN_NOT_FOUND: '待核验：当前品牌的官方活动未匹配到这条邀请',
  SCAN_LIMIT: '待核验：已查询的活动未匹配到这条邀请',
  NO_PARTICIPATION_EVIDENCE: '待核验：找到了活动，官方未返回该达人的加入状态'
}

async function verifyTtoJoin() {
  const account = accountId.value
  const invite = ttoInviteId.value
  if (!account || !invite || ttoJoinLoading.value || ttoJoining.value || ttoVerifying.value) return
  const request = ++ttoJoinRequest
  ttoVerifying.value = true
  ttoJoinCheck.value = ''
  try {
    const result = await TkBusinessPublishCenterApi.verifyTtoJoin(invite, account)
    if (request !== ttoJoinRequest || account !== accountId.value || invite !== ttoInviteId.value) return
    ttoJoinDetail.value = result.detail
    ttoJoinState.value = result.detail.state
    ttoJoinCheck.value = ttoJoinCheckMessages[result.outcome]
  } catch {
    if (request === ttoJoinRequest) ttoJoinCheck.value = '待核验：暂时无法查询官方活动'
  } finally {
    if (request === ttoJoinRequest) ttoVerifying.value = false
  }
}

async function joinCampaign() {
  const account = accountId.value
  const invite = ttoInviteId.value
  if (!account || !invite || !ttoJoinState.value || ttoJoined.value || ttoJoining.value) return
  if (ttoJoinState.value === 'UNKNOWN') {
    try {
      await ElMessageBox.confirm('上次结果尚未确认。请先在 TikTok 核对，确认未加入后再试。', '重新加入活动', { type: 'warning' })
    } catch {
      return
    }
    if (account !== accountId.value || invite !== ttoInviteId.value || ttoJoined.value || ttoJoining.value) return
  }
  ttoJoining.value = true
  const applyState = (state: TkTtoJoinState) => {
    if (account === accountId.value && invite === ttoInviteId.value) {
      ttoJoinRequest++
      ttoJoinLoading.value = false
      ttoJoinDetail.value = undefined
      ttoJoinState.value = state
    }
  }
  try {
    applyState(await TkBusinessPublishCenterApi.joinSavedTtoInvite(invite, account))
    if (account === accountId.value && invite === ttoInviteId.value) {
      const request = ttoJoinRequest
      try {
        const detail = await TkBusinessPublishCenterApi.getTtoJoinDetail(invite, account)
        if (request === ttoJoinRequest && detail.state === ttoJoinState.value) ttoJoinDetail.value = detail
      } catch {
        // Preserve the join outcome if the detail lookup fails.
      }
    }
  } catch {
    applyState('UNKNOWN')
  } finally {
    ttoJoining.value = false
  }
}

async function linkVideo() {
  const account = accountId.value
  const invite = ttoInviteId.value
  if (!account || !invite || !ttoJoined.value || !ttoVideoId.value.trim() || ttoLinking.value) return
  ttoLinking.value = true
  try {
    const result = await TkBusinessPublishCenterApi.linkSavedTtoVideo(account, invite, ttoVideoId.value.trim())
    if (account === accountId.value && invite === ttoInviteId.value) ttoResult.value = result
    message.success('已提交把视频挂到活动')
  } finally {
    ttoLinking.value = false
  }
}

function ttoStateLabel(state?: string) {
  const labels: Record<string, string> = { IN_FLIGHT: '提交中', PROCESSING: '处理中', PUBLISH_COMPLETE: '已发布',
    FAILED: '失败', JOIN_FAILED: '加入失败', JOINED: '已加入', UNKNOWN: '结果待核对',
    NOT_VERIFIED: '待核验', CONFIRMED: '已确认', SUBMITTED: '已受理', PROCESSING_DOWNLOAD: '下载中',
    PENDING: '待自动核验', ASSOCIATED: '已关联', NOT_FOUND: '暂未查到关联', TARGET_UNKNOWN: '历史项目未知',
    AUTH_REQUIRED: '缺少品牌授权', QUERY_UNAVAILABLE: '官方查询暂不可用', AMBIGUOUS: '项目匹配不唯一',
    SCAN_LIMIT: '未核验：查询范围受限', UNKNOWN_ANCHOR: '配置未知', NOT_CONFIGURED: '未配置', CONFIGURED: '已配置',
    DRAFT: '草稿', CREATED: '待送审', IN_REVIEW: '审核中', APPROVED: '审核通过',
    REJECTED_BY_AUDIT: '审核未通过', STATUS_UNAVAILABLE: '审核状态暂不可用' }
  return state ? labels[state] || state : '-'
}

function isBusinessVideo(file: File) {
  return /\.(mp4|mov|webm)$/i.test(file.name) && file.size > 0 && file.size <= TTO_MAX_BYTES
}

async function completeBusinessVideoUpload(file: File, session: Awaited<ReturnType<typeof TkBusinessPublishCenterApi.createTtoUpload>>,
  signal: AbortSignal, report: (bytes: number) => void = () => {}) {
  signal.throwIfAborted()
  if (session.url) return session
  await uploadTtoParts(file, session.uploadedParts, async (part, body, progress) => {
    const url = await TkBusinessPublishCenterApi.signTtoPart(session.id, part)
    await putTtoPart(url, body, progress, signal)
  }, report, signal)
  signal.throwIfAborted()
  return TkBusinessPublishCenterApi.completeTtoUpload(session.id)
}

async function uploadTtoVideo(option: { file: File }) {
  const selected = accountId.value
  if (!selected || ttoUploading.value || ttoSubmitting.value) return
  if (!isBusinessVideo(option.file)) {
    message.warning('请选择不超过 1 GB 的 MP4、MOV 或 WebM 视频')
    return
  }
  clearTtoUpload()
  ttoFileName.value = option.file.name
  ttoUpload = { file: option.file, account: selected, abort: new AbortController() }
  await retryTtoUpload()
}

async function retryTtoUpload() {
  const current = ttoUpload
  if (!current || ttoUploading.value) return
  ttoUploading.value = true
  ttoUploadFailed.value = false
  const { signal } = current.abort
  try {
    const { file } = current
    const session = current.id ? await TkBusinessPublishCenterApi.getTtoUpload(current.id)
      : await TkBusinessPublishCenterApi.createTtoUpload({ businessAccountId: current.account, fileName: file.name, fileSize: file.size })
    current.id = session.id
    if (signal.aborted) {
      void TkBusinessPublishCenterApi.cancelTtoUpload(session.id).catch(() => {})
      return
    }
    const media = await completeBusinessVideoUpload(file, session, signal, (bytes) => {
      if (ttoUpload === current) ttoUploadPercent.value = Math.min(99, Math.floor(bytes * 100 / file.size))
    })
    if (ttoUpload === current) {
      ttoUploadedUrl.value = media.url || ''
      ttoUploadPercent.value = 100
    }
  } catch {
    if (ttoUpload === current) ttoUploadFailed.value = true
  } finally {
    if (ttoUpload === current) ttoUploading.value = false
  }
}

function clearTtoUpload() {
  const previous = ttoUpload
  ttoUpload = undefined
  previous?.abort.abort()
  if (previous?.id && !ttoUploadedUrl.value) {
    void TkBusinessPublishCenterApi.cancelTtoUpload(previous.id).catch(() => {})
  }
  ttoUploading.value = false
  ttoUploadFailed.value = false
  ttoUploadPercent.value = 0
  ttoUploadedUrl.value = ''
  ttoFileName.value = ''
}

async function loadTtoHistory(background = false) {
  const requestId = ++ttoHistoryRequest
  const selected = accountId.value
  if (!background) {
    ttoHistory.value = []
    ttoHistoryLoading.value = Boolean(selected)
  }
  if (!selected) return
  try {
    const rows = await TkBusinessPublishCenterApi.listTtoPublishes(selected)
    if (requestId === ttoHistoryRequest) ttoHistory.value = rows || []
  } finally {
    if (requestId === ttoHistoryRequest) ttoHistoryLoading.value = false
  }
}

async function submitTtoPublish() {
  const selected = accountId.value
  const invite = selectedTtoInvite.value
  if (!selected || !invite || !ttoJoined.value || ttoSubmitting.value) return
  const inviteId = invite.id
  const input = { businessAccountId: selected, inviteId, caption: ttoCaption.value.trim(),
    generationTaskId: ttoSource.value === 'READY' ? ttoGenerationId.value : undefined,
    videoUrl: ttoSource.value === 'UPLOAD' ? ttoUploadedUrl.value : undefined }
  if (!input.generationTaskId && !input.videoUrl) return
  // Keep the same key as the previous direct-link UI for an identical publish.
  const signature = JSON.stringify({ businessAccountId: selected, officialInviteLink: invite.inviteLink,
    caption: input.caption, generationTaskId: input.generationTaskId, videoUrl: input.videoUrl })
  await ElMessageBox.confirm('确认将此视频公开发布并提交到 TikTok One 活动？', '发布并挂载', { type: 'warning' })
  if (ttoSubmitting.value || accountId.value !== selected || ttoInviteId.value !== inviteId || !ttoJoined.value) return
  ttoSubmitting.value = true
  try {
    const digest = await window.crypto.subtle.digest('SHA-256', new TextEncoder().encode(signature))
    if (accountId.value !== selected || ttoInviteId.value !== inviteId || !ttoJoined.value) return
    const idempotencyKey = Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('')
    const result = await TkBusinessPublishCenterApi.submitTtoPublish({ ...input, idempotencyKey })
    if (result.state === 'UNKNOWN') message.warning('TikTok 受理结果待核对，请勿重复发布')
    else if (result.state === 'FAILED') message.warning(result.error || '发布未成功')
    else message.success('已提交发布任务')
    await loadTtoHistory()
  } finally {
    ttoSubmitting.value = false
  }
}

async function refreshTtoPublish(id: string) {
  if (ttoRefreshing.value) return
  ttoRefreshing.value = id
  try {
    const task = await TkBusinessPublishCenterApi.pollTtoPublish(id)
    ttoHistory.value = ttoHistory.value.map((row) => row.id === id ? task : row)
  } finally {
    ttoRefreshing.value = ''
  }
}

watch([accountId, () => publishForm.mediaType, () => publishForm.draft], () => {
  Object.assign(postChoices, { privacyLevel: undefined, comment: false, duet: false, stitch: false })
}, { flush: 'sync' })

watch([accountId, ttoInviteId], () => {
  clearTtoUpload()
  ttoResult.value = undefined
  void loadTtoJoinState()
}, { flush: 'sync' })

watch([accountId, activeTab], ([id, tab], [previousId, previousTab]) => {
  if (id !== previousId) {
    settingsRequest++
    videoSettings.value = undefined
    settingsLoading.value = false
    settingsError.value = false
  }
  if (tab === 'publish' && id && !settingsReady.value && !settingsLoading.value) void loadSettings()
  if (tab === 'tto') void loadTtoHistory().catch(() => {})
  if (tab === 'tto' && previousTab !== 'tto') void loadTtoInvites().catch(() => {})
})

onMounted(() => {
  window.addEventListener('message', onAuthMessage)
  loadAccounts()
  loadTto()
  loadReadyVideos()
})

const ttoHistoryTimer = window.setInterval(() => {
  if (activeTab.value === 'tto' && accountId.value && !ttoHistoryLoading.value && !ttoRefreshing.value
      && document.visibilityState === 'visible') void loadTtoHistory(true).catch(() => {})
}, 30000)

onUnmounted(() => {
  businessVideoUpload?.abort()
  clearTtoUpload()
  window.clearInterval(ttoHistoryTimer)
  window.removeEventListener('message', onAuthMessage)
})
</script>

<style scoped>
.tto-join-status {
  height: auto;
  min-height: 24px;
  white-space: normal;
  overflow-wrap: anywhere;
}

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
.official-error {
  color: #b91c1c;
  margin: 0 0 8px;
}
.profile-hero {
  margin-bottom: 12px;
}
.metric-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
  gap: 12px;
}
.metric-card {
  background: #f8fafc;
  border-radius: 8px;
  padding: 12px;
}
.metric-label {
  color: #64748b;
  font-size: 12px;
}
.metric-value {
  font-size: 20px;
  font-weight: 600;
  margin-top: 4px;
  word-break: break-all;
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
.auth-qr-box {
  text-align: center;
}
.auth-qr-steps {
  margin: 0 0 8px;
  line-height: 1.7;
  color: #334155;
}
.auth-qr-canvas {
  display: flex;
  justify-content: center;
  margin: 16px 0;
}
</style>
