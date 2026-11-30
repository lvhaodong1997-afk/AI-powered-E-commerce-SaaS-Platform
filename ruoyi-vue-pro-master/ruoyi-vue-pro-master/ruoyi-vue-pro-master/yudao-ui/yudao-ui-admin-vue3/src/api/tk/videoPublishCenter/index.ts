import request from '@/config/axios'

export interface TkTiktokOverviewVO {
  authorizedAccountCount: number
  pendingPublishCount: number
  failedPublishCount: number
  tokenAbnormalCount: number
}

export interface TkCompanySimpleVO {
  id: number
  name: string
}

export interface TkCompanyVO {
  id?: number
  tenantId?: number
  name: string
  status?: number
  contactName?: string
  contactPhone?: string
  createTime?: string
}

export interface TkTiktokAccountVO {
  id: number
  tenantId?: number
  businessTraceId?: string
  companyId: number
  openId: string
  displayName?: string
  username?: string
  avatarUrl?: string
  scopes?: string
  accessTokenExpireTime?: string
  refreshTokenExpireTime?: string
  tokenStatus: 'VALID' | 'AUTO_REFRESH' | 'EXPIRED' | string
  authStatus: string
  defaultPrivacyLevel?: string
  allowComment?: boolean
  allowDuet?: boolean
  allowStitch?: boolean
  commercialContent?: boolean
  brandContent?: boolean
  aigcContent?: boolean
  labels?: string
  lastAuthTime?: string
  lastPublishTime?: string
  failReasonCode?: string
  failReason?: string
  status?: number
  createTime?: string
}

export interface TkTiktokAccountGroupVO {
  id?: number
  tenantId?: number
  companyId?: number
  name: string
  scene?: string
  labels?: string
  remark?: string
  status?: number
  accountIds?: number[]
  accountCount?: number
  createTime?: string
}

export interface TkTiktokPublishTaskVO {
  id: number
  tenantId?: number
  businessTraceId?: string
  companyId: number
  generationTaskId?: number
  uploadedVideoId?: number
  mediaType?: 'VIDEO' | 'PHOTO'
  photoUrls?: string
  photoCoverIndex?: number
  sourceType?: string
  title: string
  caption?: string
  videoUrl?: string
  coverUrl?: string
  coverTimestampMs?: number
  postMode: string
  privacyLevel?: string
  accountCount: number
  successCount: number
  failedCount: number
  pendingCount: number
  status: string
  scheduledAt?: string
  scheduleStatus?: string
  scheduleVersion?: number
  startedAt?: string
  finishedAt?: string
  scheduledMediaStatus?: string
  scheduledMediaFailReason?: string
  failReasonCode?: string
  failReason?: string
  createTime?: string
}

export interface TkTiktokPublishDetailVO {
  id: number
  tenantId?: number
  companyId: number
  publishTaskId: number
  generationTaskId?: number
  uploadedVideoId?: number
  sourceType?: string
  accountId?: number
  accountDisplayName?: string
  publishId?: string
  publishUrl?: string
  tiktokStatus?: string
  downloadedBytes?: number
  sourceFileSize?: number
  status: string
  postMode: string
  privacyLevel?: string
  coverUrl?: string
  coverTimestampMs?: number
  allowComment?: boolean
  allowDuet?: boolean
  allowStitch?: boolean
  commercialContent?: boolean
  brandContent?: boolean
  aigcContent?: boolean
  failReasonCode?: string
  failReason?: string
  retryCount?: number
  publishUrlRegisteredTime?: string
  lastSyncTime?: string
  linkCaptureStatus?: string
  linkRetryCount?: number
  linkNextRetryTime?: string
  linkLastError?: string
  publicPostCount?: number
  createTime?: string
}

export interface TkTiktokPublishPostVO {
  id: number
  publishDetailId: number
  accountId?: number
  publishId?: string
  publicPostId: string
  shareUrl?: string
  embedLink?: string
  embedHtml?: string
  title?: string
  videoDescription?: string
  videoCreateTime?: number
  duration?: number
  width?: number
  height?: number
  coverUrl?: string
  status?: string
  failReason?: string
  lastSyncTime?: string
}

