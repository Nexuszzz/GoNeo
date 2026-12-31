import assert from 'node:assert/strict'
import { createHmac } from 'node:crypto'
import test from 'node:test'
import {
  GalatSiaran, LAMA_SESI_DETIK, Pembatas, buatId, kedaluwarsa, konfigurasi, masukSiaran, mulaiSiaran, pinUntuk, rapikanNama,
} from '../lib/siaran.js'

const env = {
  LIVEKIT_URL: 'wss://uji.example',
  LIVEKIT_API_KEY: 'kunci-uji',
  LIVEKIT_API_SECRET: 'rahasia-uji-0123456789-0123456789-0123',
  SIARAN_KUNCI_PILOT: 'kunci-pilot-uji',
}
const cfg = konfigurasi(env)
const kini = 1_790_000_000
const mulai = (tambahan = {}) =>
  mulaiSiaran(cfg, { kunciPilot: env.SIARAN_KUNCI_PILOT, alamat: 'https://web.example', sekarang: kini, ...tambahan })
const galat = (status) => (e) => e instanceof GalatSiaran && e.status === status

function isiToken(token) {
  const [kepala, isi, tanda] = token.split('.')
  assert.equal(createHmac('sha256', cfg.rahasia).update(`${kepala}.${isi}`).digest('base64url'), tanda)
  return JSON.parse(Buffer.from(isi, 'base64url'))
}

test('konfigurasi kosong menyebut semua yang kurang tanpa membocorkan isi', () => {
  assert.throws(() => konfigurasi({ LIVEKIT_API_SECRET: 'pendek-rahasia' }), (e) =>
    e.status === 503 && /LIVEKIT_URL/.test(e.message) && /SIARAN_KUNCI_PILOT/.test(e.message) && !/pendek-rahasia/.test(e.message))
})

test('pilot membuka sesi dan penonton masuk dengan PIN-nya', () => {
  const s = mulai()
  assert.match(s.pin, /^\d{6}$/)
  assert.equal(s.tautan, `https://web.example/s/${s.id}`)
  assert.equal(kedaluwarsa(s.id), kini + LAMA_SESI_DETIK)
  const pilot = isiToken(s.token)
  assert.equal(pilot.sub, 'pilot')
  assert.equal(pilot.video.canPublish, true)

  const p = isiToken(masukSiaran(cfg, { id: s.id, pin: s.pin, nama: 'Budi', sekarang: kini + 60 }).token)
  assert.equal(p.video.room, pilot.video.room)
  assert.equal(p.name, 'Budi')
  assert.deepEqual([p.video.canPublish, p.video.canPublishData, p.video.canSubscribe], [false, false, true])
  assert.notEqual(p.sub, 'pilot')
  for (const terlarang of ['roomAdmin', 'roomCreate', 'roomList', 'roomRecord', 'canUpdateOwnMetadata']) {
    assert.equal(p.video[terlarang], undefined)
  }
})

test('kunci pilot salah ditolak', () => {
  assert.throws(() => mulai({ kunciPilot: 'kunci-pilot-ujI' }), galat(401))
  assert.throws(() => mulai({ kunciPilot: '' }), galat(401))
})

test('PIN salah, PIN sesi lain, dan link rusak ditolak', () => {
  const s = mulai()
  const salah = s.pin === '000000' ? '000001' : '000000'
  assert.throws(() => masukSiaran(cfg, { id: s.id, pin: salah, sekarang: kini }), galat(401))
  assert.throws(() => masukSiaran(cfg, { id: s.id, pin: undefined, sekarang: kini }), galat(401))
  const lain = mulai()
  if (lain.pin !== s.pin) assert.throws(() => masukSiaran(cfg, { id: lain.id, pin: s.pin, sekarang: kini }), galat(401))
  for (const id of ['', 'x', '../../etc', `${s.id}x`, s.id.toUpperCase(), null, {}, 5]) {
    assert.throws(() => masukSiaran(cfg, { id, pin: s.pin, sekarang: kini }), galat(404))
  }
})

test('link kedaluwarsa dan ID dengan masa berlaku karangan ditolak', () => {
  const s = mulai()
  assert.throws(() => masukSiaran(cfg, { id: s.id, pin: s.pin, sekarang: kini + LAMA_SESI_DETIK }), galat(410))
  const karangan = buatId(kini + 10 * LAMA_SESI_DETIK)
  assert.throws(() => masukSiaran(cfg, { id: karangan, pin: pinUntuk(karangan, cfg.rahasia), sekarang: kini }), galat(410))
})

test('ID acak tidak berulang dan selalu cocok dengan polanya', () => {
  const semua = new Set()
  for (let i = 0; i < 3000; i++) {
    const id = buatId(kini)
    assert.notEqual(kedaluwarsa(id), null, id)
    semua.add(id)
  }
  assert.equal(semua.size, 3000)
})

test('nama penonton dibersihkan', () => {
  assert.equal(rapikanNama('  <b>Pak\u202e  Budi</b>\n'), 'bPak Budi/b')
  assert.equal(rapikanNama('\u0000 '), 'Penonton')
  assert.equal([...rapikanNama('🚁'.repeat(50))].length, 24)
})

test('pembatas menahan setelah batas lalu pulih', () => {
  const p = new Pembatas(3, 1000)
  for (let i = 0; i < 3; i++) { assert.equal(p.tunggu('a', 0), 0); p.gagal('a', 0) }
  assert.equal(p.tunggu('a', 500), 1)
  assert.equal(p.tunggu('b', 500), 0)
  assert.equal(p.tunggu('a', 1000), 0)
})
