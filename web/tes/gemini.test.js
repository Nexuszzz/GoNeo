import assert from 'node:assert/strict'
import test from 'node:test'
import { BATAS_JAWABAN, MODEL_BAWAAN, konfigurasiGemini, rapikanJawaban, ringkasData, susunPermintaan, tanyaGemini } from '../lib/gemini.js'
import { tanganiTanya } from '../lib/http.js'

const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(200, 7)]).toString('base64')
const WAV = Buffer.concat([Buffer.from('RIFF'), Buffer.alloc(200, 3)]).toString('base64')
const KUNCI = 'kunci-gemini-uji-rahasia'
const cfg = konfigurasiGemini({ GEMINI_API_KEY: KUNCI })
const balas = (status, isi) => async () => new Response(JSON.stringify(isi), { status })
const jawabanGemini = (teks, lain = {}) => ({ candidates: [{ content: { role: 'model', parts: [{ text: teks }] }, finishReason: 'STOP', ...lain }] })
const galat = (status, pola) => (e) => e.status === status && pola.test(e.message) && !e.message.includes(KUNCI)

test('permintaan memuat gambar, suara, dan data yang dikenal saja', () => {
  const p = susunPermintaan({ gambar: JPEG, suara: WAV, data: { keadaan: 'terbang', baterai: 61.04, jarakPulang: 8.26, lokasi: '-5.39,105.26', ssid: 'TELLO-ABC', tinggi: 'x', sinyalDbm: Infinity } })
  const [foto, rekaman, teks] = p.contents[0].parts
  assert.deepEqual([foto.inlineData.mimeType, rekaman.inlineData.mimeType], ['image/jpeg', 'audio/wav'])
  assert.match(teks.text, /keadaan: terbang; baterai: 61 persen; jarakPulang: 8.3 meter\./)
  assert.doesNotMatch(teks.text, /105|TELLO|tinggi|Infinity/)
  assert.match(p.systemInstruction.parts[0].text, /Jangan pernah menyatakan jalur aman/)
  assert.equal(ringkasData(null), 'tidak ada')
})

test('isian palsu atau kosong ditolak', () => {
  for (const isi of [{}, { gambar: JPEG }, { pertanyaan: '   ' }, { pertanyaan: 'x', gambar: 'PHNjcmlwdD4=' }, { pertanyaan: 'x', gambar: 'bukan base64!' }, { suara: JPEG }, { pertanyaan: 'x', gambar: 'A'.repeat(800_000) }]) {
    assert.throws(() => susunPermintaan(isi), (e) => e.status === 400)
  }
})

test('jawaban layak dibacakan dan tidak memuat kata perintah suara', () => {
  assert.equal(rapikanJawaban('**Ada** dua orang 🚶 di kiri.\n- Satu motor.'), 'Ada dua orang di kiri. - Satu motor.')
  assert.equal(rapikanJawaban('Sebaiknya landing dulu, jangan Take Off. Pulau Rutland aman.'), 'Sebaiknya mendarat dulu, jangan lepas landas. Pulau Rutland aman.')
  const panjang = rapikanJawaban('Kalimat pertama yang cukup panjang untuk dibacakan. '.repeat(12))
  assert.ok(panjang.length <= BATAS_JAWABAN && panjang.endsWith('.'))
})

test('kunci hanya lewat header, ke alamat Google', async () => {
  let dipanggil
  const hasil = await tanyaGemini(cfg, { pertanyaan: 'kamu lihat apa?', gambar: JPEG }, async (url, opsi) => { dipanggil = { url, opsi }; return balas(200, jawabanGemini('Ada satu motor.'))() })
  assert.equal(hasil.jawaban, 'Ada satu motor.')
  assert.equal(dipanggil.url, `https://generativelanguage.googleapis.com/v1beta/models/${MODEL_BAWAAN}:generateContent`)
  assert.equal(dipanggil.opsi.headers['x-goog-api-key'], KUNCI)
  assert.ok(!dipanggil.opsi.body.includes(KUNCI))
  assert.throws(() => konfigurasiGemini({ GEMINI_API_KEY: KUNCI, GEMINI_ALAMAT_UJI: 'https://jahat.example' }), galat(503, /localhost/))
  assert.throws(() => konfigurasiGemini({}), galat(503, /belum diatur/))
})

test('galat Gemini diterjemahkan tanpa membocorkan pesan aslinya', async () => {
  const isi = { pertanyaan: 'x' }
  const asli = { error: { status: 'INVALID_ARGUMENT', message: `API key ${KUNCI} not valid` } }
  await assert.rejects(tanyaGemini(cfg, isi, balas(400, asli)), galat(503, /Periksa kuncinya/))
  await assert.rejects(tanyaGemini(cfg, isi, balas(429, asli)), galat(429, /Jatah/))
  await assert.rejects(tanyaGemini(cfg, isi, balas(500, asli)), galat(502, /bermasalah/))
  await assert.rejects(tanyaGemini(cfg, isi, async () => { throw new Error('putus') }), galat(504, /tidak menjawab/))
  await assert.rejects(tanyaGemini(cfg, isi, async () => new Response('<html>')), galat(504, /tidak menjawab/))
  assert.match((await tanyaGemini(cfg, isi, balas(200, { promptFeedback: { blockReason: 'SAFETY' } }))).jawaban, /tidak bisa menjawab/)
  assert.match((await tanyaGemini(cfg, isi, balas(200, { candidates: [{ finishReason: 'MAX_TOKENS' }] }))).jawaban, /Coba ulangi/)
})

test('hanya kunci pilot yang boleh bertanya', async () => {
  const lama = { ...process.env }
  Object.assign(process.env, { LIVEKIT_URL: 'wss://uji.example', LIVEKIT_API_KEY: 'k', LIVEKIT_API_SECRET: 'rahasia-uji-0123456789-0123456789-0123', SIARAN_KUNCI_PILOT: 'kunci-pilot-uji', GEMINI_API_KEY: '' })
  const minta = (kunci, isi = { pertanyaan: 'x' }) => tanganiTanya(new Request('https://web.example/api/tanya', { method: 'POST', headers: kunci ? { Authorization: `Bearer ${kunci}` } : {}, body: JSON.stringify(isi) }))
  try {
    assert.equal((await minta()).status, 401)
    assert.equal((await minta('salah')).status, 401)
    const belum = await minta('kunci-pilot-uji')
    assert.equal(belum.status, 503)
    assert.match((await belum.json()).error, /belum diatur/)
    process.env.GEMINI_API_KEY = KUNCI
    assert.equal((await minta('kunci-pilot-uji', { pertanyaan: 'x', gambar: 'A'.repeat(1_600_000) })).status, 413)
  } finally { process.env = lama }
})
