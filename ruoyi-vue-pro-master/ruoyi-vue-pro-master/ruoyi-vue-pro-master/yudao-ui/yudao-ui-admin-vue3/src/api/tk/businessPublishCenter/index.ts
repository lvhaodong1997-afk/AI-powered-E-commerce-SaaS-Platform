import request from '@/config/axios'

export interface TkBusinessCenterPublishReq {
  businessAccountId: number
  mediaType?: 'VIDEO' | 'PHOTO'
  generationTaskId?: number
  videoUrl?: string
  photoImages?: string[]
  photoCoverIndex?: number
  title?: string
  caption?: string
  hashtags?: string[]
  draft?: boolean
  locationId?: string
  locationName?: string
  validatePostSettings?: boolean
  privacyLevel?: string
  disableComment?: boolean
  disableDuet?: boolean
  disableStitch?: boolean
  isAiGenerated?: boolean
  autoAddMusic?: boolean
  thumbnailOffset?: number
  customThumbnailUrl?: string
}

export interface TkBusinessCenterPublishVO {
  id?: number
  businessAccountId?: number
  openId?: string
  mediaType?: string
  draftFlag?: boolean
  caption?: string
  mediaUrls?: string
  shareId?: string
  officialStatus?: string
  officialMessage?: string
  officialData?: any
  failReason?: string
  lastPollTime?: string
  createTime?: string
}

export interface TkBusinessCenterReadyVideoVO {
  generationTaskId: number
  title?: string
  outputUrl?: string
  publicUrl?: string
  urlReadyReason?: string
  createTime?: string
}

export interface TkBusinessCenterTtoPrerequisiteVO {
  tcmConfigured: boolean
  tcmAccountAuthorized: boolean
  officialInviteReady: boolean
  blockedReason?: string
  hint?: string
}

export interface TkTtoSavedInvite {
  id: string
  inviteLink: string
  remark: string
}

export interface TkTtoUploadStatus {
  id: string
  uploadedParts: number[]
  url?: string
}

export type TkTtoJoinState = 'JOINED_CONFIRMED' | 'NEEDS_JOIN' | 'JOIN_FAILED' | 'UNKNOWN'

export interface TkTtoJoinDetail {
  source?: 'OFFICIAL' | 'MANUAL' | 'LEGACY' | null
  confirmedAt?: string | null
  state: TkTtoJoinState
  ongoingCollabs: boolean
  reason?: string
  requestId?: string
  attemptedAt?: string | number
}

export interface TkTtoJoinVerification {
  detail: TkTtoJoinDetail
  outcome: 'RECORDED_OFFICIAL' | 'AUTH_REQUIRED' | 'QUERY_UNAVAILABLE' | 'CAMPAIGN_NOT_FOUND'
    | 'SCAN_LIMIT' | 'NO_PARTICIPATION_EVIDENCE'
}

const BASE = '/tk/tiktok-business-center'

export interface TkBusinessAttachTask {
  id: string
  state: string
  joinStatus?: string
  publishStatus?: string
  associationStatus?: string
  watchNowStatus?: string
  anchorStatus?: string
  campaignId?: string
  verifiedAt?: string | number
  postIds?: string
  error?: string
  createdAt?: string
}

