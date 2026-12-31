import assert from 'node:assert/strict'
import test from 'node:test'
import { bacaTelemetri, keadaan, namaKontrol, namaMode, tambahRiwayat } from '../public/tampilan.js'

const paket = (isi) => new TextEncoder().encode(JSON.stringify(isi))
const dasar = { v: 1, mode: 'wifi', video: true, fps: 30, baterai: 80, tinggi: 2.4, sumbu: [0.1, 0.2, 0, -0.3], kontrol: true, fase: 'terbang', perintah: '', orang: -1, layar: true }
const lihat = (ubah = {}, t = {}) =>
  keadaan({ koneksi: 'siap', pilotAda: true, pernahAda: true, adaVideo: true, usiaData: 200, t: bacaTelemetri(paket({ ...dasar, ...t })), ...ubah }).lencana

test('telemetri sah terbaca, yang asing ditolak', () => {
  assert.equal(bacaTelemetri(paket(dasar)).baterai, 80)
  assert.equal(bacaTelemetri(paket({ ...dasar, v: 2 })), null)
  assert.equal(bacaTelemetri(new TextEncoder().encode('bukan json')), null)
  assert.equal(bacaTelemetri(new Uint8Array(4000)), null)
})

test('nilai aneh tidak menjadi angka palsu', () => {
  const t = bacaTelemetri(paket({ v: 1, baterai: 'x', tinggi: null, sumbu: [9, 'a'], fase: 'hancur', perintah: 'a'.repeat(500) }))
  assert.equal(t.baterai, null)
  assert.equal(t.tinggi, null)
  assert.deepEqual(t.sumbu, [1, 0, 0, 0])
  assert.equal(t.fase, 'menunggu')
  assert.equal(t.perintah.length, 120)
})

test('LANGSUNG hanya bila video dan data benar-benar segar', () => {
  assert.equal(lihat(), 'LANGSUNG')
  assert.equal(lihat({ usiaData: 3500 }), 'TERTUNDA')
  assert.equal(lihat({ adaVideo: false }), 'MEMUAT')
  assert.equal(lihat({}, { video: false }), 'TANPA VIDEO')
  assert.equal(lihat({}, { layar: false }), 'TERJEDA')
  assert.equal(lihat({ pilotAda: false }), 'BERHENTI')
  assert.equal(lihat({ pilotAda: false, pernahAda: false }), 'MENUNGGU')
  assert.equal(lihat({ koneksi: 'ulang' }), 'MENYAMBUNG ULANG')
  assert.equal(lihat({ koneksi: 'putus' }), 'TERPUTUS')
})

test('simulator tidak pernah berlabel LANGSUNG', () => {
  assert.equal(lihat({}, { mode: 'demo', video: false }), 'SIMULATOR')
})

test('riwayat hanya mencatat perubahan', () => {
  let r = tambahRiwayat([], 'Takeoff', '10:00')
  r = tambahRiwayat(r, 'Takeoff', '10:01')
  r = tambahRiwayat(r, '', '10:02')
  assert.equal(r.length, 1)
  for (const p of ['a', 'b', 'c', 'd']) r = tambahRiwayat(r, p, '10:03')
  assert.deepEqual(r.map((x) => x.perintah), ['d', 'c', 'b', 'a'])
})

test('Tello dikenali sebagai Tello, mode asing tidak lolos', () => {
  for (const [mode, nama] of [['tello', 'TELLO · SDK'], ['tello-fpv', 'TELLO · FPV'], ['o4', 'NEO 1 · RC-N3'], ['demo', 'TANPA DRONE']]) {
    const t = bacaTelemetri(paket({ ...dasar, mode }))
    assert.equal(t.mode, mode)
    assert.equal(namaMode(t.mode), nama)
  }
  assert.equal(lihat({}, { mode: 'tello' }), 'LANGSUNG')
  assert.equal(namaKontrol(bacaTelemetri(paket({ ...dasar, mode: 'tello' }))), 'Kontrol pilot aktif')
  for (const mode of ['constructor', '__proto__', '<b>', 7, null]) assert.equal(bacaTelemetri(paket({ ...dasar, mode })).mode, 'wifi')
})
