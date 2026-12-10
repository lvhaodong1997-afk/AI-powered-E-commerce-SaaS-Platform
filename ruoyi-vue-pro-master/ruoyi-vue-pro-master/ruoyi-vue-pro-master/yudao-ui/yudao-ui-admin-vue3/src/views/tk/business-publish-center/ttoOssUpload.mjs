export const TTO_PART_BYTES = 64 * 1024 * 1024
export const TTO_MAX_BYTES = 1_000_000_000

/**
 * @param {Blob} file
 * @param {number[]} completed
 * @param {(part: number, body: Blob, report: (bytes: number) => void) => Promise<void>} send
 * @param {(bytes: number) => void} report
 * @param {AbortSignal} [signal]
 */
export async function uploadTtoParts(file, completed, send, report, signal) {
  const pending = []
  const loaded = new Map()
  const count = Math.ceil(file.size / TTO_PART_BYTES)
  for (let number = 1; number <= count; number++) {
    const start = (number - 1) * TTO_PART_BYTES
    const end = Math.min(start + TTO_PART_BYTES, file.size)
    if (completed.includes(number)) loaded.set(number, end - start)
    else pending.push({ number, start, end })
  }
  const progress = () => report([...loaded.values()].reduce((total, bytes) => total + bytes, 0))
  progress()
  let failed = false
  let failure
  const worker = async () => {
    while (!signal?.aborted && !failed && pending.length) {
      const part = pending.shift()
      if (!part) return
      const { number, start, end } = part
      try {
        await send(number, file.slice(start, end), (bytes) => {
          loaded.set(number, Math.min(bytes, end - start))
          progress()
        })
        completed.push(number)
        loaded.set(number, end - start)
      } catch (error) {
        if (!failed) failure = error
        failed = true
        loaded.delete(number)
      }
      progress()
    }
  }
  await Promise.all([worker(), worker()])
  signal?.throwIfAborted()
  if (failed) throw failure
}

/** @param {string} url @param {Blob} body @param {(bytes: number) => void} report @param {AbortSignal} signal */
export function putTtoPart(url, body, report, signal) {
  return new Promise((resolve, reject) => {
    signal.throwIfAborted()
    const xhr = new XMLHttpRequest()
    const abort = () => xhr.abort()
    xhr.open('PUT', url)
    xhr.timeout = 20 * 60 * 1000
    xhr.upload.onprogress = (event) => report(event.loaded)
    xhr.onloadend = () => signal.removeEventListener('abort', abort)
    xhr.onload = () => xhr.status >= 200 && xhr.status < 300 && xhr.getResponseHeader('ETag')
      ? resolve(undefined) : reject(new Error('OSS part upload failed'))
    xhr.onerror = () => reject(new Error('OSS connection failed'))
    xhr.ontimeout = () => reject(new Error('OSS part timed out'))
    xhr.onabort = () => reject(signal.reason)
    signal.addEventListener('abort', abort, { once: true })
    xhr.send(body)
  })
}