export interface TkTiktokContentVideoVO {
  id: number
  companyId: number
  accountId: number
  openId?: string
  videoId: string
  title?: string
  videoDescription?: string
  shareUrl?: string
  embedLink?: string
  embedHtml?: string
  coverImageUrl?: string
  videoCreateTime?: number
  duration?: number
  height?: number
  width?: number
  likeCount?: number
  commentCount?: number
  shareCount?: number
  viewCount?: number
  aigc?: boolean
  status: string
  failReason?: string
  lastSyncTime?: string
  noLongerPublicTime?: string
}

export interface TkTiktokContentSyncVO {
  accountId: number
  syncedCount: number
  truncated: boolean
  failReason?: string
}

export interface TkTiktokPublishUrlVO {
  generationTaskId: number
  publishTaskId?: number
  publishDetailId?: number
  accountId?: number
  accountDisplayName?: string
  publishUrl: string
  publishUrlRegisteredTime?: string
}

export interface TkOpenTiktokPublishQueueDetailVO {
  transferPolicy?: string
  uploadSource?: string
  nextReconcileTime?: string
  callbackStatus?: string
  callbackHttpStatus?: number
  id?: number
  clientId: string
  taskId: string
  detailId: string
  accountName?: string
  taskTitle?: string
  taskStatus?: string
  status: string
  tiktokStatus?: string
  phase?: string
  publishId?: string
  failReason?: string
  lastError?: string
  retryCount?: number
  heartbeatTime?: string
  lastSyncTime?: string
  updateTime?: string
  ageSeconds: number
  stale: boolean
  canCancel: boolean
  canRetry: boolean
}

export interface TkOpenTiktokPublishQueueSummaryVO {
  date: string
  pendingCount: number
  runningCount: number
  uploadingCount: number
  recoveryCount: number
  staleCount: number
  scheduledCount: number
  oldestPendingSeconds?: number
  refreshedAt?: string
  attention: TkOpenTiktokPublishQueueDetailVO[]
}

export const TkOpenTiktokPublishQueueApi = {
  getSummary: async (date?: string): Promise<TkOpenTiktokPublishQueueSummaryVO> => {
    return await request.get({ url: '/tk/open-tiktok-publish/queue/summary', params: { date, attentionLimit: 8 } })
  },
  getDetails: async (params: { date?: string; status?: string; limit?: number } = {}): Promise<TkOpenTiktokPublishQueueDetailVO[]> => {
    return await request.get({ url: '/tk/open-tiktok-publish/queue/details', params })
  },
  resume: async (limit = 100): Promise<number> => {
    return await request.post({ url: '/tk/open-tiktok-publish/queue/resume', params: { limit } })
  },
  sync: async (limit = 100): Promise<number> => {
    return await request.post({ url: '/tk/open-tiktok-publish/queue/sync', params: { limit } })
  },
  retry: async (clientId: string, detailId: string): Promise<boolean> => {
    return await request.post({ url: '/tk/open-tiktok-publish/queue/retry', params: { clientId, detailId } })
  },
  cancel: async (clientId: string, taskId: string): Promise<boolean> => {
    return await request.post({ url: '/tk/open-tiktok-publish/queue/cancel', params: { clientId, taskId } })
  }
}

export const TkVideoPublishCenterApi = {
  getOverview: async () => {
    return await request.get({ url: '/tk/video-publish-center/overview' })
  }
}

export const TkCompanyApi = {
  getSimpleList: async () => {
    return await request.get<TkCompanySimpleVO[]>({ url: '/tk/company/simple-list' })
  },
  getPage: async (params: any) => {
    return await request.get({ url: '/tk/company/page', params })
  },
  get: async (id: number) => {
    return await request.get<TkCompanyVO>({ url: '/tk/company/get', params: { id } })
  },
  create: async (data: TkCompanyVO) => {
    return await request.post({ url: '/tk/company/create', data })
  },
  update: async (data: TkCompanyVO) => {
    return await request.put({ url: '/tk/company/update', data })
  },
  delete: async (id: number) => {
    return await request.delete({ url: '/tk/company/delete', params: { id } })
  }
}

