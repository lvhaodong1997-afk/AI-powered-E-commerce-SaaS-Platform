<template>
  <div class="publish-center">
    <div class="overview-grid">
      <ContentWrap v-for="item in overviewCards" :key="item.label">
        <div class="overview-card">
          <Icon :icon="item.icon" />
          <div>
            <span>{{ item.label }}</span>
            <strong>{{ item.value }}</strong>
          </div>
        </div>
      </ContentWrap>
    </div>

    <ContentWrap v-if="hasPermission(['tk:open-tiktok-publish:queue-query'])" v-loading="queueLoading">
      <div class="section-head queue-head">
        <div>
          <h3>Open TikTok 发布队列（{{ queueSummary.date || '今天' }}）</h3>
          <span class="sub-text">最近刷新：{{ formatTimestamp(queueSummary.refreshedAt) }}</span>
        </div>
        <div class="toolbar-actions">
          <el-date-picker v-model="queueDate" type="date" value-format="YYYY-MM-DD" size="small" placeholder="查询日期" @change="loadQueue" />
          <el-select v-model="queueStatus" size="small" class="!w-140px" @change="loadQueue">
            <el-option label="待处理与失败" value="" />
            <el-option label="发布成功" value="SUCCESS" />
            <el-option label="已取消" value="CANCELLED" />
          </el-select>
          <el-button size="small" @click="loadQueue"><Icon icon="ep:refresh" class="mr-5px" />刷新队列</el-button>
          <el-button size="small" type="primary" plain @click="resumeQueue" v-hasPermi="['tk:open-tiktok-publish:queue-resume']">恢复待执行</el-button>
          <el-button size="small" type="warning" plain @click="syncQueue" v-hasPermi="['tk:open-tiktok-publish:queue-sync']">同步状态</el-button>
        </div>
      </div>
      <div class="queue-summary-grid">
        <div v-for="item in queueCards" :key="item.label" class="queue-summary-card">
          <span>{{ item.label }}</span>
          <strong>{{ item.value }}</strong>
        </div>
      </div>
      <el-alert v-if="queueSummary.staleCount" type="warning" :closable="false" class="queue-alert">
        有 {{ queueSummary.staleCount }} 条发布明细超过租约时间未更新，请先同步状态；已产生 Publish ID 的明细不会被重新初始化。
      </el-alert>
      <el-table :data="queueDetails" size="small" stripe max-height="320">
        <el-table-column label="任务 / 明细" min-width="180">
          <template #default="scope">
            <div class="main-title">{{ scope.row.taskTitle || scope.row.taskId }}</div>
            <div class="sub-text">{{ scope.row.detailId }} · {{ scope.row.accountName || scope.row.clientId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="发布方式" min-width="165">
          <template #default="scope">{{ publishTransferLabel(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="阶段" min-width="180">
          <template #default="scope"><el-tag :type="scope.row.stale ? 'warning' : 'info'">{{ publishQueueStageLabel(scope.row) }}</el-tag></template>
        </el-table-column>
        <el-table-column label="通知状态" min-width="190">
          <template #default="scope">{{ publishCallbackLabel(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="诊断信息" min-width="260">
          <template #default="scope">
            <div>{{ scope.row.lastError || scope.row.failReason || '—' }}</div>
            <div v-if="scope.row.nextReconcileTime" class="sub-text">下次核验：{{ formatTimestamp(scope.row.nextReconcileTime) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="年龄" width="100">
          <template #default="scope">{{ formatAge(scope.row.ageSeconds) }}</template>
        </el-table-column>
        <el-table-column label="最近心跳" width="170">
          <template #default="scope">{{ formatTimestamp(scope.row.heartbeatTime || scope.row.lastSyncTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="scope">
            <el-button v-if="scope.row.canRetry" link type="primary" @click="retryQueueDetail(scope.row)" v-hasPermi="['tk:open-tiktok-publish:queue-resume']">重试</el-button>
            <el-button v-if="scope.row.canCancel" link type="danger" @click="cancelQueueTask(scope.row)" v-hasPermi="['tk:open-tiktok-publish:queue-cancel']">终止</el-button>
            <span v-if="!scope.row.canRetry && !scope.row.canCancel" class="sub-text">自动跟踪</span>
          </template>
        </el-table-column>
      </el-table>
    </ContentWrap>

    <ContentWrap>
      <div class="toolbar">
        <el-tabs v-model="activeTab" @tab-change="handleTabChange">
          <el-tab-pane label="待发布视频" name="videos" />
          <el-tab-pane label="账号矩阵" name="accounts" />
          <el-tab-pane label="发布任务" name="tasks" />
          <el-tab-pane label="发布明细" name="details" />
          <el-tab-pane v-if="hasPermission(['tk:social-publish:query'])" :label="tt('meta.title')" name="meta" />
          <el-tab-pane v-if="shopAvailable" :label="tt('shop.tab')" name="shop" />
          <el-tab-pane label="TikTok One" name="tiktokOne" />
        </el-tabs>
        <div v-if="activeTab !== 'meta' && activeTab !== 'shop' && activeTab !== 'tiktokOne'" class="toolbar-actions">
          <el-button @click="refreshAll"><Icon icon="ep:refresh" class="mr-5px" /> 刷新</el-button>
          <el-button type="primary" plain @click="startRedirectAuth" v-hasPermi="['tk:tiktok-account:authorize']">
            <Icon icon="ep:link" class="mr-5px" /> 官方授权
          </el-button>
          <el-button type="success" plain @click="startQrAuth" v-hasPermi="['tk:tiktok-account:authorize']">
            <Icon icon="ep:full-screen" class="mr-5px" /> 二维码授权
          </el-button>
          <TiktokDualTest v-if="activeTab === 'accounts' && hasPermission(['tk:tiktok-account:authorize'])" />
          <el-button type="warning" plain @click="startBusinessAuth" v-hasPermi="['tk:tiktok-account:authorize']">
            <Icon icon="ep:briefcase" class="mr-5px" /> 商务发布授权
          </el-button>
          <el-button type="warning" plain @click="startTcmAuth" v-hasPermi="['tk:tiktok-account:authorize']">
            <Icon icon="ep:office-building" class="mr-5px" /> 品牌 TCM 授权
          </el-button>
          <el-button type="primary" @click="openUploadPublishDrawer" v-hasPermi="['tk:tiktok-publish:create']">
            <Icon icon="ep:upload" class="mr-5px" /> 上传素材发布
          </el-button>
        </div>
      </div>
    </ContentWrap>


    <MetaPublishPanel v-if="activeTab === 'meta' && hasPermission(['tk:social-publish:query'])" />
    <ContentWrap v-if="activeTab === 'shop' && shopAvailable && shopWorkspacePath">
      <RouterLink :to="shopWorkspacePath">{{ tt('shop.workspaceOpen') }}</RouterLink>
    </ContentWrap>
    <TiktokShopWorkspace v-else-if="activeTab === 'shop' && shopAvailable" />
    <TiktokOnePublishPanel v-if="activeTab === 'tiktokOne'" :videos="videoList" :source="tiktokOneSource" />

    <ContentWrap v-if="activeTab === 'videos'">
      <el-form :model="videoQuery" ref="videoQueryFormRef" :inline="true" label-width="90px" class="-mb-15px">
        <el-form-item label="任务标题" prop="title">
          <el-input v-model="videoQuery.title" placeholder="任务标题" clearable class="!w-220px" @keyup.enter="getVideoList" />
        </el-form-item>
        <el-form-item>
          <el-button @click="handleVideoQuery"><Icon icon="ep:search" class="mr-5px" /> 搜索</el-button>
          <el-button @click="resetVideoQuery"><Icon icon="ep:refresh" class="mr-5px" /> 重置</el-button>
        </el-form-item>
      </el-form>

      <el-table v-loading="videoLoading" :data="videoList" stripe>
        <el-table-column label="成片任务" min-width="240">
          <template #default="scope">
            <div class="main-title">{{ scope.row.title || 'Task #' + scope.row.id }}</div>
            <div v-if="scope.row.scriptTitle" class="sub-text">文案标题：{{ scope.row.scriptTitle }}</div>
            <div class="trace-line">
              <span>流水号：{{ scope.row.businessTraceId || '-' }}</span>
              <el-button
                v-if="scope.row.businessTraceId"
                link
                type="primary"
                @click="copyBusinessTraceId(scope.row.businessTraceId)"
              >
                复制
              </el-button>
            </div>
            <div class="sub-text">{{ displayVideoFileName(scope.row.outputUrl) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="素材库ID" prop="libraryId" width="100" />
        <el-table-column label="目标时长" width="100">
          <template #default="scope">{{ scope.row.targetDuration || scope.row.referenceDuration || '-' }}s</template>
        </el-table-column>
        <el-table-column label="创建时间" width="170">
          <template #default="scope">{{ formatTimestamp(scope.row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="145" fixed="right">
          <template #default="scope">
            <el-button link type="primary" @click="openPublishDrawer(scope.row)" v-hasPermi="['tk:tiktok-publish:create']">发布</el-button>
            <el-button link type="primary" @click="openTiktokOne(scope.row)" v-hasPermi="['tk:tiktok-publish:create']">TikTok One</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="videoTotal" v-model:page="videoQuery.pageNo" v-model:limit="videoQuery.pageSize" @pagination="getVideoList" />
    </ContentWrap>


    <ContentWrap v-if="activeTab === 'accounts'">
      <el-form :model="accountQuery" ref="accountQueryFormRef" :inline="true" label-width="90px" class="-mb-15px">
        <el-form-item label="关键词" prop="keyword">
          <el-input v-model="accountQuery.keyword" placeholder="名称 / 用户名 / 标签" clearable class="!w-240px" @keyup.enter="getAccountList" />
        </el-form-item>
        <el-form-item label="Token" prop="tokenStatus">
          <el-select v-model="accountQuery.tokenStatus" clearable placeholder="Token状态" class="!w-160px">
            <el-option label="有效" value="VALID" />
            <el-option label="自动刷新中" value="AUTO_REFRESH" />
            <el-option label="需重新授权" value="EXPIRED" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button @click="handleAccountQuery"><Icon icon="ep:search" class="mr-5px" /> 搜索</el-button>
          <el-button @click="resetAccountQuery"><Icon icon="ep:refresh" class="mr-5px" /> 重置</el-button>
          <el-button type="primary" plain @click="openGroupForm()" v-hasPermi="['tk:tiktok-account-group:manage']">
            <Icon icon="ep:plus" class="mr-5px" /> 新建分组
          </el-button>
        </el-form-item>
      </el-form>

      <el-table v-loading="accountLoading" :data="accountList" stripe>
        <el-table-column label="账号" min-width="220">
          <template #default="scope">
            <div class="account-cell">
              <el-avatar :src="scope.row.avatarUrl" :size="34">
                {{ accountInitial(scope.row) }}
              </el-avatar>
              <div>
                <div class="main-title">{{ accountDisplayName(scope.row) }}</div>
                <div class="sub-text">{{ scope.row.username || scope.row.openId }}</div>
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="授权" width="110">
          <template #default="scope">
            <el-tag :type="scope.row.authStatus === 'AUTHORIZED' ? 'success' : 'info'">{{ authStatusLabel(scope.row.authStatus) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="Token" width="110">
          <template #default="scope">
            <el-tag :type="tokenStatusType(scope.row.tokenStatus)">{{ tokenStatusLabel(scope.row.tokenStatus) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="Access Token 到期" width="170">
          <template #default="scope">{{ formatTimestamp(scope.row.accessTokenExpireTime) }}</template>
        </el-table-column>
        <el-table-column label="默认隐私" prop="defaultPrivacyLevel" width="130" />
        <el-table-column label="默认开关" min-width="170">
          <template #default="scope">
            <div class="switch-tags">
              <el-tag size="small" :type="scope.row.allowComment ? 'success' : 'info'">评论</el-tag>
              <el-tag size="small" :type="scope.row.allowDuet ? 'success' : 'info'">合拍</el-tag>
              <el-tag size="small" :type="scope.row.allowStitch ? 'success' : 'info'">拼接</el-tag>
              <el-tag size="small" :type="scope.row.aigcContent ? 'warning' : 'info'">AIGC</el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="标签" prop="labels" min-width="150" show-overflow-tooltip />
        <el-table-column label="失败原因" min-width="200" show-overflow-tooltip>
          <template #default="scope">{{ accountFailReasonLabel(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="210" fixed="right">
          <template #default="scope">
            <el-button link type="primary" @click="openAccountConfig(scope.row)" v-hasPermi="['tk:tiktok-account:update']">配置</el-button>
            <el-button
              v-if="canUnbindAccount(scope.row)"
              link
              type="danger"
              @click="unbindAccount(scope.row)"
              v-hasPermi="['tk:tiktok-account:update']"
            >
              解绑
            </el-button>
            <el-button
              link
              type="danger"
              @click="deleteAccount(scope.row)"
              v-hasPermi="['tk:tiktok-account:update']"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="accountTotal" v-model:page="accountQuery.pageNo" v-model:limit="accountQuery.pageSize" @pagination="getAccountList" />

      <el-divider />
      <div class="section-head">
        <h3>商务发布授权账号</h3>
        <span class="sub-text">TikTok API for Business（Organic），与上方 Content Posting 普通发布授权分开存储</span>
      </div>
      <el-table v-loading="businessAccountLoading" :data="businessAccountList" stripe empty-text="暂无商务发布授权账号">
        <el-table-column label="账号" min-width="220">
          <template #default="scope">
            <div class="account-cell">
              <el-avatar :src="scope.row.avatarUrl" :size="34">{{ accountInitial(scope.row) }}</el-avatar>
              <div>
                <div class="main-title">{{ accountDisplayName(scope.row) }}</div>
                <div class="sub-text">{{ scope.row.username || scope.row.openId }}</div>
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="授权" width="110">
          <template #default="scope">
            <el-tag :type="scope.row.authStatus === 'AUTHORIZED' ? 'success' : 'info'">{{ authStatusLabel(scope.row.authStatus) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="Token" width="110">
          <template #default="scope">
            <el-tag :type="tokenStatusType(scope.row.tokenStatus)">{{ tokenStatusLabel(scope.row.tokenStatus) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="Access Token 到期" width="170">
          <template #default="scope">{{ formatTimestamp(scope.row.accessTokenExpireTime) }}</template>
        </el-table-column>
        <el-table-column label="权限范围" min-width="180" show-overflow-tooltip>
          <template #default="scope">{{ scope.row.scopes || '-' }}</template>
        </el-table-column>
        <el-table-column label="失败原因" min-width="180" show-overflow-tooltip>
          <template #default="scope">{{ scope.row.failReason || '-' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="scope">
            <el-button
              v-if="scope.row.authStatus === 'AUTHORIZED' || scope.row.tokenStatus === 'VALID'"
              link
              type="danger"
              @click="unbindBusinessAccount(scope.row)"
              v-hasPermi="['tk:tiktok-account:update']"
            >解绑</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="businessAccountTotal" v-model:page="businessAccountQuery.pageNo" v-model:limit="businessAccountQuery.pageSize" @pagination="getBusinessAccountList" />

      <el-divider />
      <div class="section-head">
        <h3>品牌 TCM 授权账号</h3>
        <span class="sub-text">TikTok One Creator Marketplace 品牌授权，用于拉取官方邀请链接。与商务发布授权、普通发布授权分开存储</span>
      </div>
      <el-table v-loading="tcmAccountLoading" :data="tcmAccountList" stripe empty-text="暂无品牌 TCM 授权账号">
        <el-table-column label="TCM 账户" min-width="220">
          <template #default="scope">
            <div class="main-title">{{ scope.row.displayName || scope.row.ttoTcmAccountId }}</div>
            <div class="sub-text">{{ scope.row.ttoTcmAccountId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="授权" width="110">
          <template #default="scope">
            <el-tag :type="scope.row.authStatus === 'AUTHORIZED' ? 'success' : 'info'">{{ authStatusLabel(scope.row.authStatus) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="权限范围" min-width="180" show-overflow-tooltip>
          <template #default="scope">{{ scope.row.scopes || '-' }}</template>
        </el-table-column>
        <el-table-column label="失败原因" min-width="180" show-overflow-tooltip>
          <template #default="scope">{{ scope.row.failReason || '-' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="scope">
            <el-button
              v-if="scope.row.authStatus === 'AUTHORIZED' || scope.row.tokenStatus === 'VALID'"
              link
              type="danger"
              @click="unbindTcmAccount(scope.row)"
              v-hasPermi="['tk:tiktok-account:update']"
            >解绑</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="tcmAccountTotal" v-model:page="tcmAccountQuery.pageNo" v-model:limit="tcmAccountQuery.pageSize" @pagination="getTcmAccountList" />

      <el-divider />
      <div class="section-head">
        <h3>账号分组</h3>
      </div>
      <el-table v-loading="groupLoading" :data="groupList" stripe>
        <el-table-column label="分组" min-width="180">
          <template #default="scope">
            <div class="main-title">{{ scope.row.name }}</div>
            <div class="sub-text">{{ scope.row.scene || '未设置场景' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="账号数" prop="accountCount" width="90" />
        <el-table-column label="标签" prop="labels" min-width="160" />
        <el-table-column label="备注" prop="remark" min-width="220" show-overflow-tooltip />
        <el-table-column label="状态" width="90">
          <template #default="scope">
            <el-tag :type="scope.row.status === 0 ? 'success' : 'info'">{{ scope.row.status === 0 ? '启用' : '禁用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="150" fixed="right">
          <template #default="scope">
            <el-button link type="primary" @click="openGroupForm(scope.row)" v-hasPermi="['tk:tiktok-account-group:manage']">编辑</el-button>
            <el-button link type="danger" @click="deleteGroup(scope.row.id)" v-hasPermi="['tk:tiktok-account-group:manage']">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="groupTotal" v-model:page="groupQuery.pageNo" v-model:limit="groupQuery.pageSize" @pagination="getGroupList" />
    </ContentWrap>


    <ContentWrap v-if="activeTab === 'tasks'">
      <el-form :model="taskQuery" ref="taskQueryFormRef" :inline="true" label-width="90px" class="-mb-15px">
        <el-form-item label="关键词" prop="keyword">
          <el-input v-model="taskQuery.keyword" placeholder="标题 / 文案" clearable class="!w-240px" @keyup.enter="getTaskList" />
        </el-form-item>
        <el-form-item label="流水号" prop="businessTraceId">
          <el-input v-model="taskQuery.businessTraceId" placeholder="请输入业务流水号" clearable class="!w-260px" @keyup.enter="getTaskList" />
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-select v-model="taskQuery.status" clearable placeholder="请选择状态" class="!w-180px">
            <el-option v-for="status in publishStatuses" :key="status" :label="publishStatusLabel(status)" :value="status" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button @click="handleTaskQuery"><Icon icon="ep:search" class="mr-5px" /> 搜索</el-button>
          <el-button @click="resetTaskQuery"><Icon icon="ep:refresh" class="mr-5px" /> 重置</el-button>
        </el-form-item>
      </el-form>

      <el-table v-loading="taskLoading" :data="taskList" stripe>
        <el-table-column label="发布任务" min-width="240">
          <template #default="scope">
            <div class="main-title">{{ scope.row.title }}</div>
            <div class="trace-line">
              <span>流水号：{{ scope.row.businessTraceId || '-' }}</span>
              <el-button
                v-if="scope.row.businessTraceId"
                link
                type="primary"
                @click="copyBusinessTraceId(scope.row.businessTraceId)"
              >
                复制
              </el-button>
            </div>
            <div class="sub-text">{{ scope.row.mediaType === 'PHOTO' ? '图文发布' : displayVideoFileName(scope.row.videoUrl) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="模式" width="140">
          <template #default="scope">{{ postModeLabel(scope.row.postMode) }}</template>
        </el-table-column>
        <el-table-column label="账号" width="170">
          <template #default="scope">
            {{ scope.row.accountCount }} / 成功 {{ scope.row.successCount }} / 失败 {{ scope.row.failedCount }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="130">
          <template #default="scope">
            <el-tag :type="publishStatusType(scope.row.status)">{{ publishStatusLabel(scope.row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="计划发布时间" width="180">
          <template #default="scope">{{ formatTimestamp(scope.row.scheduledAt) }}</template>
        </el-table-column>
        <el-table-column label="失败原因" min-width="200" show-overflow-tooltip>
          <template #default="scope">{{ failReasonLabel(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="创建时间" width="170">
          <template #default="scope">{{ formatTimestamp(scope.row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="250" fixed="right">
          <template #default="scope">
            <el-button link type="primary" @click="openTaskDetails(scope.row)">明细</el-button>
            <el-button
              v-if="scope.row.status !== 'SCHEDULED'"
              link
              type="success"
              @click="syncTask(scope.row.id)"
            >
              同步
            </el-button>
            <template v-if="scope.row.status === 'SCHEDULED'">
              <el-button link type="primary" @click="openRescheduleDialog(scope.row)">改期</el-button>
              <el-button link type="danger" @click="cancelScheduledTask(scope.row)">取消</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="taskTotal" v-model:page="taskQuery.pageNo" v-model:limit="taskQuery.pageSize" @pagination="getTaskList" />
    </ContentWrap>


    <ContentWrap v-if="activeTab === 'details'">
      <el-form :model="detailQuery" ref="detailQueryFormRef" :inline="true" label-width="90px" class="-mb-15px">
        <el-form-item label="关键词" prop="keyword">
          <el-input v-model="detailQuery.keyword" placeholder="账号 / Publish ID" clearable class="!w-240px" @keyup.enter="getDetailList" />
        </el-form-item>
        <el-form-item label="流水号" prop="businessTraceId">
          <el-input v-model="detailQuery.businessTraceId" placeholder="请输入业务流水号" clearable class="!w-260px" @keyup.enter="getDetailList" />
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-select v-model="detailQuery.status" clearable placeholder="请选择状态" class="!w-180px">
            <el-option v-for="status in publishStatuses" :key="status" :label="publishStatusLabel(status)" :value="status" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button @click="handleDetailQuery"><Icon icon="ep:search" class="mr-5px" /> 搜索</el-button>
          <el-button @click="resetDetailQuery"><Icon icon="ep:refresh" class="mr-5px" /> 重置</el-button>
        </el-form-item>
      </el-form>

      <el-table v-loading="detailLoading" :data="detailList" stripe>
        <el-table-column label="账号" prop="accountDisplayName" min-width="160" />
        <el-table-column label="流水号" min-width="220" show-overflow-tooltip>
          <template #default="scope">
            <span>{{ scope.row.businessTraceId || '-' }}</span>
            <el-button
              v-if="scope.row.businessTraceId"
              link
              type="primary"
              @click="copyBusinessTraceId(scope.row.businessTraceId)"
            >
              复制
            </el-button>
          </template>
        </el-table-column>
        <el-table-column label="任务ID" prop="publishTaskId" width="90" />
        <el-table-column label="模式" width="130">
          <template #default="scope">{{ postModeLabel(scope.row.postMode) }}</template>
        </el-table-column>
        <el-table-column label="TikTok状态" prop="tiktokStatus" width="150">
          <template #default="scope">{{ tiktokStatusLabel(scope.row.tiktokStatus) }}</template>
        </el-table-column>
        <el-table-column label="本地状态" width="120">
          <template #default="scope">
            <el-tag :type="publishStatusType(scope.row.status)">{{ publishStatusLabel(scope.row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="Publish ID" prop="publishId" min-width="180" show-overflow-tooltip />
        <el-table-column label="发布链接" min-width="240" show-overflow-tooltip>
          <template #default="scope">
            <div v-if="scope.row.publishUrl" class="publish-url-cell">
              <el-link :href="scope.row.publishUrl" target="_blank" type="primary">
                {{ scope.row.publishUrl }}
              </el-link>
              <el-button link type="primary" @click="openPublishUrlDialog(scope.row)">编辑</el-button>
            </div>
            <el-button v-else link type="primary" @click="openPublishUrlDialog(scope.row)">
              登记链接
            </el-button>
          </template>
        </el-table-column>
        <el-table-column label="公开视频" width="130">
          <template #default="scope">
            <el-button v-if="scope.row.publicPostCount" link type="primary" @click="openPublicPostDialog(scope.row)">
              {{ scope.row.publicPostCount }} 条
            </el-button>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="链接状态" width="150">
          <template #default="scope">
            <el-tag :type="linkCaptureStatusType(scope.row.linkCaptureStatus)">
              {{ linkCaptureStatusLabel(scope.row.linkCaptureStatus) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="失败原因" min-width="240" show-overflow-tooltip>
          <template #default="scope">{{ detailFailureLabel(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="重试" prop="retryCount" width="80" />
        <el-table-column label="同步时间" width="170">
          <template #default="scope">{{ formatTimestamp(scope.row.lastSyncTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right">
          <template #default="scope">
            <el-button v-if="scope.row.publishId" link type="primary" @click="syncPublishLinks(scope.row)">
              重新获取链接
            </el-button>
            <el-button
              link
              type="warning"
              :loading="retryingDetailIds.has(scope.row.id)"
              :disabled="scope.row.status !== 'FAILED' || retryingDetailIds.has(scope.row.id)"
              @click="retryDetail(scope.row)"
              v-hasPermi="['tk:tiktok-publish:retry']"
            >
              重试
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="detailTotal" v-model:page="detailQuery.pageNo" v-model:limit="detailQuery.pageSize" @pagination="getDetailList" />
    </ContentWrap>

    <el-dialog v-model="publicPostDialogVisible" title="TikTok 公开视频" width="900px">
      <el-table v-loading="publicPostLoading" :data="publicPostList" stripe>
        <el-table-column label="封面" width="90">
          <template #default="scope">
            <el-image v-if="scope.row.coverUrl" :src="scope.row.coverUrl" fit="cover" class="post-cover" />
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="标题" prop="title" min-width="180" show-overflow-tooltip />
        <el-table-column label="公开视频 ID" prop="publicPostId" min-width="190" show-overflow-tooltip />
        <el-table-column label="链接" min-width="220" show-overflow-tooltip>
          <template #default="scope">
            <el-link v-if="scope.row.shareUrl" :href="scope.row.shareUrl" target="_blank" type="primary">
              打开 TikTok
            </el-link>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="150">
          <template #default="scope">{{ publicPostStatusLabel(scope.row.status) }}</template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="publicPostDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="publishUrlDialogVisible" title="登记发布链接" width="560px">
      <el-form ref="publishUrlFormRef" :model="publishUrlForm" :rules="publishUrlRules" label-width="110px">
        <el-form-item label="生成任务ID">
          <el-input :model-value="publishUrlForm.generationTaskId" disabled />
        </el-form-item>
        <el-form-item label="发布明细ID">
          <el-input :model-value="publishUrlForm.publishDetailId || '-'" disabled />
        </el-form-item>
        <el-form-item label="发布链接" prop="publishUrl">
          <el-input v-model="publishUrlForm.publishUrl" placeholder="请输入 TikTok 发布链接" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="publishUrlDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="publishUrlSubmitting" @click="submitPublishUrl">保存</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="publishDrawerVisible" title="发布到 TikTok" size="520px" @close="invalidatePhotoUpload" @closed="resetPublishSource">
      <el-form ref="publishFormRef" :model="publishForm" :rules="publishRules" label-width="110px">
        <el-form-item label="发布类型">
          <el-segmented v-model="publishForm.mediaType" :disabled="publishUploadLoading || publishLoading" :options="[{ label: '视频', value: 'VIDEO' }, { label: '图文', value: 'PHOTO' }]" />
        </el-form-item>
        <el-form-item v-if="publishForm.mediaType === 'PHOTO'" label="上传图片">
          <div class="photo-publish-content">
            <input ref="photoFileInput" type="file" accept="image/jpeg,image/webp,image/png,image/gif,image/heic,image/heif,.jpg,.jpeg,.webp,.png,.gif,.heic,.heif" multiple class="hidden" @change="handlePhotoFilesChange" />
            <el-button :loading="publishUploadLoading" :disabled="photoMedia.length >= 35 || publishLoading" @click="photoFileInput?.click()">添加图片（{{ photoMedia.length }}/35）</el-button>
            <div class="sub-text">支持 JPEG / WebP / PNG / GIF / HEIC / HEIF，单张不超过 20MB。服务端转为 JPEG，最长边 1920、短边 1080，不放大小图；透明区域填白，动画只取首个显示画面。按下方顺序发布。</div>
            <el-progress v-if="publishUploadLoading" :percentage="publishUploadPercent" />
            <div v-if="publishUploadError" class="upload-error">{{ publishUploadError }}</div>
            <div class="photo-publish-grid">
              <div v-for="(photo, index) in photoMedia" :key="photo.id" class="photo-publish-item">
                <img v-if="photo.preview" :src="photo.preview" :alt="photo.fileName" />
                <div v-else class="sub-text">{{ photo.status === 'FAILED' ? '转换失败' : photo.status === 'UPLOADING' ? '正在上传' : '正在转换' }}：{{ photo.fileName }}</div>
                <div v-if="photo.error" class="upload-error">{{ photo.error }}</div>
                <el-radio v-model="publishForm.photoCoverIndex" :value="index" :disabled="publishLoading">{{ index + 1 }} · 封面</el-radio>
                <div>
                  <el-button size="small" :disabled="!index || publishLoading" :aria-label="`前移第 ${index + 1} 张图片`" @click="movePublishPhoto(index, -1)">前移</el-button>
                  <el-button size="small" :disabled="index === photoMedia.length - 1 || publishLoading" :aria-label="`后移第 ${index + 1} 张图片`" @click="movePublishPhoto(index, 1)">后移</el-button>
                  <el-button v-if="photo.status === 'FAILED'" size="small" :disabled="publishUploadLoading || publishLoading" @click="retryPublishPhoto(photo.id)">重试</el-button>
                  <el-button size="small" type="danger" link :disabled="publishLoading" @click="removePublishPhoto(index)">移除</el-button>
                </div>
              </div>
            </div>
          </div>
        </el-form-item>
        <el-form-item v-if="publishForm.mediaType === 'VIDEO'" label="视频来源">
          <el-segmented v-model="publishForm.sourceType" :options="[{ label: '系统成片', value: 'GENERATED' }, { label: '用户上传', value: 'UPLOADED' }]" />
        </el-form-item>
        <el-form-item v-if="publishForm.mediaType === 'VIDEO' && publishForm.sourceType === 'UPLOADED'" label="上传视频">
          <input ref="publishFileInput" type="file" accept="video/mp4,video/quicktime,video/webm" class="hidden" @change="handlePublishFileChange" />
          <el-button type="primary" plain :loading="publishUploadLoading" @click="publishFileInput?.click()">
            <Icon icon="ep:upload" class="mr-5px" /> 选择视频
          </el-button>
          <span v-if="uploadedPublishMedia" class="sub-text">{{ uploadedPublishMedia.fileName }}</span>
          <el-progress v-if="publishUploadLoading || publishUploadPercent > 0" :percentage="publishUploadPercent" />
          <span v-if="publishUploadError" class="upload-error">{{ publishUploadError }}</span>
        </el-form-item>
        <el-form-item v-if="publishForm.mediaType === 'VIDEO' && publishForm.sourceType === 'GENERATED'" label="成片任务">
          <div>
            <div class="main-title">{{ selectedVideo?.title || '-' }}</div>
            <div v-if="selectedVideo?.scriptTitle" class="sub-text">文案标题：{{ selectedVideo.scriptTitle }}</div>
            <div class="trace-line">
              <span>流水号：{{ selectedVideo?.businessTraceId || '-' }}</span>
              <el-button
                v-if="selectedVideo?.businessTraceId"
                link
                type="primary"
                @click="copyBusinessTraceId(selectedVideo.businessTraceId)"
              >
                复制
              </el-button>
            </div>
            <div class="sub-text">{{ displayVideoFileName(selectedVideo?.outputUrl) }}</div>
          </div>
        </el-form-item>
        <el-form-item label="发布标题" prop="title">
          <el-input v-model="publishForm.title" :maxlength="publishForm.mediaType === 'PHOTO' ? 90 : 255" show-word-limit />
        </el-form-item>
        <el-form-item label="发布文案" prop="caption">
          <el-input v-model="publishForm.caption" type="textarea" :rows="4" :maxlength="publishForm.mediaType === 'PHOTO' ? 4000 : 2200" show-word-limit />
        </el-form-item>
        <el-form-item label="发布账号">
          <el-select v-model="publishForm.accountIds" multiple filterable clearable class="!w-full" placeholder="请选择账号">
            <el-option v-for="account in accountList" :key="account.id" :label="accountOptionLabel(account)" :value="account.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="账号分组">
          <el-select v-model="publishForm.groupIds" multiple filterable clearable class="!w-full" placeholder="请选择账号分组">
            <el-option v-for="group in groupOptions" :key="group.id" :label="groupOptionLabel(group)" :value="group.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="发布模式" prop="postMode">
          <el-segmented v-model="publishForm.postMode" :options="postModeOptions" />
          <div v-if="publishForm.mediaType === 'PHOTO' && publishForm.postMode === 'UPLOAD_TO_INBOX'" class="sub-text">上传后需在 TikTok 收件箱通知中继续编辑并完成发布。</div>
        </el-form-item>
        <el-form-item label="发布时间">
          <el-segmented
            v-model="publishForm.scheduleMode"
            :options="[{ label: '立即发布', value: 'IMMEDIATE' }, { label: '定时发布', value: 'SCHEDULED' }]"
            @change="handleScheduleModeChange"
          />
        </el-form-item>
        <el-form-item v-if="publishForm.scheduleMode === 'SCHEDULED'" label="计划时间" prop="scheduledAt">
          <el-date-picker
            v-model="publishForm.scheduledAt"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ssZ"
            placeholder="请选择未来发布时间"
            class="!w-full"
          />
          <div class="sub-text">定时发布首版仅支持单个账号和直接发布，提交后可在发布任务中改期或取消。</div>
        </el-form-item>
        <el-form-item v-if="publishForm.mediaType === 'VIDEO' || publishForm.postMode === 'DIRECT_POST'" label="隐私" prop="privacyLevel">
          <el-select v-model="publishForm.privacyLevel" clearable class="!w-full" :loading="photoCreatorLoading" placeholder="请选择隐私设置">
            <el-option v-for="option in publishPrivacyOptions" :key="option" :label="privacyOptionLabel(option)" :value="option" />
          </el-select>
          <div v-if="photoCreatorError" class="upload-error">
            {{ photoCreatorError }}
            <el-button link type="primary" :loading="photoCreatorLoading" @click="loadPhotoCreators">重试读取权限</el-button>
          </div>
          <div v-if="publishForm.mediaType === 'PHOTO'" class="sub-text">根据所选账号当前权限显示共同可用的选项。</div>
        </el-form-item>
        <el-form-item label="互动">
          <div class="check-row">
            <el-checkbox v-model="publishForm.allowComment" :disabled="publishForm.mediaType === 'PHOTO' && photoCommentDisabled">允许评论</el-checkbox>
            <el-checkbox v-if="publishForm.mediaType === 'VIDEO'" v-model="publishForm.allowDuet">允许合拍</el-checkbox>
            <el-checkbox v-if="publishForm.mediaType === 'VIDEO'" v-model="publishForm.allowStitch">允许拼接</el-checkbox>
          </div>
        </el-form-item>
        <el-form-item label="内容标识">
          <div class="check-row">
            <el-checkbox v-model="publishForm.aigcContent">AIGC</el-checkbox>
            <el-checkbox v-model="publishForm.commercialContent">商业内容</el-checkbox>
            <el-checkbox v-model="publishForm.brandContent">品牌内容</el-checkbox>
          </div>
        </el-form-item>
        <el-form-item v-if="publishForm.mediaType === 'PHOTO' && publishForm.postMode === 'DIRECT_POST'" label="配乐">
          <el-checkbox v-model="publishForm.autoAddMusic">由 TikTok 自动添加推荐音乐</el-checkbox>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="publishDrawerVisible = false">取消</el-button>
        <el-button type="primary" :loading="publishLoading" :disabled="publishUploadLoading || (publishForm.mediaType === 'PHOTO' && !photosReady)" @click="submitPublish">开始发布</el-button>
      </template>
    </el-drawer>

    <el-dialog v-model="rescheduleDialogVisible" title="修改计划发布时间" width="460px">
      <el-form label-width="100px">
        <el-form-item label="计划时间">
          <el-date-picker
            v-model="rescheduleForm.scheduledAt"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ssZ"
            placeholder="请选择未来发布时间"
            class="!w-full"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rescheduleDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="rescheduleSubmitting" @click="rescheduleTask">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog title="TikTok 二维码授权" v-model="qrDialogVisible" width="420px">
      <div class="qr-box">
        <Qrcode v-if="qrInfo.qrcodeUrl" :text="qrInfo.qrcodeUrl" :width="220" />
        <el-empty v-else description="二维码未生成" />
        <el-tag :type="qrStatusType(qrInfo.status)">{{ qrInfo.status || '-' }}</el-tag>
        <p v-if="qrInfo.failReason" class="danger-text">{{ failReasonLabel(qrInfo) }}</p>
      </div>
      <template #footer>
        <el-button @click="qrDialogVisible = false">关闭</el-button>
        <el-button type="primary" @click="pollQrStatus">刷新状态</el-button>
      </template>
    </el-dialog>

    <el-dialog :title="accountForm.id ? '账号发布配置' : '账号发布配置'" v-model="accountDialogVisible" width="560px">
      <el-form :model="accountForm" label-width="110px">
        <el-form-item label="账号">
          <span>{{ accountDisplayName(accountForm as TkTiktokAccountVO) }}</span>
        </el-form-item>
        <el-form-item label="账号备注名">
          <el-input
            v-model="accountForm.displayName"
            maxlength="64"
            show-word-limit
            placeholder="例如：美国主账号 / 美妆账号A"
          />
        </el-form-item>
        <el-form-item label="默认隐私">
          <el-select v-model="accountForm.defaultPrivacyLevel" clearable class="!w-full">
            <el-option label="Self only" value="SELF_ONLY" />
            <el-option label="好友可见" value="MUTUAL_FOLLOW_FRIENDS" />
            <el-option label="粉丝可见" value="FOLLOWER_OF_CREATOR" />
            <el-option label="公开" value="PUBLIC_TO_EVERYONE" />
          </el-select>
        </el-form-item>
        <el-form-item label="默认互动">
          <div class="check-row">
            <el-checkbox v-model="accountForm.allowComment">评论</el-checkbox>
            <el-checkbox v-model="accountForm.allowDuet">合拍</el-checkbox>
            <el-checkbox v-model="accountForm.allowStitch">拼接</el-checkbox>
          </div>
        </el-form-item>
        <el-form-item label="内容标识">
          <div class="check-row">
            <el-checkbox v-model="accountForm.aigcContent">AIGC</el-checkbox>
            <el-checkbox v-model="accountForm.commercialContent">商业内容</el-checkbox>
            <el-checkbox v-model="accountForm.brandContent">品牌内容</el-checkbox>
          </div>
        </el-form-item>
        <el-form-item label="标签">
          <el-input v-model="accountForm.labels" placeholder="多个标签用逗号分隔" />
        </el-form-item>
        <el-form-item label="Status">
          <el-switch v-model="accountEnabled" active-text="启用" inactive-text="禁用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="accountDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitAccountConfig">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog :title="groupForm.id ? '编辑账号分组' : '新建账号分组'" v-model="groupDialogVisible" width="620px">
      <el-form ref="groupFormRef" :model="groupForm" :rules="groupRules" label-width="110px">
        <el-form-item label="分组名称" prop="name">
          <el-input v-model="groupForm.name" maxlength="128" />
        </el-form-item>
        <el-form-item label="使用场景" prop="scene">
          <el-input v-model="groupForm.scene" placeholder="如：美妆账号矩阵、北美测评号" />
        </el-form-item>
        <el-form-item label="账号" prop="accountIds">
          <el-select v-model="groupForm.accountIds" multiple filterable clearable class="!w-full">
            <el-option v-for="account in groupAccountOptions" :key="account.id" :label="accountOptionLabel(account)" :value="account.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="标签" prop="labels">
          <el-input v-model="groupForm.labels" />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="groupForm.remark" type="textarea" :rows="3" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="groupDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitGroupForm">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import MetaPublishPanel from './components/MetaPublishPanel.vue'
import TiktokShopWorkspace from './components/TiktokShopWorkspace.vue'
import TiktokDualTest from './components/TiktokDualTest.vue'
import TiktokOnePublishPanel from './components/TiktokOnePublishPanel.vue'
import { shopStartup } from './components/tiktokShopBehavior'
import { hasPermission } from '@/directives/permission/hasPermi'
import { Qrcode } from '@/components/Qrcode'
import { TkGenerationApi } from '@/api/tk/generation'
import type { TkGenerationTaskVO } from '@/api/tk/generation'
import { useTkI18n } from '@/hooks/web/useTkI18n'
import {
  TkOpenTiktokPublishQueueApi,
  TkTiktokAccountApi,
  TkTiktokBusinessAccountApi,
  type TkTiktokBusinessAccountVO,
  TkTiktokTtoTcmAccountApi,
  type TkTiktokTtoTcmAccountVO,
  TkTiktokAccountGroupApi,
  TkTiktokPublishApi,
  TkVideoPublishCenterApi
} from '@/api/tk/videoPublishCenter'
import { uploadTikTokMediaInChunks } from '@/utils/tiktokMediaUpload'
import { validatePhotoSelection, movePhoto, removePhoto, photoPublishSource, pollPhotoUpload, photoCreatorErrorMessage } from '@/utils/tiktokPhotoPublish'
import { publishTransferLabel, publishQueueStageLabel, publishCallbackLabel } from '@/utils/tiktokPublishDiagnostics'
import { getTkUploadErrorMessage } from '@/utils/tkChunkUpload'
import { formatDate, formatTimestamp } from '@/utils/formatTime'
import type {
  TkOpenTiktokPublishQueueDetailVO,
  TkOpenTiktokPublishQueueSummaryVO,
  TkTiktokAccountGroupVO,
  TkTiktokAccountVO,
  TkTiktokPublishDetailVO,
  TkTiktokPublishPostVO,
  TkTiktokPublishTaskVO
} from '@/api/tk/videoPublishCenter'

defineOptions({ name: 'TkVideoPublishCenter' })

const message = useMessage()
const { tt, tText } = useTkI18n()
const router = useRouter()
const { currentRoute } = router
const TIKTOK_AUTH_MESSAGE_TYPE = 'TK_TIKTOK_AUTH_RESULT'
const TIKTOK_BUSINESS_AUTH_MESSAGE_TYPE = 'TK_TIKTOK_BUSINESS_AUTH_RESULT'
const MAX_TIKTOK_VIDEO_SIZE = 2_000_000_000

const formatAge = (seconds?: number) => {
  if (seconds === undefined || seconds === null || seconds <= 0) return '-'
  if (seconds < 60) return `${seconds}s`
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) return `${minutes}m`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours}h ${minutes % 60}m`
  return `${Math.floor(hours / 24)}d ${hours % 24}h`
}

type TkTiktokAuthMessage = {
  source?: string
  type?: string
  success?: boolean
  message?: string
}

const activeTab = ref<'videos' | 'accounts' | 'tasks' | 'details' | 'meta' | 'shop' | 'tiktokOne'>('videos')
const tiktokOneSource = ref<TkGenerationTaskVO>()
const openTiktokOne = (source: TkGenerationTaskVO) => {
  tiktokOneSource.value = source
  activeTab.value = 'tiktokOne'
}
const shopAvailable = computed(() => hasPermission(['tk:tiktok-shop-account:query']) && hasPermission(['tk:video-publish-center:query']))
const shopWorkspacePath = computed(() =>
  hasPermission(['tk:tiktok-shop-workspace:query']) && router.hasRoute('TkTiktokShopWorkspace')
    ? { name: 'TkTiktokShopWorkspace' }
    : undefined
)
const shopOnlyStartup = computed(() => shopStartup((permissions) => hasPermission(permissions)).shopOnly)
const overview = reactive({
  authorizedAccountCount: 0,
  pendingPublishCount: 0,
  failedPublishCount: 0,
  tokenAbnormalCount: 0
})

const overviewCards = computed(() => [
  { label: tt('publish.overview.authorizedAccounts'), value: overview.authorizedAccountCount, icon: 'ep:user-filled' },
  { label: tt('publish.overview.pendingPublishes'), value: overview.pendingPublishCount, icon: 'ep:video-play' },
  { label: tt('publish.overview.failedTasks'), value: overview.failedPublishCount, icon: 'ep:warning-filled' },
  { label: tt('publish.overview.tokenIssues'), value: overview.tokenAbnormalCount, icon: 'ep:circle-close-filled' }
])

const queueLoading = ref(false)
const queueActionLoading = ref(false)
const queueDetails = ref<TkOpenTiktokPublishQueueDetailVO[]>([])
const queueStatus = ref('')
const queueDate = ref<string>()
const queueSummary = reactive<TkOpenTiktokPublishQueueSummaryVO>({
  date: '',
  pendingCount: 0,
  runningCount: 0,
  uploadingCount: 0,
  recoveryCount: 0,
  staleCount: 0,
  scheduledCount: 0,
  oldestPendingSeconds: undefined,
  refreshedAt: undefined,
  attention: []
})
const queueCards = computed(() => [
  { label: '待执行', value: queueSummary.pendingCount },
  { label: '执行中', value: queueSummary.runningCount },
  { label: '上传中', value: queueSummary.uploadingCount },
  { label: '待核验', value: queueSummary.recoveryCount },
  { label: '卡顿', value: queueSummary.staleCount },
  { label: '定时等待', value: queueSummary.scheduledCount },
  { label: '最老待执行', value: formatAge(queueSummary.oldestPendingSeconds) }
])

const videoLoading = ref(false)
const videoList = ref<TkGenerationTaskVO[]>([])
const videoTotal = ref(0)
const videoQueryFormRef = ref()
const videoQuery = reactive({ pageNo: 1, pageSize: 10, title: undefined, status: 'SUCCESS' })

const accountLoading = ref(false)
const accountList = ref<TkTiktokAccountVO[]>([])
const accountTotal = ref(0)
const accountQueryFormRef = ref()
const accountQuery = reactive({ pageNo: 1, pageSize: 10, keyword: undefined, tokenStatus: undefined, authStatus: undefined })

const businessAccountLoading = ref(false)
const businessAccountList = ref<TkTiktokBusinessAccountVO[]>([])
const businessAccountTotal = ref(0)
const businessAccountQuery = reactive({ pageNo: 1, pageSize: 10 })
const businessAuthWindow = ref<Window | null>(null)
const tcmAccountLoading = ref(false)
const tcmAccountList = ref<TkTiktokTtoTcmAccountVO[]>([])
const tcmAccountTotal = ref(0)
const tcmAccountQuery = reactive({ pageNo: 1, pageSize: 10 })
const tcmAuthWindow = ref<Window | null>(null)

const groupLoading = ref(false)
const groupList = ref<TkTiktokAccountGroupVO[]>([])
const groupOptions = computed(() => groupList.value.filter((group) => group.id !== undefined) as Array<TkTiktokAccountGroupVO & { id: number }>)
const groupAccountOptions = computed(() => accountList.value)
const groupTotal = ref(0)
const groupQuery = reactive({ pageNo: 1, pageSize: 10, keyword: undefined, status: undefined })

const taskLoading = ref(false)
const taskList = ref<TkTiktokPublishTaskVO[]>([])
const taskTotal = ref(0)
const taskQueryFormRef = ref()
const taskQuery = reactive({ pageNo: 1, pageSize: 10, keyword: undefined, businessTraceId: undefined, status: undefined })

const detailLoading = ref(false)
const detailList = ref<TkTiktokPublishDetailVO[]>([])
const detailTotal = ref(0)
const detailQueryFormRef = ref()
const detailQuery = reactive({ pageNo: 1, pageSize: 10, publishTaskId: undefined, keyword: undefined, businessTraceId: undefined, status: undefined })
const retryingDetailIds = ref(new Set<number>())
let publishStatusTimer: number | undefined

const publicPostDialogVisible = ref(false)
const publicPostLoading = ref(false)
const publicPostList = ref<TkTiktokPublishPostVO[]>([])
const publicPostTotal = ref(0)

const publishUrlDialogVisible = ref(false)
const publishUrlSubmitting = ref(false)
const publishUrlFormRef = ref()
const publishUrlForm = reactive({
  generationTaskId: undefined as number | undefined,
  publishDetailId: undefined as number | undefined,
  publishUrl: ""
})
const publishUrlRules = {
  publishUrl: [{ required: true, message: "发布链接不能为空", trigger: "blur" }]
}

const publishDrawerVisible = ref(false)
const publishLoading = ref(false)
const publishFormRef = ref()
const selectedVideo = ref<TkGenerationTaskVO>()
const publishFileInput = ref<HTMLInputElement>()
const photoFileInput = ref<HTMLInputElement>()
type PublishPhotoItem = { id: number; fileName: string; preview: string; original: File; status: string; uploadId?: string; mediaId?: number; error?: string; attempt: number }
const photoMedia = ref<PublishPhotoItem[]>([])
let nextPhotoId = 0
const photosReady = computed(() => photoMedia.value.length > 0 && photoMedia.value.every((p) => p.status === 'READY' && !!p.mediaId))
let photoUploadVersion = 0
const publishUploadLoading = ref(false)
const publishUploadPercent = ref(0)
const publishUploadError = ref('')
const uploadedPublishMedia = ref<{ id: number; fileName: string; fileUrl: string }>()
const publishForm = reactive({
  generationTaskId: undefined as number | undefined,
  uploadedVideoId: undefined as number | undefined,
  mediaType: 'VIDEO' as 'VIDEO' | 'PHOTO',
  photoCoverIndex: 0,
  autoAddMusic: false,
  sourceType: 'GENERATED' as 'GENERATED' | 'UPLOADED',
  coverTimestampMs: 1000,
  accountIds: [] as number[],
  groupIds: [] as number[],
  title: '',
  caption: '',
  postMode: 'DIRECT_POST',
  scheduleMode: 'IMMEDIATE' as 'IMMEDIATE' | 'SCHEDULED',
  scheduledAt: undefined as string | undefined,
  privacyLevel: 'SELF_ONLY',
  allowComment: true,
  allowDuet: false,
  allowStitch: false,
  commercialContent: false,
  brandContent: false,
  aigcContent: true
})
const publishRules = {
  title: [{ required: true, message: '发布标题不能为空', trigger: 'blur' }],
  postMode: [{ required: true, message: '请选择发布模式', trigger: 'change' }]
}
const photoCreatorLoading = ref(false)
const photoCreatorError = ref('')
const photoCreators = ref<Record<string, { privacyLevelOptions: string[]; commentDisabled: boolean }>>({})
let photoCreatorVersion = 0
const publishPrivacyOptions = computed(() => {
  if (publishForm.mediaType === 'VIDEO') return ['SELF_ONLY', 'MUTUAL_FOLLOW_FRIENDS', 'FOLLOWER_OF_CREATOR', 'PUBLIC_TO_EVERYONE']
  const creators = Object.values(photoCreators.value)
  return creators.length ? creators[0].privacyLevelOptions.filter((option) => creators.every((c) => c.privacyLevelOptions.includes(option))) : []
})
const photoCommentDisabled = computed(() => Object.values(photoCreators.value).some((c) => c.commentDisabled))
const privacyOptionLabel = (value: string) => ({ SELF_ONLY: '仅自己', MUTUAL_FOLLOW_FRIENDS: '好友可见', FOLLOWER_OF_CREATOR: '粉丝可见', PUBLIC_TO_EVERYONE: '公开' }[value] || value)
const loadPhotoCreators = async () => {
  const version = ++photoCreatorVersion
  photoCreators.value = {}
  photoCreatorError.value = ''
  photoCreatorLoading.value = false
  if (!publishDrawerVisible.value || publishForm.mediaType !== 'PHOTO' || publishForm.postMode !== 'DIRECT_POST') return
  publishForm.privacyLevel = ''
  if (!publishForm.accountIds.length && !publishForm.groupIds.length) return
  photoCreatorLoading.value = true
  try {
    const creators = await TkTiktokPublishApi.queryCreators({ accountIds: publishForm.accountIds, groupIds: publishForm.groupIds })
    if (version !== photoCreatorVersion) return
    photoCreators.value = creators
    if (photoCommentDisabled.value) publishForm.allowComment = false
    if (!publishPrivacyOptions.value.length) photoCreatorError.value = '所选账号没有共同可用的隐私设置，请调整账号选择'
  } catch (error: any) {
    if (version === photoCreatorVersion) photoCreatorError.value = photoCreatorErrorMessage(error)
  } finally {
    if (version === photoCreatorVersion) photoCreatorLoading.value = false
  }
}
watch(() => [publishDrawerVisible.value, publishForm.mediaType, publishForm.postMode, publishForm.accountIds.join(','), publishForm.groupIds.join(',')], loadPhotoCreators)
const rescheduleDialogVisible = ref(false)
const rescheduleSubmitting = ref(false)
const rescheduleForm = reactive({
  taskId: undefined as number | undefined,
  scheduledAt: undefined as string | undefined
})
const postModeOptions = [
  { label: '直接发布', value: 'DIRECT_POST' },
  { label: '发送草稿箱', value: 'UPLOAD_TO_INBOX' }
]

const qrDialogVisible = ref(false)
const qrInfo = reactive({ clientTicket: '', qrcodeUrl: '', status: '', failReason: '' })

const accountDialogVisible = ref(false)
const accountForm = reactive<Partial<TkTiktokAccountVO>>({})
const accountEnabled = computed({
  get: () => accountForm.status !== 1,
  set: (value: boolean) => (accountForm.status = value ? 0 : 1)
})

const groupDialogVisible = ref(false)
const groupFormRef = ref()
const groupForm = reactive<TkTiktokAccountGroupVO>({
  name: '',
  companyId: undefined,
  scene: '',
  labels: '',
  remark: '',
  status: 0,
  accountIds: []
})
const groupRules = {
  name: [{ required: true, message: '鍒嗙粍鍚嶇О涓嶈兘涓虹┖', trigger: 'blur' }]
}

const publishStatuses = ['SCHEDULED', 'PENDING', 'PROCESSING', 'SUCCESS', 'PARTIAL_SUCCESS', 'FAILED', 'CANCELLED']
const redirectAuthWindow = ref<Window | null>(null)

const copyBusinessTraceId = async (businessTraceId?: string) => {
  if (!businessTraceId) return
  await navigator.clipboard.writeText(businessTraceId)
  message.success('业务流水号已复制')
}

const getOverview = async () => {
  const data = await TkVideoPublishCenterApi.getOverview()
  Object.assign(overview, data)
}

const loadQueue = async () => {
  if (!hasPermission(['tk:open-tiktok-publish:queue-query'])) return
  queueLoading.value = true
  try {
    const [summary, details] = await Promise.all([
      TkOpenTiktokPublishQueueApi.getSummary(queueDate.value),
      TkOpenTiktokPublishQueueApi.getDetails({ limit: 200, date: queueDate.value, status: queueStatus.value || undefined })
    ])
    Object.assign(queueSummary, summary)
    queueDetails.value = details || []
  } finally {
    queueLoading.value = false
  }
}

const resumeQueue = async () => {
  if (queueActionLoading.value) return
  queueActionLoading.value = true
  try {
    const count = await TkOpenTiktokPublishQueueApi.resume()
    message.success(`已恢复 ${count || 0} 条待执行明细`)
    await loadQueue()
  } finally {
    queueActionLoading.value = false
  }
}

const syncQueue = async () => {
  if (queueActionLoading.value) return
  queueActionLoading.value = true
  try {
    const count = await TkOpenTiktokPublishQueueApi.sync()
    message.success(`已同步 ${count || 0} 条卡顿明细`)
    await loadQueue()
  } finally {
    queueActionLoading.value = false
  }
}

const retryQueueDetail = async (row: TkOpenTiktokPublishQueueDetailVO) => {
  if (!row.canRetry || queueActionLoading.value) return
  await message.confirm(`确认重试明细「${row.detailId}」？仅尚未产生 Publish ID 的失败明细允许重新初始化。`, '重试确认')
  queueActionLoading.value = true
  try {
    await TkOpenTiktokPublishQueueApi.retry(row.clientId, row.detailId)
    message.success('重试已加入队列')
    await loadQueue()
  } finally {
    queueActionLoading.value = false
  }
}

const cancelQueueTask = async (row: TkOpenTiktokPublishQueueDetailVO) => {
  if (!row.canCancel || queueActionLoading.value) return
  await message.confirm(`确认终止任务「${row.taskTitle || row.taskId}」？仅尚未发起远程请求的任务可以终止。`, '终止确认')
  queueActionLoading.value = true
  try {
    await TkOpenTiktokPublishQueueApi.cancel(row.clientId, row.taskId)
    message.success('发布任务已终止')
    await refreshAll()
  } finally {
    queueActionLoading.value = false
  }
}

const getVideoList = async () => {
  videoLoading.value = true
  try {
    const data = await TkGenerationApi.getGenerationPage(videoQuery)
    videoList.value = (data.list || []).filter((item: TkGenerationTaskVO) => item.status === 'SUCCESS' && item.outputUrl)
    videoTotal.value = data.total
  } finally {
    videoLoading.value = false
  }
}

const getAccountList = async () => {
  accountLoading.value = true
  try {
    const data = await TkTiktokAccountApi.getPage(accountQuery)
    accountList.value = data.list
    accountTotal.value = data.total
  } finally {
    accountLoading.value = false
  }
}


const getTcmAccountList = async () => {
  tcmAccountLoading.value = true
  try {
    const data = await TkTiktokTtoTcmAccountApi.getPage(tcmAccountQuery)
    tcmAccountList.value = data.list
    tcmAccountTotal.value = data.total
  } finally {
    tcmAccountLoading.value = false
  }
}

const getBusinessAccountList = async () => {
  businessAccountLoading.value = true
  try {
    const data = await TkTiktokBusinessAccountApi.getPage(businessAccountQuery)
    businessAccountList.value = data.list
    businessAccountTotal.value = data.total
  } finally {
    businessAccountLoading.value = false
  }
}

const getGroupList = async () => {
  groupLoading.value = true
  try {
    const data = await TkTiktokAccountGroupApi.getPage(groupQuery)
    groupList.value = data.list
    groupTotal.value = data.total
  } finally {
    groupLoading.value = false
  }
}

const getTaskList = async () => {
  taskLoading.value = true
  try {
    const data = await TkTiktokPublishApi.getTaskPage(taskQuery)
    taskList.value = data.list
    taskTotal.value = data.total
  } finally {
    taskLoading.value = false
  }
}

const getDetailList = async () => {
  detailLoading.value = true
  try {
    const data = await TkTiktokPublishApi.getDetailPage(detailQuery)
    detailList.value = data.list
    detailTotal.value = data.total
  } finally {
    detailLoading.value = false
  }
}

const pollPublishStatus = async () => {
  await getOverview()
  await loadQueue()
  if (activeTab.value === 'details') {
    await getDetailList()
  } else if (activeTab.value === 'tasks') {
    await getTaskList()
  }
}

const startPublishStatusPolling = () => {
  stopPublishStatusPolling()
  publishStatusTimer = window.setInterval(() => {
    pollPublishStatus().catch(() => undefined)
  }, 30_000)
}

const stopPublishStatusPolling = () => {
  if (publishStatusTimer) window.clearInterval(publishStatusTimer)
  publishStatusTimer = undefined
}

const handleTabChange = () => {
  tiktokOneSource.value = undefined
  if (activeTab.value === 'videos') getVideoList()
  if (activeTab.value === 'accounts') {
    getAccountList()
    getBusinessAccountList()
    getTcmAccountList()
    getGroupList()
  }
  if (activeTab.value === 'tasks') getTaskList()
  if (activeTab.value === 'details') getDetailList()
}

const refreshAll = async () => {
  await Promise.all([getOverview(), loadQueue()])
  handleTabChange()
}

const handleRedirectAuthResult = async (event: MessageEvent) => {
  const data = event.data as TkTiktokAuthMessage
  if (tcmAuthWindow.value && event.source === tcmAuthWindow.value
      && data?.source === 'tk-tiktok-tto-tcm-auth' && data.type === 'TK_TIKTOK_TTO_TCM_AUTH_RESULT') {
    tcmAuthWindow.value = null
    if (data.success) {
      activeTab.value = 'accounts'
      message.success(data.message || '品牌 TCM 授权完成')
      await getTcmAccountList()
      return
    }
    message.warning(data.message || '品牌 TCM 授权失败，请重新发起授权')
    return
  }
  if (businessAuthWindow.value && event.source === businessAuthWindow.value
      && data?.source === 'tk-tiktok-business-auth' && data.type === TIKTOK_BUSINESS_AUTH_MESSAGE_TYPE) {
    businessAuthWindow.value = null
    if (data.success) {
      activeTab.value = 'accounts'
      message.success(data.message || '商务发布授权完成')
      await getBusinessAccountList()
      return
    }
    message.warning(data.message || '商务发布授权失败，请重新发起授权')
    return
  }
  if (!redirectAuthWindow.value || event.source !== redirectAuthWindow.value) {
    return
  }
  if (!data || data.source !== 'tk-tiktok-auth' || data.type !== TIKTOK_AUTH_MESSAGE_TYPE) {
    return
  }
  redirectAuthWindow.value = null
  if (data.success) {
    activeTab.value = 'accounts'
    message.success(data.message || 'TikTok 授权完成')
    await getOverview()
    await getAccountList()
    await getGroupList()
    return
  }
  message.warning(data.message || 'TikTok 授权失败，请重新发起授权')
}

const handleVideoQuery = () => {
  videoQuery.pageNo = 1
  getVideoList()
}
const resetVideoQuery = () => {
  videoQueryFormRef.value?.resetFields()
  handleVideoQuery()
}
const handleAccountQuery = () => {
  accountQuery.pageNo = 1
  getAccountList()
}
const resetAccountQuery = () => {
  accountQueryFormRef.value?.resetFields()
  handleAccountQuery()
}
const handleTaskQuery = () => {
  taskQuery.pageNo = 1
  getTaskList()
}
const resetTaskQuery = () => {
  taskQueryFormRef.value?.resetFields()
  handleTaskQuery()
}
const handleDetailQuery = () => {
  detailQuery.pageNo = 1
  getDetailList()
}
const resetDetailQuery = () => {
  detailQueryFormRef.value?.resetFields()
  detailQuery.publishTaskId = undefined
  handleDetailQuery()
}

const openPublishDrawer = (row: TkGenerationTaskVO) => {
  resetPublishSource()
  publishForm.mediaType = 'VIDEO'
  selectedVideo.value = row
  publishForm.sourceType = 'GENERATED'
  publishForm.uploadedVideoId = undefined
  publishForm.generationTaskId = row.id
  publishForm.title = row.scriptTitle || row.title || `TikTok 成片任务 #${row.id}`
  publishForm.caption = row.scriptText || row.scriptTitle || row.title || ''
  publishForm.accountIds = []
  publishForm.groupIds = []
  publishForm.scheduleMode = 'IMMEDIATE'
  publishForm.scheduledAt = undefined
  publishDrawerVisible.value = true
}

const openUploadPublishDrawer = () => {
  resetPublishSource()
  publishForm.mediaType = 'VIDEO'
  selectedVideo.value = undefined
  publishForm.sourceType = 'UPLOADED'
  publishForm.generationTaskId = undefined
  publishForm.uploadedVideoId = undefined
  publishForm.title = ''
  publishForm.caption = ''
  publishForm.scheduleMode = 'IMMEDIATE'
  publishForm.scheduledAt = undefined
  uploadedPublishMedia.value = undefined
  publishDrawerVisible.value = true
}

const handlePublishFileChange = async (event: Event) => {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  input.value = ''
  if (file.size > MAX_TIKTOK_VIDEO_SIZE) {
    message.warning('视频文件不能超过 2 GB')
    return
  }
  uploadedPublishMedia.value = undefined
  publishForm.uploadedVideoId = undefined
  publishUploadError.value = ''
  publishUploadLoading.value = true
  publishUploadPercent.value = 0
  try {
    const result = await uploadTikTokMediaInChunks(file, {
      onProgress: ({ percent }) => {
        publishUploadPercent.value = percent
      }
    })
    uploadedPublishMedia.value = {
      id: result.uploadedVideoId,
      fileName: file.name,
      fileUrl: ''
    }
    publishForm.uploadedVideoId = result.uploadedVideoId
    publishForm.title = file.name.replace(/\.[^.]+$/, '')
    message.success('视频上传完成')
  } catch (error: any) {
    uploadedPublishMedia.value = undefined
    publishForm.uploadedVideoId = undefined
    publishUploadError.value = getTkUploadErrorMessage(error)
    message.error(publishUploadError.value)
  } finally {
    publishUploadLoading.value = false
  }
}

const resetPublishSource = () => {
  invalidatePhotoUpload()
  photoMedia.value = []
  publishForm.photoCoverIndex = 0
  publishForm.autoAddMusic = false
  publishUploadLoading.value = false
  publishUploadPercent.value = 0
  publishUploadError.value = ''
  if (publishFileInput.value) publishFileInput.value.value = ''
  if (photoFileInput.value) photoFileInput.value.value = ''
}

const invalidatePhotoUpload = () => {
  photoUploadVersion++
  photoMedia.value.forEach((photo) => {
    if (photo.uploadId && photo.status !== 'READY') void TkTiktokPublishApi.cancelPhotoUpload(photo.uploadId).catch(() => {})
  })
}

const uploadPublishPhoto = async (id: number, version: number, retry = false) => {
  const photo = photoMedia.value.find((p) => p.id === id)
  if (!photo || version !== photoUploadVersion) return
  const attempt = ++photo.attempt
  const alive = () => version === photoUploadVersion && photoMedia.value.some((p) => p.id === id && p.attempt === attempt)
  photo.status = 'UPLOADING'
  photo.error = undefined
  try {
    await pollPhotoUpload({
      start: async () => {
        if (retry && photo.uploadId) {
          const current = await TkTiktokPublishApi.photoUploadStatus(photo.uploadId)
          return current.status === 'FAILED' ? TkTiktokPublishApi.retryPhotoUpload(photo.uploadId) : current
        }
        const data = new FormData()
        data.append('file', photo.original)
        return TkTiktokPublishApi.createPhotoUpload(data)
      },
      status: TkTiktokPublishApi.photoUploadStatus,
      cancel: TkTiktokPublishApi.cancelPhotoUpload
    }, { alive, onUpdate: (state) => {
      const row = photoMedia.value.find((p) => p.id === id)
      if (!row || !alive()) return
      row.uploadId = state.uploadId
      row.status = state.status
      if (state.status === 'READY') { row.mediaId = state.mediaId; row.preview = state.fileUrl || '' }
      publishUploadPercent.value = Math.round(photoMedia.value.filter((p) => p.status === 'READY').length * 100 / Math.max(1, photoMedia.value.length))
    } })
  } catch (error: any) {
    if (!alive()) return
    photo.status = 'FAILED'
    photo.error = error?.message || '图片转换失败，请重试'
  }
}

const retryPublishPhoto = async (id: number) => {
  if (publishUploadLoading.value || publishLoading.value) return
  const version = photoUploadVersion
  publishUploadLoading.value = true
  try { await uploadPublishPhoto(id, version, true) }
  finally { if (version === photoUploadVersion) publishUploadLoading.value = false }
}

const handlePhotoFilesChange = async (event: Event) => {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files || [])
  input.value = ''
  if (!files.length || publishUploadLoading.value) return
  try { validatePhotoSelection(files, photoMedia.value.length) }
  catch (error: any) { message.warning(error.message); return }
  const version = photoUploadVersion
  publishUploadLoading.value = true
  publishUploadError.value = ''
  publishUploadPercent.value = 0
  const ids = files.map((file) => {
    const id = --nextPhotoId
    photoMedia.value.push({ id, fileName: file.name, original: file, preview: '', status: 'UPLOADING', attempt: 0 })
    return id
  })
  try {
    for (const id of ids) {
      if (version !== photoUploadVersion) return
      await uploadPublishPhoto(id, version)
    }
    if (version === photoUploadVersion && photosReady.value) message.success('图片转换完成，可调整顺序和封面')
  } catch (error: any) {
    if (version !== photoUploadVersion) return
    publishUploadError.value = error?.message || '图片上传失败，请重新选择未上传成功的图片'
    message.error(publishUploadError.value)
  } finally {
    if (version === photoUploadVersion) publishUploadLoading.value = false
  }
}

const movePublishPhoto = (index: number, offset: number) => {
  const result = movePhoto(photoMedia.value, publishForm.photoCoverIndex, index, index + offset)
  photoMedia.value = result.photos
  publishForm.photoCoverIndex = result.coverIndex
}

const removePublishPhoto = (index: number) => {
  const photo = photoMedia.value[index]
  if (photo?.uploadId && photo.status !== 'READY') void TkTiktokPublishApi.cancelPhotoUpload(photo.uploadId).catch(() => {})
  const result = removePhoto(photoMedia.value, publishForm.photoCoverIndex, index)
  photoMedia.value = result.photos
  publishForm.photoCoverIndex = result.coverIndex
}

const handleScheduleModeChange = () => {
  if (publishForm.scheduleMode === 'SCHEDULED') {
    publishForm.groupIds = []
    publishForm.postMode = 'DIRECT_POST'
  } else {
    publishForm.scheduledAt = undefined
  }
}

const isFutureSchedule = (scheduledAt?: string) => Boolean(scheduledAt && Date.parse(scheduledAt) > Date.now())

const submitPublish = async () => {
  if (publishUploadLoading.value || publishLoading.value) return
  await publishFormRef.value?.validate()
  if (!publishForm.accountIds.length && !publishForm.groupIds.length) {
    message.warning('请选择至少一个账号或账号分组')
    return
  }
  if (publishForm.mediaType === 'PHOTO' && (!photosReady.value || publishForm.title.length > 90 || publishForm.caption.length > 4000)) {
    message.warning('请等待全部图片转换成功，并确保图文标题不超过 90 字、描述不超过 4000 字')
    return
  }
  if (publishForm.mediaType === 'PHOTO' && publishForm.postMode === 'DIRECT_POST'
      && (photoCreatorLoading.value || !publishPrivacyOptions.value.includes(publishForm.privacyLevel))) {
    message.warning('请等账号权限读取完成，并选择可用的隐私设置')
    return
  }
  if (publishForm.mediaType === 'VIDEO' && publishForm.sourceType === 'UPLOADED' && !publishForm.uploadedVideoId) {
    message.warning('请先上传视频')
    return
  }
  if (publishForm.scheduleMode === 'SCHEDULED') {
    if (!isFutureSchedule(publishForm.scheduledAt)) {
      message.warning('请选择未来的计划发布时间')
      return
    }
    if (publishForm.accountIds.length !== 1 || publishForm.groupIds.length) {
      message.warning('定时发布仅支持选择一个账号，不能选择账号分组')
      return
    }
    if (publishForm.postMode !== 'DIRECT_POST') {
      message.warning('定时发布仅支持直接发布模式')
      return
    }
  }
  publishLoading.value = true
  try {
    const { scheduleMode, ...payload } = publishForm
    await TkTiktokPublishApi.create({
      ...payload,
      ...(publishForm.mediaType === 'PHOTO' ? photoPublishSource(photoMedia.value, publishForm.photoCoverIndex) : {
        generationTaskId: publishForm.sourceType === 'GENERATED' ? publishForm.generationTaskId : undefined,
        uploadedVideoId: publishForm.sourceType === 'UPLOADED' ? publishForm.uploadedVideoId : undefined
      }),
      scheduledAt: scheduleMode === 'SCHEDULED' ? publishForm.scheduledAt : undefined
    })
    message.success(scheduleMode === 'SCHEDULED' ? '定时发布任务已创建' : '发布任务已加入队列')
    publishDrawerVisible.value = false
    await refreshAll()
  } finally {
    publishLoading.value = false
  }
}

const startRedirectAuth = async () => {
  const data = await TkTiktokAccountApi.authorizeByRedirect({})
  if (data.authorizeUrl) {
    const authWindow = window.open(data.authorizeUrl, '_blank')
    if (authWindow) {
      redirectAuthWindow.value = authWindow
      message.success('TikTok authorization page opened')
    } else {
      message.warning('Browser blocked the popup, please allow popups and try again')
    }
  } else {
    message.warning(data.failReason || 'TikTok authorization config is incomplete')
  }
}

const startBusinessAuth = async () => {
  const data = await TkTiktokBusinessAccountApi.authorizeByRedirect({})
  if (data.authorizeUrl) {
    const authWindow = window.open(data.authorizeUrl, '_blank')
    if (authWindow) {
      businessAuthWindow.value = authWindow
      message.success('已打开商务发布授权页')
    } else {
      message.warning('浏览器拦截了弹窗，请允许弹窗后重试')
    }
  } else {
    message.warning(data.failReason || '商务发布授权配置不完整，请先填写 TIKTOK_BUSINESS 凭证和官方授权 URL')
  }
}

const startTcmAuth = async () => {
  const data = await TkTiktokTtoTcmAccountApi.authorizeByRedirect({})
  if (data.authorizeUrl) {
    const authWindow = window.open(data.authorizeUrl, '_blank')
    if (authWindow) {
      tcmAuthWindow.value = authWindow
      message.success('已打开品牌 TCM 授权页')
    } else {
      message.warning('浏览器拦截了弹窗，请允许弹窗后重试')
    }
  } else {
    message.warning(data.failReason || '品牌 TCM 授权配置不完整，请先填写 TIKTOK_TTO_TCM 凭证和官方 Advertiser authorization URL')
  }
}

const unbindTcmAccount = async (row: TkTiktokTtoTcmAccountVO) => {
  await message.confirm(
    `确认解绑品牌 TCM 账号「${row.displayName || row.ttoTcmAccountId}」？这只清除 TCM Token，不影响商务发布授权和普通发布授权。`,
    '解绑确认'
  )
  await TkTiktokTtoTcmAccountApi.unbind(row.id)
  message.success('品牌 TCM 账号已解绑')
  await getTcmAccountList()
}

const unbindBusinessAccount = async (row: TkTiktokBusinessAccountVO) => {
  await message.confirm(
    `确认解绑商务发布账号「${accountDisplayName(row)}」？这只清除 Business Organic Token，不影响普通发布授权。`,
    '解绑确认'
  )
  await TkTiktokBusinessAccountApi.unbind(row.id)
  message.success('商务发布账号已解绑')
  await getBusinessAccountList()
}

const startQrAuth = async () => {
  const data = await TkTiktokAccountApi.authorizeByQrCode({})
  qrInfo.clientTicket = data.clientTicket
  qrInfo.qrcodeUrl = data.qrcodeUrl || ''
  qrInfo.status = data.status
  qrInfo.failReason = data.failReason
  qrDialogVisible.value = true
  startQrPolling()
}

const pollQrStatus = async () => {
  if (!qrInfo.clientTicket) return
  const data = await TkTiktokAccountApi.getQrCodeStatus(qrInfo.clientTicket)
  qrInfo.status = data.status
  qrInfo.failReason = data.failReason
  if (data.status === 'SUCCESS') {
    message.success('TikTok 授权完成')
    await getAccountList()
    stopQrPolling()
  }
}

let qrPollingTimer: number | undefined
const startQrPolling = () => {
  stopQrPolling()
  qrPollingTimer = window.setInterval(() => {
    if (qrInfo.status === 'SUCCESS' || qrInfo.status === 'FAILED' || qrInfo.status === 'CONFIG_REQUIRED') {
      stopQrPolling()
      return
    }
    pollQrStatus()
  }, 2500)
}
const stopQrPolling = () => {
  if (qrPollingTimer) window.clearInterval(qrPollingTimer)
  qrPollingTimer = undefined
}

const openAccountConfig = (row: TkTiktokAccountVO) => {
  Object.assign(accountForm, row)
  accountDialogVisible.value = true
}

const submitAccountConfig = async () => {
  await TkTiktokAccountApi.updateDefaultConfig(accountForm)
  message.success('Account config saved')
  accountDialogVisible.value = false
  await getAccountList()
}

const canUnbindAccount = (row: TkTiktokAccountVO) => {
  return row.authStatus === 'AUTHORIZED' || row.tokenStatus === 'VALID'
}

const unbindAccount = async (row: TkTiktokAccountVO) => {
  await message.confirm(
    `确认解绑 TikTok 账号「${accountDisplayName(row)}」？解绑后会清除授权 Token，并从账号分组中移除，但账号记录仍会保留。`,
    '解绑确认'
  )
  await TkTiktokAccountApi.unbind(row.id)
  message.success('账号已解绑')
  await getOverview()
  await getAccountList()
  await getGroupList()
}

const deleteAccount = async (row: TkTiktokAccountVO) => {
  await message.confirm(
    `确认删除 TikTok 账号记录「${accountDisplayName(row)}」？删除后账号列表不再展示该账号，已生成的发布历史不会删除。`,
    '删除确认'
  )
  await TkTiktokAccountApi.delete(row.id)
  message.success('账号记录已删除')
  await getOverview()
  await getAccountList()
  await getGroupList()
}

const openGroupForm = (row?: TkTiktokAccountGroupVO) => {
  Object.assign(groupForm, {
    id: row?.id,
    companyId: row?.companyId,
    name: row?.name || '',
    scene: row?.scene || '',
    labels: row?.labels || '',
    remark: row?.remark || '',
    status: row?.status ?? 0,
    accountIds: row?.accountIds || []
  })
  groupDialogVisible.value = true
}

const submitGroupForm = async () => {
  await groupFormRef.value?.validate()
  if (groupForm.id) {
    await TkTiktokAccountGroupApi.update(groupForm)
  } else {
    await TkTiktokAccountGroupApi.create(groupForm)
  }
  message.success('Group saved')
  groupDialogVisible.value = false
  await getGroupList()
}

const deleteGroup = async (id?: number) => {
  if (!id) return
  await message.delConfirm()
  await TkTiktokAccountGroupApi.delete(id)
  message.success('Group deleted')
  await getGroupList()
}

const openTaskDetails = (row: TkTiktokPublishTaskVO) => {
  detailQuery.publishTaskId = row.id as any
  activeTab.value = 'details'
  getDetailList()
}

const openPublishUrlDialog = (row: TkTiktokPublishDetailVO) => {
  publishUrlForm.generationTaskId = row.generationTaskId
  publishUrlForm.publishDetailId = row.id
  publishUrlForm.publishUrl = row.publishUrl || ''
  publishUrlDialogVisible.value = true
}

const syncPublishLinks = async (row: TkTiktokPublishDetailVO) => {
  if (!row.id) return
  await TkTiktokPublishApi.syncPublishLinks(row.id)
  message.success('链接同步请求已完成')
  await getDetailList()
}

const openPublicPostDialog = async (row: TkTiktokPublishDetailVO) => {
  if (!row.id) return
  publicPostDialogVisible.value = true
  publicPostLoading.value = true
  try {
    const data = await TkTiktokPublishApi.getPostPage({ publishDetailId: row.id, pageNo: 1, pageSize: 50 })
    publicPostList.value = data.list || []
    publicPostTotal.value = data.total || 0
  } finally {
    publicPostLoading.value = false
  }
}

const submitPublishUrl = async () => {
  await publishUrlFormRef.value?.validate()
  if (!publishUrlForm.generationTaskId) return
  publishUrlSubmitting.value = true
  try {
    await TkTiktokPublishApi.registerPublishUrl({
      generationTaskId: publishUrlForm.generationTaskId,
      publishDetailId: publishUrlForm.publishDetailId,
      publishUrl: publishUrlForm.publishUrl
    })
    message.success('Publish link registered')
    publishUrlDialogVisible.value = false
    await refreshAll()
  } finally {
    publishUrlSubmitting.value = false
  }
}

const syncTask = async (id: number) => {
  await TkTiktokPublishApi.syncStatus(id)
  message.success('Status synced')
  await refreshAll()
}

const openRescheduleDialog = (row: TkTiktokPublishTaskVO) => {
  rescheduleForm.taskId = row.id
  rescheduleForm.scheduledAt = row.scheduledAt
  rescheduleDialogVisible.value = true
}

const rescheduleTask = async () => {
  if (!rescheduleForm.taskId || !isFutureSchedule(rescheduleForm.scheduledAt)) {
    message.warning('请选择未来的计划发布时间')
    return
  }
  rescheduleSubmitting.value = true
  try {
    await TkTiktokPublishApi.reschedule({
      taskId: rescheduleForm.taskId,
      scheduledAt: rescheduleForm.scheduledAt as string
    })
    message.success('计划发布时间已更新')
    rescheduleDialogVisible.value = false
    await getTaskList()
  } finally {
    rescheduleSubmitting.value = false
  }
}

const cancelScheduledTask = async (row: TkTiktokPublishTaskVO) => {
  await message.confirm(`确认取消定时发布任务「${row.title || row.id}」？取消后不会再自动发布。`)
  await TkTiktokPublishApi.cancelScheduled(row.id)
  message.success('定时发布任务已取消')
  await refreshAll()
}

const setRetryingDetail = (id: number, retrying: boolean) => {
  const ids = new Set(retryingDetailIds.value)
  retrying ? ids.add(id) : ids.delete(id)
  retryingDetailIds.value = ids
}

const applyRetryPendingState = (row: TkTiktokPublishDetailVO) => {
  row.status = 'PENDING'
  row.tiktokStatus = 'RETRY_PENDING'
  row.publishId = undefined
  row.failReason = undefined
  row.retryCount = (row.retryCount || 0) + 1
  row.lastSyncTime = formatDate(new Date())
}

const retryDetail = async (row: TkTiktokPublishDetailVO) => {
  if (!row.id || retryingDetailIds.value.has(row.id)) return
  setRetryingDetail(row.id, true)
  try {
    await TkTiktokPublishApi.retry(row.id)
    applyRetryPendingState(row)
    message.success('Retry submitted')
    await getOverview()
    getTaskList()
    window.setTimeout(() => {
      getDetailList()
    }, 1200)
  } finally {
    setRetryingDetail(row.id, false)
  }
}

const displayVideoFileName = (url?: string) => {
  if (!url) return '-'
  const pathWithoutQuery = url.split(/[?#]/, 1)[0]
  const fileName = pathWithoutQuery.split('/').filter(Boolean).pop()
  if (!fileName) return '-'
  try {
    return decodeURIComponent(fileName)
  } catch {
    return fileName
  }
}
const accountDisplayName = (account: Partial<TkTiktokAccountVO>) => account.displayName || account.username || account.openId || ('Account #' + account.id)
const accountInitial = (row: Partial<TkTiktokAccountVO> | Partial<TkTiktokBusinessAccountVO>) => accountDisplayName(row).slice(0, 1).toUpperCase()
const accountOptionLabel = (account: TkTiktokAccountVO) => accountDisplayName(account)
const groupOptionLabel = (group: TkTiktokAccountGroupVO) => group.name || ('Group #' + group.id)
const authStatusLabel = (status?: string) => ({ AUTHORIZED: 'Authorized', UNAUTHORIZED: 'Unauthorized' })[status || ''] || status || '-'
const tokenStatusLabel = (status?: string) => ({ VALID: '有效', AUTO_REFRESH: '自动刷新中', EXPIRED: '需重新授权' })[status || ''] || status || '-'
const tokenStatusType = (status?: string) => ({ VALID: 'success', AUTO_REFRESH: 'warning', EXPIRED: 'danger' }[status || ''] || 'info') as 'success' | 'warning' | 'danger' | 'info'
const postModeLabel = (mode?: string) => ({ DIRECT_POST: 'Direct post', UPLOAD_TO_INBOX: 'Upload to inbox', MANUAL_REGISTER: 'Manual register' })[mode || ''] || mode || '-'
const publishStatusLabel = (status?: string) => ({ SCHEDULED: '等待定时发布', PENDING: 'Pending', PROCESSING: 'Processing', SUCCESS: 'Success', PARTIAL_SUCCESS: 'Partial success', FAILED: 'Failed', RECOVERY_REQUIRED: '待核查', CANCELLED: '已取消' })[status || ''] || status || '-'
const tiktokStatusLabel = (status?: string) => ({
  PREPARING_MEDIA: '正在准备发布文件',
  UPLOAD_PENDING: '上传待确认',
  PROCESSING_DOWNLOAD: 'TikTok拉取中',
  PROCESSING_UPLOAD: '上传中',
  RECOVERY_REQUIRED: '待核查',
  PROCESSING: '平台处理中',
  PUBLISH_COMPLETE: '已发布',
  SEND_TO_USER_INBOX: '已提交草稿箱',
  FAILED: '失败'
})[status || ''] || status || '-'
const linkCaptureStatusLabel = (status?: string) => ({
  WAITING_PUBLIC_REVIEW: '等待公开审核',
  AVAILABLE: '链接已获取',
  PERMISSION_REQUIRED: '缺少 video.list',
  NO_LONGER_PUBLIC: '已不再公开',
  NOT_SUPPORTED: '图文以发布状态为准',
  FAILED: '获取失败'
}[status || ''] || (status ? status : '未同步'))
const linkCaptureStatusType = (status?: string) => ({
  AVAILABLE: 'success',
  PERMISSION_REQUIRED: 'warning',
  NO_LONGER_PUBLIC: 'warning',
  FAILED: 'danger'
}[status || ''] || 'info') as 'success' | 'warning' | 'danger' | 'info'
const publicPostStatusLabel = (status?: string) => ({
  PUBLICLY_AVAILABLE: '公开可见',
  NO_LONGER_PUBLIC: '已不再公开'
}[status || ''] || status || '-')
const publishStatusType = (status?: string) => {
  if (status === 'SUCCESS') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'PARTIAL_SUCCESS' || status === 'SCHEDULED') return 'warning'
  return 'info'
}
const qrStatusType = (status?: string) => (status === 'SUCCESS' ? 'success' : status === 'FAILED' || status === 'CONFIG_REQUIRED' ? 'danger' : 'info')
const failReasonLabel = (row: { failReasonCode?: string; failReason?: string }) => {
  if (row.failReasonCode) {
    const key = 'publish.failure.' + row.failReasonCode
    const translated = tt(key)
    if (translated !== key) return translated
  }
  return tText(row.failReason) || '-'
}
const accountFailReasonLabel = (row: TkTiktokAccountVO) => {
  if (row.authStatus === 'AUTHORIZED' && row.tokenStatus === 'VALID' && row.status === 0) return '-'
  return failReasonLabel(row)
}
const detailFailureLabel = (row: TkTiktokPublishDetailVO) => {
  if (row.failReasonCode) return failReasonLabel(row)
  return tText(row.failReason) || tText(row.linkLastError) || '-'
}
const loadRouteGeneration = async () => {
  const generationTaskId = Number(currentRoute.value.query.generationTaskId)
  if (!generationTaskId) return
  const task = await TkGenerationApi.getGeneration(generationTaskId)
  if (task?.status === 'SUCCESS' && task?.outputUrl) {
    openPublishDrawer(task)
  } else {
    message.warning('该生成任务暂不可发布')
  }
}

onMounted(async () => {
  window.addEventListener('message', handleRedirectAuthResult)
  if (shopOnlyStartup.value) {
    if (shopWorkspacePath.value) {
      await router.replace(shopWorkspacePath.value)
      return
    }
    activeTab.value = 'shop'
  } else {
    await Promise.all([getOverview(), loadQueue(), getVideoList(), getAccountList(), getBusinessAccountList(), getTcmAccountList(), getGroupList()])
    startPublishStatusPolling()
    await loadRouteGeneration()
  }
})

onBeforeUnmount(() => {
  resetPublishSource()
  window.removeEventListener('message', handleRedirectAuthResult)
  stopQrPolling()
  stopPublishStatusPolling()
})
</script>

<style scoped>
.publish-center {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.photo-publish-content { width: 100%; }
.photo-publish-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; margin-top: 12px; }
.photo-publish-item { min-width: 0; padding: 8px; border: 1px solid var(--el-border-color); border-radius: 6px; }
.photo-publish-item img { display: block; width: 100%; height: 140px; object-fit: contain; background: var(--el-fill-color-light); }
.photo-publish-item .el-button + .el-button { margin-left: 5px; }

.overview-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.overview-card {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 56px;
}

.overview-card .iconify {
  color: var(--el-color-primary);
  font-size: 24px;
}

.overview-card span {
  display: block;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.overview-card strong {
  color: var(--el-text-color-primary);
  font-size: 24px;
  line-height: 1.2;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.toolbar :deep(.el-tabs__header) {
  margin-bottom: 0;
}

.toolbar-actions,
.check-row,
.switch-tags,
.account-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.account-cell {
  flex-wrap: nowrap;
}

.main-title {
  color: var(--el-text-color-primary);
  font-weight: 600;
}

.sub-text {
  margin-top: 3px;
  max-width: 520px;
  overflow: hidden;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.publish-url-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.post-cover {
  width: 56px;
  height: 76px;
  border-radius: 4px;
}

.trace-line {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 3px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.section-head h3 {
  margin: 0;
  font-size: 15px;
}

.queue-head {
  align-items: flex-start;
}

.queue-summary-grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 8px;
  margin-bottom: 12px;
}

.queue-summary-card {
  min-height: 58px;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
}

.queue-summary-card span {
  display: block;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.queue-summary-card strong {
  display: block;
  margin-top: 4px;
  color: var(--el-text-color-primary);
  font-size: 20px;
  line-height: 1.2;
}

.queue-alert {
  margin-bottom: 12px;
}

.qr-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
}

.danger-text {
  margin: 0;
  color: var(--el-color-danger);
  font-size: 13px;
}

.upload-error {
  display: block;
  width: 100%;
  margin-top: 4px;
  color: var(--el-color-danger);
  font-size: 12px;
}

@media (max-width: 960px) {
  .overview-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .toolbar {
    align-items: flex-start;
    flex-direction: column;
  }

  .queue-summary-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
</style>
