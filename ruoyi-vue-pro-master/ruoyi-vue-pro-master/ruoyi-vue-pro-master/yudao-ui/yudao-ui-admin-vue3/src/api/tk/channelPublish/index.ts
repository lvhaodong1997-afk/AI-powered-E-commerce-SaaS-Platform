import request from '@/config/axios'
import type { SocialVideoUploadSession } from '@/api/tk/socialPublish'

export type Channel = 'x' | 'youtube'
export interface ChannelAccount { id: string; name: string; username?: string; status: string }
export interface SubscriberDay { day: string; gained?: number; lost?: number }
export interface SubscriberSnapshot {
  accountId?: string
  state: string
  syncedAt?: string
  throttled?: boolean
  totals?: { hidden: boolean; subscriberCount?: string; viewCount?: string; videoCount?: string }
  report?: { state: string; days?: SubscriberDay[] }
}
export function youtubeSubscribers(id: string, video = false) {
  const base = `/tk/channel-publish/youtube/${video ? 'history' : 'accounts'}/${id}/subscribers`
  return {
    read: (refresh: boolean) => request.post<SubscriberSnapshot>({ url: base, params: { refresh }, timeout: 130000 }),
    authorize: () => request.post<{ authorizeUrl: string; sessionId: string }>({ url: base + '/authorize' })
  }
}
export interface ChannelRecord {
  id: string
  title: string
  accountName: string
  status: string
  stage?: string
  url?: string
  youtubeVideoId?: string
  publishedTime?: number | string
  errorCode?: string
  createTime?: number | string
}
export type CommentAction = 'POST' | 'REPLY' | 'EDIT' | 'DELETE' | 'APPROVE' | 'REJECT'
export interface YoutubeComment {
  id: string
  threadId: string
  author: string
  avatar?: string
  text: string
  publishedAt: string
  likes?: number
  mine: boolean
  held: boolean
  canReply: boolean
  replyCount: number
  pendingReplies?: YoutubeComment[]
  review?: CommentFilters
}
export interface YoutubeActivity { action: CommentAction; outcome: string; created: number }
export interface CommentFilters { held?: boolean; query?: string; page?: string; threadId?: string }
export interface CommentChange { action: CommentAction; requestId: string; threadId?: string; commentId?: string; text?: string; review?: CommentFilters }
export function youtubeComments(id: string) {
  const base = `/tk/channel-publish/youtube/history/${id}/comments`
  return {
    authorize: () => request.post<{ authorizeUrl: string; sessionId: string }>({ url: base + '/authorize' }),
    list: (data: CommentFilters) => request.post<{ state: string; items?: YoutubeComment[]; next?: string }>({ url: base + '/list', data, timeout: 95000 }),
    change: (data: CommentChange) => request.post<{ state: string }>({ url: base + '/actions', data, timeout: 150000 }),
    activity: () => request.get<YoutubeActivity[]>({ url: base + '/activity' })
  }
}
export interface ChannelVideoUpload {
  id: string
  fileName: string
  status: string
  metadataStatus: string
  fileSize: number
  durationSeconds?: number
}
export type ChannelVideoSource = { generationTaskId: string; mediaId?: never } | { mediaId: string; generationTaskId?: never }
interface VideoFileInfo { fileName: string; fileSize: number; contentType: string }
export type ChannelSubmission = (ChannelVideoSource | { photoIds: string[]; mediaId?: never; generationTaskId?: never }) & {
  accountId: string
  idempotencyKey: string
  text: string
  title?: string
  privacy?: string
  forKids?: boolean
  synthetic?: boolean
}

export function channelApi(channel: Channel) {
  const base = '/tk/channel-publish/' + channel
  return {
    capabilities: () => request.get<{ enabled: boolean; localUpload: boolean; maxUploadBytes: number; photoUpload?: boolean }>({ url: base + '/capabilities' }),
    uploadPhoto: (file: File) => {
      const data = new FormData()
      data.append('file', file)
      return request.post<string>({ url: base + '/media/photo-upload', data, headersType: 'multipart/form-data' })
    },
    uploadSession: (data: VideoFileInfo) => request.post<SocialVideoUploadSession>({ url: base + '/media/video-upload-session', data }),
    uploadComplete: (data: VideoFileInfo & { uploadId: string; objectKey: string }) =>
      request.post<ChannelVideoUpload>({ url: base + '/media/video-upload-complete', data }),
    uploadedVideo: (id: string) => request.get<ChannelVideoUpload>({ url: base + '/media/get', params: { id } }),
    accounts: () => request.get<ChannelAccount[]>({ url: base + '/accounts' }),
    authorize: () => request.post<{ authorizeUrl: string; sessionId: string }>({ url: base + '/authorize' }),
    session: (sessionId: string) => request.get<string>({ url: base + '/session', params: { sessionId } }),
    disconnect: (id: string) => request.delete({ url: base + '/accounts/' + id }),
    submit: (data: ChannelSubmission) => request.post<string>({ url: base + '/create', data, timeout: 180000 }),
    history: (params: { pageNo: number; pageSize: number }) =>
      request.get<{ list: ChannelRecord[]; total: number }>({ url: base + '/history', params }),
    resume: (id: string) => request.post({ url: base + '/resume/' + id })
  }
}
