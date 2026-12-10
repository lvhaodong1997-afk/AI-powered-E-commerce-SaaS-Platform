const assert = require('node:assert/strict')
const test = require('node:test')
const load = () => import('../src/views/tk/business-publish-center/ttoOssUpload.mjs')

test('a full 1 GB business video uses 15 parts without allocating a video', async () => {
  const { uploadTtoParts, TTO_MAX_BYTES, TTO_PART_BYTES } = await load()
  assert.equal(TTO_MAX_BYTES, 1_000_000_000)
  const sent = []
  const file = { size: TTO_MAX_BYTES, slice: (start, end) => ({ size: end - start }) }
  await uploadTtoParts(file, [], async (part, body) => sent.push([part, body.size]), () => {})
  assert.equal(sent.length, 15)
  assert.deepEqual(sent[0], [1, TTO_PART_BYTES])
  assert.deepEqual(sent.at(-1), [15, 60_475_904])
})

test('retries the failed part only, preserving 64 MiB boundaries and the last byte', async () => {
  const { uploadTtoParts, TTO_PART_BYTES } = await load()
  const sizes = []
  const completed = []
  const progress = []
  const file = { size: TTO_PART_BYTES + 1, slice: (start, end) => ({ size: end - start }) }
  const send = async (number, body, report) => {
    sizes.push([number, body.size])
    report(body.size)
    if (number === 2 && sizes.filter(([part]) => part === 2).length === 1) throw Error('network')
  }
  await assert.rejects(uploadTtoParts(file, completed, send, (value) => progress.push(value)), /network/)
  assert.deepEqual(completed, [1])
  await uploadTtoParts(file, completed, send, (value) => progress.push(value))
  assert.deepEqual(sizes, [[1, 64 * 1024 * 1024], [2, 1], [2, 1]])
  assert.equal(progress.at(-1), file.size)
})

test('does not start new requests on cancellation', async () => {
  const { uploadTtoParts, TTO_PART_BYTES } = await load()
  const controller = new AbortController()
  const file = { size: 3 * TTO_PART_BYTES, slice: () => ({}) }
  const started = []
  await assert.rejects(uploadTtoParts(file, [], async (number) => {
    started.push(number)
    controller.abort()
  }, () => {}, controller.signal), { name: 'AbortError' })
  assert.deepEqual(started, [1])
})