export const TkBusinessPublishCenterApi = {
  getProfile: async (id: number) => {
    return await request.get({ url: `${BASE}/accounts/${id}/profile` })
  },
  getInsights: async (id: number, params?: { startDate?: string; endDate?: string }) => {
    return await request.get({ url: `${BASE}/accounts/${id}/insights`, params })
  },
  getTokenInfo: async (id: number) => {
    return await request.get({ url: `${BASE}/accounts/${id}/token-info` })
  },
  listReadyVideos: async () => {
    return await request.get<TkBusinessCenterReadyVideoVO[]>({ url: `${BASE}/ready-videos` })
  },
  uploadMedia: async (data: FormData) => {
    const res = await request.upload<{ data: { url: string; originalUrl?: string } }>({
      url: `${BASE}/media/upload`,
      data,
      timeout: 120000
    })
    return (res as any)?.data ?? res
  },
  publish: async (data: TkBusinessCenterPublishReq) => {
    return await request.post<TkBusinessCenterPublishVO>({ url: `${BASE}/publish`, data })
  },
  getPublishPage: async (params: { businessAccountId?: number; pageNo: number; pageSize: number }) => {
    return await request.get({ url: `${BASE}/publish/page`, params })
  },
  pollPublish: async (id: number) => {
    return await request.get<TkBusinessCenterPublishVO>({ url: `${BASE}/publish/${id}/status` })
  },
  getVideoSettings: async (businessAccountId: number) => {
    return await request.get({ url: `${BASE}/publish/settings`, params: { businessAccountId } })
  },
  suggestHashtags: async (businessAccountId: number, keyword: string, language?: string) => {
    return await request.get({ url: `${BASE}/publish/hashtags`, params: { businessAccountId, keyword, language } })
  },
  searchLocations: async (businessAccountId: number, searchQuery: string) => {
    return await request.get({ url: `${BASE}/publish/locations`, params: { businessAccountId, searchQuery } })
  },
  listVideos: async (params: Record<string, any>) => {
    return await request.get({ url: `${BASE}/videos`, params })
  },
  listComments: async (params: Record<string, any>) => {
    return await request.get({ url: `${BASE}/comments`, params })
  },
  listCommentReplies: async (params: Record<string, any>) => {
    return await request.get({ url: `${BASE}/comments/replies`, params })
  },
  createComment: async (businessAccountId: number, data: Record<string, any>) => {
    return await request.post({ url: `${BASE}/comments`, params: { businessAccountId }, data })
  },
  createCommentReply: async (businessAccountId: number, data: Record<string, any>) => {
    return await request.post({ url: `${BASE}/comments/replies`, params: { businessAccountId }, data })
  },
  likeComment: async (businessAccountId: number, commentId: string, action?: string) => {
    return await request.post({ url: `${BASE}/comments/like`, params: { businessAccountId, commentId, action } })
  },
  hideComment: async (businessAccountId: number, commentId: string, videoId: string, action?: string) => {
    return await request.post({ url: `${BASE}/comments/hide`, params: { businessAccountId, commentId, videoId, action } })
  },
  deleteComment: async (businessAccountId: number, commentId: string) => {
    return await request.post({ url: `${BASE}/comments/delete`, params: { businessAccountId, commentId } })
  },
  uploadCommentImage: async (businessAccountId: number, data: FormData) => {
    const res = await request.upload({
      url: `${BASE}/comments/image/upload?businessAccountId=${encodeURIComponent(String(businessAccountId))}`,
      data,
      timeout: 60000
    })
    return (res as any)?.data ?? res
  },
  trendingSearch: async (businessAccountId: number, personalized?: boolean) => {
    return await request.get({ url: `${BASE}/discovery/trending`, params: { businessAccountId, personalized } })
  },
  recommendedKeywords: async (businessAccountId: number, query: string, personalized?: boolean) => {
    return await request.get({ url: `${BASE}/discovery/keywords`, params: { businessAccountId, query, personalized } })
  },
  updateSparkSetting: async (params: {
    businessAccountId: number
    itemId: string
    adPromotable: boolean
    authorizationDays?: number
  }) => {
    return await request.post({ url: `${BASE}/spark/setting`, params })
  },
  createSparkAuthorize: async (params: { businessAccountId: number; itemId: string; authorizationDays?: number }) => {
    return await request.post({ url: `${BASE}/spark/authorize`, params })
  },
  getSparkStatus: async (businessAccountId: number, itemId: string) => {
    return await request.get({ url: `${BASE}/spark/status`, params: { businessAccountId, itemId } })
  },
  deleteSparkAuthorize: async (businessAccountId: number, itemId: string) => {
    return await request.post({ url: `${BASE}/spark/delete`, params: { businessAccountId, itemId } })
  },
  recommendSparkVideos: async (businessAccountId: number, extra?: Record<string, any>) => {
    return await request.get({ url: `${BASE}/spark/recommend`, params: { businessAccountId, ...(extra || {}) } })
  },
  getTtoPrerequisites: async () => {
    return await request.get<TkBusinessCenterTtoPrerequisiteVO>({ url: `${BASE}/tto/prerequisites` })
  },
  createTtoUpload: (data: { businessAccountId: number; fileName: string; fileSize: number }) =>
    request.post<TkTtoUploadStatus>({ url: `${BASE}/tto/uploads`, data }),
  getTtoUpload: (id: string) => request.get<TkTtoUploadStatus>({ url: `${BASE}/tto/uploads/${id}` }),
  signTtoPart: (id: string, partNumber: number) =>
    request.post<string>({ url: `${BASE}/tto/uploads/${id}/parts/${partNumber}` }),
  completeTtoUpload: (id: string) =>
    request.post<TkTtoUploadStatus>({ url: `${BASE}/tto/uploads/${id}/complete`, timeout: 60000 }),
  cancelTtoUpload: (id: string) => request.delete<boolean>({ url: `${BASE}/tto/uploads/${id}` }),
  listTtoInvites: () => request.get<TkTtoSavedInvite[]>({ url: `${BASE}/tto/invites` }),
  decodeTtoInvitePoster: (data: FormData) =>
    request.post<string[]>({ url: `${BASE}/tto/invites/decode`, data }),
  saveTtoInvite: (data: { inviteLink: string; remark: string }) =>
    request.post<TkTtoSavedInvite>({ url: `${BASE}/tto/invites`, data }),
  updateTtoInviteRemark: (id: string, remark: string) =>
    request.put<TkTtoSavedInvite>({ url: `${BASE}/tto/invites/${id}/remark`, data: { remark } }),
  getTtoJoinState: (id: string, businessAccountId: number) =>
    request.get<TkTtoJoinState>({ url: `${BASE}/tto/invites/${id}/status`, params: { businessAccountId } }),
  getTtoJoinDetail: (id: string, businessAccountId: number) =>
    request.get<TkTtoJoinDetail>({ url: `${BASE}/tto/invites/${id}/join-detail`, params: { businessAccountId } }),
  verifyTtoJoin: (id: string, businessAccountId: number) =>
    request.get<TkTtoJoinVerification>({ url: `${BASE}/tto/invites/${id}/join-verification`, params: { businessAccountId }, timeout: 30000 }),
  joinSavedTtoInvite: (id: string, businessAccountId: number) =>
    request.post<TkTtoJoinState>({ url: `${BASE}/tto/invites/${id}/join`, params: { businessAccountId }, timeout: 120000 }),
  submitTtoPublish: (data: { businessAccountId: number; officialInviteLink?: string; inviteId?: string; generationTaskId?: number; videoUrl?: string; caption?: string; idempotencyKey: string }) =>
    request.post<TkBusinessAttachTask>({ url: `${BASE}/tto/publish`, data, timeout: 120000 }),
  listTtoPublishes: (businessAccountId: number) =>
    request.get<TkBusinessAttachTask[]>({ url: `${BASE}/tto/publish`, params: { businessAccountId } }),
  pollTtoPublish: (id: string) =>
    request.get<TkBusinessAttachTask>({ url: `${BASE}/tto/publish/${id}/status` }),
  joinCampaign: async (businessAccountId: number, inviteLink: string) => {
    return await request.post({ url: `${BASE}/tto/join`, params: { businessAccountId, inviteLink } })
  },
  linkCampaignVideo: async (businessAccountId: number, inviteLink: string, videoId: string) => {
    return await request.post({ url: `${BASE}/tto/link`, params: { businessAccountId, inviteLink, videoId } })
  },
  linkSavedTtoVideo: (businessAccountId: number, inviteId: string, videoId: string) =>
    request.post({ url: `${BASE}/tto/link`, params: { businessAccountId, inviteId, videoId } })
}
