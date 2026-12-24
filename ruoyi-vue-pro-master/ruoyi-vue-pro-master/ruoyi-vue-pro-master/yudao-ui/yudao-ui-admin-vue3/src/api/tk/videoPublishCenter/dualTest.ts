import request from '@/config/axios'

export interface DualTestStatus {
  id: string
  phase: 'B' | 'A' | 'RETRY' | 'READY' | 'PENDING' | 'FAILED' | 'VERIFIED'
  qrUrl?: string
  scanned: boolean
  qrRemainingSeconds: number
  remainingSeconds: number
  publisherGranted: boolean
  statsGranted: boolean
  publisherName?: string
  statsName?: string
  note?: string
  videoId?: string
  views?: number
}

const base = '/tk/tiktok-auth/dual-test'
export const dualTest = {
  available: () => request.get<boolean>({ url: `${base}/available` }),
  start: () => request.post<DualTestStatus>({ url: `${base}/start`, timeout: 60000 }),
  status: (id: string) => request.get<DualTestStatus | null>({ url: `${base}/${id}/status`, timeout: 60000 }),
  retry: (id: string) => request.post<DualTestStatus | null>({ url: `${base}/${id}/retry`, timeout: 60000 }),
  close: (id: string) => request.post({ url: `${base}/${id}/close` }),
  verify: (id: string) => request.post<DualTestStatus | null>({ url: `${base}/${id}/verify`, timeout: 90000 }),
  draft: async (id: string, file: File) => {
    const data = new FormData()
    data.append('file', file)
    data.append('confirmed', 'true')
    const result = await request.upload<{ data: DualTestStatus | null }>({ url: `${base}/${id}/draft`, data, timeout: 180000 })
    return result.data
  }
}