export const TkTiktokAccountApi = {
  getPage: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-account/page', params })
  },
  authorizeByRedirect: async (data: any) => {
    return await request.post({ url: '/tk/tiktok-auth/redirect-url', data })
  },
  authorizeByQrCode: async (data: any) => {
    return await request.post({ url: '/tk/tiktok-auth/qrcode/start', data })
  },
  getQrCodeStatus: async (clientTicket: string) => {
    return await request.get({ url: '/tk/tiktok-auth/qrcode/status', params: { clientTicket } })
  },
  updateDefaultConfig: async (data: Partial<TkTiktokAccountVO>) => {
    return await request.post({ url: '/tk/tiktok-account/default-config', data })
  },
  unbind: async (id: number) => {
    return await request.delete({ url: '/tk/tiktok-account/unbind', params: { id } })
  },
  delete: async (id: number) => {
    return await request.delete({ url: '/tk/tiktok-account/delete', params: { id } })
  }
}

export interface TkTiktokBusinessAccountVO {
  id: number
  openId?: string
  displayName?: string
  username?: string
  avatarUrl?: string
  scopes?: string
  accessTokenExpireTime?: string
  refreshTokenExpireTime?: string
  tokenStatus?: string
  authStatus?: string
  lastAuthTime?: string
  failReason?: string
  status?: number
}

export const TkTiktokBusinessAccountApi = {
  getPage: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-business-account/page', params })
  },
  authorizeByRedirect: async (data: any = {}) => {
    return await request.post({ url: '/tk/tiktok-business-auth/redirect-url', data })
  },
  getUrlProperty: async () => {
    return await request.get({ url: '/tk/tiktok-business-auth/url-property' })
  },
  unbind: async (id: number) => {
    return await request.delete({ url: '/tk/tiktok-business-account/unbind', params: { id } })
  }
}


export interface TkTiktokTtoTcmAccountVO {
  id: number
  ttoTcmAccountId?: string
  ttoTcmAccountIds?: string
  advertiserIds?: string
  displayName?: string
  scopes?: string
  tokenStatus?: string
  authStatus?: string
  lastAuthTime?: string
  failReason?: string
}

export const TkTiktokTtoTcmAccountApi = {
  getPage: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-tto-tcm-account/page', params })
  },
  authorizeByRedirect: async (data: any = {}) => {
    return await request.post({ url: '/tk/tiktok-tto-tcm-auth/redirect-url', data })
  },
  unbind: async (id: number) => {
    return await request.delete({ url: '/tk/tiktok-tto-tcm-account/unbind', params: { id } })
  }
}

export interface TkTiktokOneOfficialCampaignVO {
  campaignId?: string
  campaignName?: string
  campaignType?: string
  brandName?: string
  inviteLink?: string
  createTime?: string
  handleNames?: string
}

export interface TkTiktokOneAttachPublishVO {
  id: number
  onePublishId?: number
  businessAccountId?: number
  officialInviteLink?: string
  campaignId?: string
  videoUrl?: string
  shareId?: string
  postIds?: string
  attachStatus?: string
  joinStatus?: string
  publishStatus?: string
  failReason?: string
  productionNote?: string
  watchNowVerified?: boolean
  lastPollTime?: string
  publishedTime?: string
}

