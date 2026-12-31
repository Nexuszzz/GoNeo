import assert from 'node:assert/strict'
import test from 'node:test'
import { tanganiLive } from '../lib/http.js'
import { ALAMAT_LIVE, FUNGSI, MODEL_LIVE, izinLive, konfigurasiLive, susunSetup } from '../lib/live.js'

const KUNCI = 'kunci-gemini-uji-rahasia'
const cfg = konfigurasiLive({ GEMINI_API_KEY: KUNCI })

test('token sekali pakai, sebentar, dan terkunci ke peran serta daftar perintah', async () => {
  let minta
  const kini = Date.UTC(2026, 11, 31, 1, 0, 0)
  const izin = await izinLive(cfg, kini, async (url, o) => { minta = { url, o, isi: JSON.parse(o.body) }; return new Response(JSON.stringify({ name: 'auth_tokens/abc' })) })
  assert.equal(minta.url, 'https://generativelanguage.googleapis.com/v1beta/auth_tokens')
  assert.equal(minta.o.headers['x-goog-api-key'], KUNCI)
  assert.deepEqual([minta.isi.uses, minta.isi.newSessionExpireTime, minta.isi.expireTime], [1, '2026-12-31T01:01:00Z', '2026-12-31T01:20:00Z'])
  assert.deepEqual(minta.isi.bidiGenerateContentSetup, susunSetup())
  assert.equal(izin.token, 'auth_tokens/abc')
  assert.equal(izin.alamat, ALAMAT_LIVE)
  assert.equal(izin.setup.model, `models/${MODEL_LIVE}`)
  assert.ok(!JSON.stringify(izin).includes(KUNCI), 'kunci tidak pernah sampai ke HP')
})

test('daftar perintah tidak memuat motor stop, dan semuanya tidak menghambat kata berhenti', () => {
  const nama = FUNGSI.map((f) => f.name)
  assert.ok(nama.includes('berhenti') && nama.includes('gerak') && nama.includes('pergi_ke'))
  assert.ok(!nama.some((n) => /motor|darurat|emergency/.test(n)))
  assert.equal(new Set(nama).size, nama.length)
  for (const f of FUNGSI) assert.equal(f.behavior, 'NON_BLOCKING', f.name)
})

test('galat diterjemahkan tanpa membocorkan kunci, dan hanya pilot yang dapat izin', async () => {
  const balas = (status, isi = { error: { message: KUNCI } }) => async () => new Response(JSON.stringify(isi), { status })
  for (const [status, hasil] of [[400, 503], [403, 503], [404, 503], [429, 429], [500, 502], [200, 502]]) {
    await assert.rejects(izinLive(cfg, Date.now(), balas(status)), (e) => e.status === hasil && !e.message.includes(KUNCI))
  }
  await assert.rejects(izinLive(cfg, Date.now(), async () => { throw new Error('x') }), (e) => e.status === 504)
  const lama = { ...process.env }
  Object.assign(process.env, { LIVEKIT_URL: 'wss://uji.example', LIVEKIT_API_KEY: 'k', LIVEKIT_API_SECRET: 'rahasia-uji-0123456789-0123456789-0123', SIARAN_KUNCI_PILOT: 'kunci-pilot-uji', GEMINI_API_KEY: '' })
  const minta = (kunci) => tanganiLive(new Request('https://web.example/api/live', { method: 'POST', headers: kunci ? { Authorization: `Bearer ${kunci}` } : {} }))
  try {
    assert.equal((await minta()).status, 401)
    assert.equal((await minta('kunci-pilot-uji')).status, 503)
  } finally { process.env = lama }
})