export const TkTiktokOneAttachApi = {
  listOfficialCampaigns: async (params: any = {}) => {
    return await request.get({ url: '/tk/tiktok-one/campaigns', params })
  },
  applyOfficialInviteLink: async (onePublishId: number, data: TkTiktokOneOfficialCampaignVO) => {
    return await request.post({ url: `/tk/tiktok-one/campaigns/${onePublishId}/apply-invite-link`, data })
  },
  publishAndAttach: async (data: {
    onePublishId?: number
    businessAccountId: number
    officialInviteLink?: string
    campaignId?: string
    videoUrl?: string
    caption?: string
    privacyLevel?: string
  }) => {
    return await request.post<TkTiktokOneAttachPublishVO>({ url: '/tk/tiktok-one/attach/publish', data })
  },
  getAttach: async (id: number) => {
    return await request.get<TkTiktokOneAttachPublishVO>({ url: `/tk/tiktok-one/attach/${id}` })
  },
  pageAttach: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-one/attach/page', params })
  },
  brandLink: async (data: any) => {
    return await request.post({ url: '/tk/tiktok-one/attach/link/brand', data })
  },
  brandLinkStatus: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-one/attach/link/brand/status', params })
  },
  creatorLink: async (data: any) => {
    return await request.post({ url: '/tk/tiktok-one/attach/link/creator', data })
  },
  creatorLinkRequests: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-one/attach/link/creator/requests', params })
  },
  creatorConfirm: async (data: any) => {
    return await request.post({ url: '/tk/tiktok-one/attach/link/creator/confirm', data })
  }
}

export const TkTiktokAccountGroupApi = {
  getPage: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-account-group/page', params })
  },
  create: async (data: TkTiktokAccountGroupVO) => {
    return await request.post({ url: '/tk/tiktok-account-group', data })
  },
  update: async (data: TkTiktokAccountGroupVO) => {
    return await request.put({ url: '/tk/tiktok-account-group', data })
  },
  delete: async (id: number) => {
    return await request.delete({ url: '/tk/tiktok-account-group', params: { id } })
  }
}

export interface TkPhotoUploadStatus {
  uploadId: string; status: string; failReason?: string; mediaId?: number; fileUrl?: string; width?: number; height?: number
}

export const TkTiktokPublishApi = {
  createPhotoUpload: async (data: FormData): Promise<TkPhotoUploadStatus> => {
    const res = await request.upload<{ data: TkPhotoUploadStatus }>({ url: '/tk/tiktok-publish/media/photo/uploads', data, timeout: 90000 })
    return res.data as TkPhotoUploadStatus
  },
  photoUploadStatus: (id: string): Promise<TkPhotoUploadStatus> => request.get({ url: `/tk/tiktok-publish/media/photo/uploads/${encodeURIComponent(id)}` }),
  retryPhotoUpload: (id: string): Promise<TkPhotoUploadStatus> => request.post({ url: `/tk/tiktok-publish/media/photo/uploads/${encodeURIComponent(id)}/retry` }),
  cancelPhotoUpload: (id: string) => request.delete({ url: `/tk/tiktok-publish/media/photo/uploads/${encodeURIComponent(id)}` }),
  queryCreators: async (data: { accountIds: number[]; groupIds: number[] }): Promise<Record<string, {
    privacyLevelOptions: string[]; commentDisabled: boolean
  }>> => request.post({ url: '/tk/tiktok-publish/creator-info', data }),
  uploadPhoto: async (data: FormData) => {
    const res = await request.upload<{ data: TkTiktokPublishMediaVO }>({
      url: '/tk/tiktok-publish/media/photo/upload', data, timeout: 2 * 60 * 1000
    })
    return res.data as TkTiktokPublishMediaVO
  },
  uploadMedia: async (data: FormData, option: any = {}) => {
    const res = await request.upload<{ data: TkTiktokPublishMediaVO }>({
      url: '/tk/tiktok-publish/media/upload',
      data,
      timeout: 15 * 60 * 1000,
      ...option
    })
    return res.data as TkTiktokPublishMediaVO
  },
  create: async (data: {
    generationTaskId?: number
    uploadedVideoId?: number
    mediaType?: 'VIDEO' | 'PHOTO'
    uploadedPhotoIds?: number[]
    photoCoverIndex?: number
    autoAddMusic?: boolean
    coverTimestampMs?: number
    accountIds?: number[]
    groupIds?: number[]
    title?: string
    caption?: string
    postMode?: string
    privacyLevel?: string
    allowComment?: boolean
    allowDuet?: boolean
    allowStitch?: boolean
    commercialContent?: boolean
    brandContent?: boolean
    aigcContent?: boolean
    scheduledAt?: string
  }) => {
    return await request.post({ url: '/tk/tiktok-publish/create', data })
  },
  reschedule: async (data: { taskId: number; scheduledAt: string }) => {
    return await request.post({ url: '/tk/tiktok-publish/reschedule', data })
  },
  cancelScheduled: async (taskId: number) => {
    return await request.post({ url: '/tk/tiktok-publish/cancel', params: { taskId } })
  },
  getTaskPage: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-publish/task-page', params })
  },
  getDetailPage: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-publish/detail-page', params })
  },
  retry: async (detailId: number) => {
    return await request.post({ url: '/tk/tiktok-publish/retry', params: { detailId } })
  },
  syncStatus: async (taskId: number) => {
    return await request.post({ url: '/tk/tiktok-publish/status/sync', params: { taskId } })
  },
  registerPublishUrl: async (data: {
    generationTaskId: number
    publishDetailId?: number
    publishUrl: string
  }): Promise<TkTiktokPublishUrlVO> => {
    return await request.post({ url: '/tk/tiktok-publish/publish-url/register', data })
  },
  syncPublishLinks: async (detailId: number): Promise<TkTiktokPublishDetailVO> => {
    return await request.post({ url: '/tk/tiktok-publish/link/sync', params: { detailId } })
  },
  getPostPage: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-publish/post-page', params })
  }
}

export const TkTiktokContentDisplayApi = {
  getPage: async (params: any) => {
    return await request.get({ url: '/tk/tiktok-content-display/page', params })
  },
  sync: async (accountId: number): Promise<TkTiktokContentSyncVO> => {
    return await request.post({ url: '/tk/tiktok-content-display/sync', params: { accountId } })
  },
  refresh: async (accountId: number, videoId: string): Promise<TkTiktokContentVideoVO> => {
    return await request.post({ url: '/tk/tiktok-content-display/refresh', params: { accountId, videoId } })
  }
}

export interface TkTiktokPublishMediaVO {
  id: number
  fileName: string
  fileUrl: string
  coverUrl?: string
  fileSize: number
  mimeType?: string
  status: string
}

export interface TkTiktokMediaUploadSessionVO {
  uploadId: string
  uploadMode?: 'local' | 'oss'
  chunkSize?: number
  totalChunks?: number
  uploadedSize?: number
  uploadedChunks?: number[]
  uploadUrl?: string
  publicUrl?: string
  objectKey?: string
  accessKeyId?: string
  policy?: string
  signature?: string
  successActionStatus?: string
  expiration?: string
}

export interface TkTiktokMediaUploadCompleteVO {
  uploadedVideoId: number
}

export const TkTiktokMediaUploadApi = {
  createMediaUploadSession: async (data: {
    fileName: string
    fileSize: number
    contentType?: string
  }) => {
    return await request.post<TkTiktokMediaUploadSessionVO>({
      url: '/tk/tiktok-publish/media/session/create',
      data
    })
  },
  getMediaUploadSession: async (uploadId: string) => {
    return await request.get<TkTiktokMediaUploadSessionVO>({
      url: `/tk/tiktok-publish/media/session/${uploadId}`
    })
  },
  uploadMediaChunk: async (data: FormData, uploadId: string, chunkIndex: number, option: any = {}) => {
    return await request.upload({
      url: '/tk/tiktok-publish/media/chunk',
      data,
      params: { uploadId, chunkIndex },
      timeout: 15 * 60 * 1000,
      ...option
    })
  },
  completeMediaUpload: async (data: {
    uploadId: string
    fileName?: string
    fileSize?: number
    contentType?: string
  }) => {
    return await request.post<TkTiktokMediaUploadCompleteVO>({
      url: '/tk/tiktok-publish/media/session/complete',
      data
    })
  },
  cancelMediaUpload: async (uploadId: string) => {
    return await request.delete({
      url: `/tk/tiktok-publish/media/session/${uploadId}`
    })
  }
}
